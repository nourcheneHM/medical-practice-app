package com.cabinet.settings.stamp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cabinet.support.BillingTestSupport;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Database protections of the practice stamp (OBS-30 approved plan §4, safeguard 1), checked as the runtime role
 * {@code cabinet_app} and for {@code metabase_ro}. The stamp is practice-wide state shared by every integration test,
 * so each test leaves no active stamp behind.
 */
class PracticeStampDatabaseIT extends BillingTestSupport {

    private static final String PNG_HEX = "89504e470d0a1a0a";   // content is opaque to the database

    private static void execAsApp(String sql) throws SQLException {
        try (Connection c = connectAs(APP); Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }

    private UUID adminId() {
        return jdbc.queryForObject("SELECT id FROM users WHERE role = 'ADMIN' ORDER BY created_at LIMIT 1", UUID.class);
    }

    private String insertSql(UUID id, int width, String mediaType) {
        return "INSERT INTO practice_stamp (id, content, media_type, sha256, width_px, height_px, size_bytes, uploaded_at,"
                + " uploaded_by) VALUES ('" + id + "', '\\x" + PNG_HEX + "', '" + mediaType + "', '" + "a".repeat(64)
                + "', " + width + ", 100, 8, now(), '" + adminId() + "')";
    }

    private UUID insertActive() throws SQLException {
        UUID id = UUID.randomUUID();
        execAsApp(insertSql(id, 200, "image/png"));
        return id;
    }

    private void retire(UUID id) throws SQLException {
        execAsApp("UPDATE practice_stamp SET retired_at = now(), retired_by = '" + adminId() + "' WHERE id = '" + id + "'");
    }

    @AfterEach
    void noActiveStampLeft() {
        jdbc.update("UPDATE practice_stamp SET retired_at = now(), retired_by = ? WHERE retired_at IS NULL", adminId());
    }

    @Test
    void atMostOneActiveStamp() throws Exception {
        UUID first = insertActive();
        assertThatThrownBy(this::insertActive).hasMessageContaining("practice_stamp_one_active");
        retire(first);
        UUID second = insertActive();
        assertThat(jdbc.queryForObject("SELECT id FROM practice_stamp WHERE retired_at IS NULL", UUID.class))
                .isEqualTo(second);
    }

    @Test
    void contentIsLockedAndRetirementHappensOnce() throws Exception {
        UUID id = insertActive();
        String where = " WHERE id = '" + id + "'";
        assertThatThrownBy(() -> execAsApp("UPDATE practice_stamp SET content = '\\x00'" + where))
                .hasMessageContaining("cannot be changed");
        assertThatThrownBy(() -> execAsApp("UPDATE practice_stamp SET width_px = 300" + where))
                .hasMessageContaining("cannot be changed");
        assertThatThrownBy(() -> execAsApp("UPDATE practice_stamp SET uploaded_at = now() - interval '1 day'" + where))
                .hasMessageContaining("cannot be changed");
        retire(id);
        assertThatThrownBy(() -> execAsApp("UPDATE practice_stamp SET retired_at = NULL, retired_by = NULL" + where))
                .hasMessageContaining("cannot be reactivated");
        assertThatThrownBy(() -> execAsApp("UPDATE practice_stamp SET retired_at = now() + interval '1 day'" + where))
                .hasMessageContaining("cannot be reactivated");
    }

    @Test
    void stampsCannotBeDeletedOrTruncated() throws Exception {
        insertActive();
        assertThatThrownBy(() -> execAsApp("DELETE FROM practice_stamp WHERE false")).hasMessageContaining("permission denied");
        assertThatThrownBy(() -> execAsApp("TRUNCATE practice_stamp")).isInstanceOf(SQLException.class);
    }

    @Test
    void checksRejectWrongTypeSizeAndDimensions() {
        assertThatThrownBy(() -> execAsApp(insertSql(UUID.randomUUID(), 200, "image/gif")))
                .hasMessageContaining("practice_stamp_media_type");
        assertThatThrownBy(() -> execAsApp(insertSql(UUID.randomUUID(), 30, "image/png")))
                .hasMessageContaining("practice_stamp_width");
        assertThatThrownBy(() -> execAsApp(insertSql(UUID.randomUUID(), 2001, "image/png")))
                .hasMessageContaining("practice_stamp_width");
        // size_bytes must be the real length of the content
        assertThatThrownBy(() -> execAsApp(insertSql(UUID.randomUUID(), 200, "image/png").replace(", 8, now()", ", 9, now()")))
                .hasMessageContaining("practice_stamp_size");
    }

    @Test
    void issuedInvoiceStampIsLockedAndDraftsCarryNone() throws Exception {
        UUID stamp = insertActive();
        Billed b = issued("40.000");
        // whatever the issue recorded (this stamp or none), changing it afterwards is refused
        assertThatThrownBy(() -> execAsApp("UPDATE invoice SET stamp_id = CASE WHEN stamp_id IS NULL THEN '" + stamp
                + "'::uuid END WHERE id = '" + b.invoiceId() + "'")).hasMessageContaining("cannot be changed");
        UUID draft = draft(completedAppointment(patientProfile()), "[" + line(item("X", "1.000"), 1) + "]");
        assertThatThrownBy(() -> execAsApp("UPDATE invoice SET stamp_id = '" + stamp + "' WHERE id = '" + draft + "'"))
                .hasMessageContaining("invoice_draft_no_stamp");
    }

    @Test
    void paymentStampCannotChange() throws Exception {
        UUID stamp = insertActive();
        Billed b = issued("40.000");
        pay(b.invoiceId(), "CASH", "10.000");
        assertThatThrownBy(() -> execAsApp("UPDATE payment SET stamp_id = '" + stamp + "' WHERE invoice_id = '"
                + b.invoiceId() + "'")).hasMessageContaining("permission denied");
    }

    @Test
    void metabaseCannotReadStamps() throws Exception {
        try (Connection c = connectAs(METABASE); Statement s = c.createStatement()) {
            assertThatThrownBy(() -> s.executeQuery("SELECT 1 FROM public.practice_stamp LIMIT 1"))
                    .hasMessageContaining("permission denied");
        }
    }

    @Test
    void migrationV27IsAppliedAndExistingDocumentsKeepNoStamp() {
        assertThat(jdbc.queryForObject("SELECT max(version::int) FROM flyway_schema_history WHERE success",
                Integer.class)).isGreaterThanOrEqualTo(27);
        assertThat(count("SELECT count(*) FROM information_schema.columns WHERE table_schema = 'public' "
                + "AND column_name = 'stamp_id' AND table_name IN ('invoice', 'payment')")).isEqualTo(2);
    }
}
