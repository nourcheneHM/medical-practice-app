package com.cabinet.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.security.Role;
import com.cabinet.support.ReportingTestSupport;
import com.cabinet.user.domain.UserAccount;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/** Approved plan §8 and §11.4: ADMIN only, reporting datasets only, period limit, formula safety, log and audit. */
class ReportingExportIT extends ReportingTestSupport {

    private MvcResult export(String query, String who) throws Exception {
        return mvc.perform(authed(get("/api/v1/reporting/export?" + query), who)).andReturn();
    }

    private List<String[]> csv(String query) throws Exception {
        MvcResult r = mvc.perform(authed(get("/api/v1/reporting/export?" + query), admin))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", org.hamcrest.Matchers.startsWith("text/csv")))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment")))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andReturn();
        String text = new String(r.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        assertThat(text).startsWith("﻿");
        return Arrays.stream(text.substring(1).split("\r\n")).map(l -> l.split(";", -1)).toList();
    }

    @Test
    void onlyAdminsCanListOrExport() throws Exception {
        for (String who : List.of(secretary, bearer(doctor()), bearer(linkedPatient()))) {
            mvc.perform(authed(get("/api/v1/reporting/datasets"), who)).andExpect(status().isForbidden());
            assertThat(export("dataset=receivables_aging", who).getResponse().getStatus()).isEqualTo(403);
        }
        mvc.perform(get("/api/v1/reporting/datasets")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/reporting/export?dataset=receivables_aging")).andExpect(status().isUnauthorized());
    }

    @Test
    void theDatasetsAreTheAdminViewsOnly() throws Exception {
        MvcResult r = mvc.perform(authed(get("/api/v1/reporting/datasets"), admin)).andExpect(status().isOk())
                .andReturn();
        List<String> names = JsonPath.read(r.getResponse().getContentAsString(), "$[*].name");
        List<String> views = jdbc.queryForList("SELECT table_name FROM information_schema.views "
                + "WHERE table_schema = 'reporting'", String.class);
        assertThat(names).containsExactlyInAnyOrderElementsOf(views).hasSize(14).noneMatch(n -> n.startsWith("my_"));

        for (String forbidden : List.of("my_appointments_daily", "my_billing_activity_monthly",
                "reporting_private.metabase_scope", "metabase_scope", "users", "doctors;select 1", "DOCTORS", "")) {
            MvcResult bad = export("dataset=" + java.net.URLEncoder.encode(forbidden, StandardCharsets.UTF_8), admin);
            assertThat(bad.getResponse().getStatus()).as(forbidden).isEqualTo(400);
        }
    }

    @Test
    void anExportIsExactLoggedAndAudited() throws Exception {
        Billed b = issued("120.500");
        pay(b.invoiceId(), "CASH", "20.250");
        UUID doctorId = jdbc.queryForObject("SELECT doctor_id FROM invoice WHERE id = ?", UUID.class, b.invoiceId());
        LocalDate issuedOn = jdbc.queryForObject("SELECT (issued_at AT TIME ZONE 'Africa/Tunis')::date FROM invoice "
                + "WHERE id = ?", LocalDate.class, b.invoiceId());
        LocalDate from = issuedOn.minusDays(40);

        List<String[]> rows = csv("dataset=invoicing_monthly&from=" + from + "&to=" + issuedOn);
        List<String> h = List.of(rows.getFirst());
        assertThat(h).containsExactly("month", "doctor_id", "invoices_issued", "invoices_cancelled",
                "invoiced_millimes", "invoiced_tnd", "paid_millimes", "paid_tnd", "outstanding_millimes",
                "outstanding_tnd", "cancelled_millimes", "cancelled_tnd");
        String[] mine = rows.stream().skip(1).filter(r -> r[1].equals(doctorId.toString())).findFirst().orElseThrow();
        assertThat(mine[h.indexOf("month")]).isEqualTo(issuedOn.withDayOfMonth(1).toString());
        assertThat(mine[h.indexOf("invoiced_tnd")]).isEqualTo("120.500");
        assertThat(mine[h.indexOf("paid_tnd")]).isEqualTo("20.250");
        assertThat(mine[h.indexOf("outstanding_millimes")]).isEqualTo("100250");
        // Every month in the file starts within the period or contains its first day.
        assertThat(rows.stream().skip(1).map(r -> LocalDate.parse(r[0])))
                .allMatch(m -> !m.isBefore(from.withDayOfMonth(1)) && !m.isAfter(issuedOn));

        UUID adminId = jdbc.queryForObject("SELECT actor_id FROM audit_log WHERE action = 'EXPORT' "
                + "AND target_type = 'REPORTING_EXPORT' ORDER BY id DESC LIMIT 1", UUID.class);
        assertThat(jdbc.queryForMap("SELECT dataset, period_from, period_to, row_count, exported_by "
                + "FROM reporting_export_log WHERE id = (SELECT target_id FROM audit_log WHERE action = 'EXPORT' "
                + "AND target_type = 'REPORTING_EXPORT' ORDER BY id DESC LIMIT 1)"))
                .containsEntry("dataset", "invoicing_monthly")
                .containsEntry("period_from", java.sql.Date.valueOf(from))
                .containsEntry("period_to", java.sql.Date.valueOf(issuedOn))
                .containsEntry("row_count", rows.size() - 1)
                .containsEntry("exported_by", adminId);
        assertThat(count("SELECT count(*) FROM users WHERE id = ? AND role = 'ADMIN'", adminId)).isEqualTo(1);
    }

    @Test
    void periodRulesAreEnforced() throws Exception {
        assertThat(export("dataset=invoicing_monthly&from=2025-01-01&to=2026-01-02", admin).getResponse()
                .getStatus()).isEqualTo(400); // 367 days
        assertThat(export("dataset=invoicing_monthly&from=2025-01-01&to=2025-12-31", admin).getResponse()
                .getStatus()).isEqualTo(200); // 365 days
        assertThat(export("dataset=invoicing_monthly&from=2025-02-01&to=2025-01-01", admin).getResponse()
                .getStatus()).isEqualTo(400);
        assertThat(export("dataset=invoicing_monthly&from=2025-01-01", admin).getResponse().getStatus())
                .isEqualTo(400);
        assertThat(export("dataset=invoicing_monthly", admin).getResponse().getStatus()).isEqualTo(400);
        assertThat(export("dataset=receivables_aging&from=2025-01-01&to=2025-01-31", admin).getResponse()
                .getStatus()).isEqualTo(400); // no period for this dataset

        List<String[]> aging = csv("dataset=receivables_aging");
        assertThat(aging).hasSize(5);
        assertThat(aging.stream().skip(1).map(r -> r[1])).containsExactly("0-30", "31-60", "61-90", "91+");
        int before = count("SELECT count(*) FROM reporting_export_log WHERE dataset = 'receivables_aging' "
                + "AND period_from IS NULL");
        assertThat(before).isPositive();
    }

    @Test
    void cellsThatASpreadsheetWouldReadAsFormulasAreNeutralised() throws Exception {
        UserAccount dr = doctor();
        jdbc.update("UPDATE doctor SET specialty = '=HYPERLINK(\"http://x\")' WHERE user_id = ?", dr.getId());
        List<String[]> rows = csv("dataset=doctors");
        List<String> h = List.of(rows.getFirst());
        String[] mine = rows.stream().skip(1).filter(r -> r[0].equals(dr.getId().toString())).findFirst()
                .orElseThrow();
        assertThat(mine[h.indexOf("specialty")]).isEqualTo("\"'=HYPERLINK(\"\"http://x\"\")\"");
        assertThat(String.join(";", h)).doesNotContain("email").doesNotContain("patient");
        // No person other than the doctors appears: the admin directory holds doctors only.
        assertThat(rows.stream().skip(1).map(r -> r[0])).doesNotContain(activeUser(Role.SECRETARY).getId().toString());
    }
}
