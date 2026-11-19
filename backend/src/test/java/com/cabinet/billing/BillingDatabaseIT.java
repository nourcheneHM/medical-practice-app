package com.cabinet.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cabinet.support.BillingTestSupport;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Database protections of the billing tables (approved plan §6.4, §6.5, §14), checked as the runtime role
 * {@code cabinet_app} (a bug or SQL injection in the application) and for {@code metabase_ro}.
 */
class BillingDatabaseIT extends BillingTestSupport {

    static final List<String> TABLES = List.of("billing_item", "invoice", "invoice_line", "invoice_number_counter",
            "invoice_event", "payment", "payment_correction", "stripe_checkout_session", "stripe_webhook_event",
            "billing_alert", "billing_export_log");

    private static void execAsApp(String sql) throws SQLException {
        try (Connection c = connectAs(APP); Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }

    @Test
    void appRoleCannotDeleteOrTruncateBillingRowsExceptDraftLines() throws Exception {
        Billed b = issued("40.000");
        pay(b.invoiceId(), "CASH", "10.000");
        for (String table : TABLES) {
            assertThatThrownBy(() -> execAsApp("TRUNCATE " + table)).as(table).isInstanceOf(SQLException.class);
            if (!table.equals("invoice_line")) {
                assertThatThrownBy(() -> execAsApp("DELETE FROM " + table + " WHERE false")).as(table)
                        .isInstanceOf(SQLException.class).hasMessageContaining("permission denied");
            }
        }
        // the single DELETE privilege: lines of a non-draft invoice can never be removed or changed
        assertThatThrownBy(() -> execAsApp("DELETE FROM invoice_line WHERE invoice_id = '" + b.invoiceId() + "'"))
                .hasMessageContaining("non-draft");
        assertThatThrownBy(() -> execAsApp("UPDATE invoice_line SET quantity = 2 WHERE invoice_id = '"
                + b.invoiceId() + "'")).hasMessageContaining("non-draft");
        assertThatThrownBy(() -> execAsApp("INSERT INTO invoice_line (id, invoice_id, position, label, quantity, "
                + "unit_price, line_total) VALUES (gen_random_uuid(), '" + b.invoiceId() + "', 9, 'X', 1, 1, 1)"))
                .hasMessageContaining("non-draft");
        // draft lines can be deleted
        UUID draft = draft(completedAppointment(patientProfile()), "[" + line(item("X", "1.000"), 1) + "]");
        execAsApp("DELETE FROM invoice_line WHERE invoice_id = '" + draft + "'");
        assertThat(count("SELECT count(*) FROM invoice_line WHERE invoice_id = ?", draft)).isZero();
    }

    @Test
    void appendOnlyTablesRefuseUpdates() throws Exception {
        Billed b = issued("40.000");
        pay(b.invoiceId(), "CASH", "10.000");
        for (String update : List.of("invoice_event SET occurred_at = occurred_at", "payment SET amount = amount",
                "payment_correction SET reason = reason", "stripe_webhook_event SET outcome = outcome",
                "billing_export_log SET row_count = row_count")) {
            assertThatThrownBy(() -> execAsApp("UPDATE " + update + " WHERE false")).as(update)
                    .hasMessageContaining("permission denied");
        }
    }

    @Test
    void issuedContentNumberAndTransitionsAreLocked() throws Exception {
        Billed b = issued("40.000");
        String id = "'" + b.invoiceId() + "'";
        assertThatThrownBy(() -> execAsApp("UPDATE invoice SET total = 1 WHERE id = " + id))
                .hasMessageContaining("cannot be changed");
        assertThatThrownBy(() -> execAsApp("UPDATE invoice SET number = 'F-1999-000001' WHERE id = " + id))
                .hasMessageContaining("cannot be changed");
        assertThatThrownBy(() -> execAsApp("UPDATE invoice SET patient_name = 'X' WHERE id = " + id))
                .hasMessageContaining("cannot be changed");
        assertThatThrownBy(() -> execAsApp("UPDATE invoice SET status = 'DRAFT' WHERE id = " + id))
                .hasMessageContaining("not allowed");
        assertThatThrownBy(() -> execAsApp("UPDATE invoice SET paid_total = total + 1 WHERE id = " + id))
                .isInstanceOf(SQLException.class);   // overpayment CHECK
        cancel(b.invoiceId());
        assertThatThrownBy(() -> execAsApp("UPDATE invoice SET cancel_reason = 'autre' WHERE id = " + id))
                .hasMessageContaining("cannot be changed");
        assertThatThrownBy(() -> execAsApp("UPDATE invoice SET number = NULL, issued_at = NULL WHERE id = " + id))
                .hasMessageContaining("cannot be changed");
    }

    @Test
    void checkoutAttemptRulesAreEnforced() throws Exception {
        Billed b = issued("40.000");
        checkout(b);
        UUID attempt = lastAttempt(b.invoiceId());
        String id = "'" + attempt + "'";
        assertThatThrownBy(() -> execAsApp("UPDATE stripe_checkout_session SET expires_at = expires_at + "
                + "interval '1 hour' WHERE id = " + id)).isInstanceOf(SQLException.class);
        assertThatThrownBy(() -> execAsApp("UPDATE stripe_checkout_session SET stripe_session_id = 'cs_other' "
                + "WHERE id = " + id)).hasMessageContaining("set once");
        assertThatThrownBy(() -> execAsApp("UPDATE stripe_checkout_session SET status = 'FAILED', "
                + "closed_by = 'ALL_SENDS_REJECTED' WHERE id = " + id)).isInstanceOf(SQLException.class);
        assertThatThrownBy(() -> execAsApp("UPDATE stripe_checkout_session SET sends_started = 0 WHERE id = " + id))
                .hasMessageContaining("cannot go back");
        // a second non-final attempt on the same invoice is impossible
        assertThatThrownBy(() -> execAsApp("INSERT INTO stripe_checkout_session (id, invoice_id, status, "
                + "expected_amount, expected_provider_amount, conversion_rule, created_at, send_deadline, expires_at, "
                + "stripe_idempotency_key, updated_at) SELECT x, '" + b.invoiceId() + "', 'CREATING', 40000, 4000, "
                + "'NOMINAL_1_TO_1', t, t + interval '5 minutes', t + interval '40 minutes', x::text, t "
                + "FROM (SELECT gen_random_uuid() x, date_trunc('second', now()) t) s"))
                .hasMessageContaining("scs_one_active_per_invoice");
        // a final attempt can only become COMPLETED
        execAsApp("UPDATE stripe_checkout_session SET status = 'EXPIRED', closed_by = 'STRIPE_EXPIRE' WHERE id = " + id);
        assertThatThrownBy(() -> execAsApp("UPDATE stripe_checkout_session SET status = 'OPEN', closed_by = NULL "
                + "WHERE id = " + id)).hasMessageContaining("only become COMPLETED");
    }

    @Test
    void alertsCanOnlyBeResolvedOnce() throws Exception {
        UUID alert = UUID.randomUUID();
        jdbc.update("INSERT INTO billing_alert (id, type, created_at) VALUES (?, 'UNKNOWN_SESSION', now())", alert);
        String id = "'" + alert + "'";
        assertThatThrownBy(() -> execAsApp("UPDATE billing_alert SET type = 'LATE_PAYMENT' WHERE id = " + id))
                .hasMessageContaining("resolved, once");
        UUID admin = jdbc.queryForObject("SELECT id FROM users WHERE role = 'ADMIN' LIMIT 1", UUID.class);
        execAsApp("UPDATE billing_alert SET resolved_at = now(), resolved_by = '" + admin
                + "', resolution_note = 'ok' WHERE id = " + id);
        assertThatThrownBy(() -> execAsApp("UPDATE billing_alert SET resolution_note = 'autre' WHERE id = " + id))
                .hasMessageContaining("resolved, once");
    }

    @Test
    void metabaseCannotReadBillingTables() throws Exception {
        try (Connection c = connectAs(METABASE); Statement s = c.createStatement()) {
            for (String table : TABLES) {
                assertThatThrownBy(() -> s.executeQuery("SELECT 1 FROM public." + table + " LIMIT 1")).as(table)
                        .hasMessageContaining("permission denied");
            }
        }
    }

    @Test
    void migrationsUpToV24AreApplied() {
        assertThat(jdbc.queryForObject("SELECT max(version::int) FROM flyway_schema_history WHERE success",
                Integer.class)).isGreaterThanOrEqualTo(24);
        assertThat(count("SELECT count(*) FROM system_setting WHERE key IN ('practice_tax_id', 'invoice_footer')"))
                .isEqualTo(2);
    }
}
