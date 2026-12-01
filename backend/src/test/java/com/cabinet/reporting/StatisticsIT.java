package com.cabinet.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

import com.cabinet.common.security.Role;
import com.cabinet.patient.domain.Patient;
import com.cabinet.support.ReportingTestSupport;
import com.cabinet.user.domain.UserAccount;
import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockMultipartFile;

/**
 * OBS-25 in-app statistics: one endpoint per role, scope from the token only, the same figures as the Phase 7 views,
 * k = 5 passed through, no amounts or medical activity for the secretary, no amounts for the doctor, and patients see
 * only their own records.
 */
class StatisticsIT extends ReportingTestSupport {

    private static final String ADMIN = "/api/v1/statistics/admin";
    private static final String DOCTOR = "/api/v1/statistics/doctor";
    private static final String SECRETARY = "/api/v1/statistics/secretary";
    private static final String PATIENT = "/api/v1/patients/me/statistics";
    private static final byte[] PDF = "%PDF-1.7\n% synthetic test document\n%%EOF".getBytes(StandardCharsets.US_ASCII);

    private int status(String url, String bearer) throws Exception {
        return mvc.perform(authed(get(url), bearer)).andReturn().getResponse().getStatus();
    }

    private String body(String url, String bearer) throws Exception {
        var r = mvc.perform(authed(get(url), bearer)).andReturn().getResponse();
        assertThat(r.getStatus()).as(url + ": " + r.getContentAsString()).isEqualTo(200);
        return r.getContentAsString(StandardCharsets.UTF_8);
    }

    private static LocalDate currentMonth() {
        return YearMonth.now(TUNIS).atDay(1);
    }

    /** The {@code hour}-th hour of the first day of the current month (Africa/Tunis): one free slot per doctor. */
    private static Instant inCurrentMonth(int hour) {
        return currentMonth().atTime(LocalTime.of(hour, 0)).atZone(TUNIS).toInstant();
    }

    // ------------------------------------------------------------------ authorisation

    @Test
    void eachEndpointIsForItsOwnRoleOnly() throws Exception {
        String doctor = bearer(doctor());
        String patient = bearer(linkedPatient());
        Map<String, String> owner = Map.of(ADMIN, admin, DOCTOR, doctor, SECRETARY, secretary, PATIENT, patient);
        for (var endpoint : owner.entrySet()) {
            for (String who : List.of(admin, doctor, secretary, patient)) {
                int expected = who.equals(endpoint.getValue()) ? 200 : 403;
                assertThat(status(endpoint.getKey(), who)).as(endpoint.getKey()).isEqualTo(expected);
            }
            assertThat(mvc.perform(get(endpoint.getKey())).andReturn().getResponse().getStatus())
                    .as("anonymous " + endpoint.getKey()).isEqualTo(401);
        }
    }

    @Test
    void noIdentifierOrUnknownParameterIsAcceptedAndThePeriodIsBounded() throws Exception {
        UserAccount drA = doctor();
        UserAccount drB = doctor();
        Patient other = patientProfile();
        String a = bearer(drA);
        for (String q : List.of("doctorId=" + drB.getId(), "userId=" + drB.getId(), "role=ADMIN",
                "dashboard=1", "months=12&doctorId=" + drB.getId())) {
            assertThat(status(DOCTOR + "?" + q, a)).as(q).isEqualTo(400);
            assertThat(status(SECRETARY + "?" + q, secretary)).as(q).isEqualTo(400);
            assertThat(status(ADMIN + "?" + q, admin)).as(q).isEqualTo(400);
        }
        String p = bearer(linkedPatient());
        assertThat(status(PATIENT + "?patientId=" + other.getId(), p)).isEqualTo(400);
        assertThat(status(PATIENT + "?months=12", p)).isEqualTo(400);

        for (String bad : List.of("0", "25", "-1", "abc", "1.5")) {
            assertThat(status(DOCTOR + "?months=" + bad, a)).as("months=" + bad).isEqualTo(400);
        }
        for (int ok : List.of(1, 12, 24)) {
            String json = body(ADMIN + "?months=" + ok, admin);
            YearMonth now = YearMonth.now(TUNIS);
            assertThat((Integer) JsonPath.read(json, "$.period.months")).isEqualTo(ok);
            assertThat((String) JsonPath.read(json, "$.period.from")).isEqualTo(now.minusMonths(ok - 1).atDay(1)
                    .toString());
            assertThat((String) JsonPath.read(json, "$.period.to")).isEqualTo(now.atEndOfMonth().toString());
        }
        assertThat((Integer) JsonPath.read(body(DOCTOR, a), "$.period.months")).isEqualTo(12); // default
    }

    @Test
    void aRoleChangeOrADisabledAccountTakesEffectAtTheNextRequest() throws Exception {
        UserAccount dr = doctor();
        String token = bearer(dr);
        assertThat(status(DOCTOR, token)).isEqualTo(200);
        jdbc.update("UPDATE users SET role = 'SECRETARY' WHERE id = ?", dr.getId());
        assertThat(status(DOCTOR, token)).isEqualTo(403);
        jdbc.update("UPDATE users SET role = 'DOCTOR', enabled = false WHERE id = ?", dr.getId());
        assertThat(status(DOCTOR, token)).isEqualTo(401);
    }

    // ------------------------------------------------------------------ DOCTOR

    @Test
    void aDoctorSeesOnlyTheirOwnFiguresWithoutAmounts() throws Exception {
        UserAccount drA = doctor();
        UserAccount drB = doctor();
        Patient patient = patientProfile();
        Patient otherPatient = patientProfile();
        appointment(drA, patient, inCurrentMonth(8), "TERMINE");
        appointment(drA, patient, inCurrentMonth(9), "TERMINE");
        appointment(drA, patient, inCurrentMonth(10), "ABSENT");
        appointment(drA, patient, inCurrentMonth(11), "ANNULE");
        for (int h = 8; h <= 10; h++) {
            appointment(drB, otherPatient, inCurrentMonth(h), "CONFIRME");
        }

        String a = body(DOCTOR, bearer(drA));
        String month = currentMonth().toString();
        List<Map<String, Object>> byStatus = JsonPath.read(a, "$.appointmentsByStatus[?(@.month == '" + month + "')]");
        assertThat(byStatus).extracting(r -> r.get("status") + "=" + r.get("appointments"))
                .containsExactlyInAnyOrder("ABSENT=1", "ANNULE=1", "TERMINE=2");
        Map<String, Object> outcome = JsonPath.<List<Map<String, Object>>>read(a,
                "$.outcomes[?(@.month == '" + month + "')]").getFirst();
        assertThat(outcome).containsEntry("booked", 4).containsEntry("completed", 2).containsEntry("noShow", 1)
                .containsEntry("cancelled", 1);
        assertThat(new BigDecimal(outcome.get("noShowRate").toString())).isEqualByComparingTo("0.3333");
        assertThat(new BigDecimal(outcome.get("cancellationRate").toString())).isEqualByComparingTo("0.25");
        Map<String, Object> lead = JsonPath.<List<Map<String, Object>>>read(a,
                "$.leadTimes[?(@.month == '" + month + "')]").getFirst();
        assertThat(lead).containsEntry("appointments", 4);
        assertThat(new BigDecimal(lead.get("medianLeadHours").toString())).isEqualByComparingTo("48");

        String b = body(DOCTOR, bearer(drB));
        assertThat(JsonPath.<List<String>>read(b, "$.appointmentsByStatus[?(@.month == '" + month + "')].status"))
                .containsExactly("CONFIRME");
        assertThat(JsonPath.<List<Integer>>read(b, "$.outcomes[?(@.month == '" + month + "')].booked"))
                .containsExactly(3);

        for (String json : List.of(a, b)) {
            assertThat(json).doesNotContain("doctorId", "Tnd", "documentsUploaded", "invoic", "payment",
                    drA.getId().toString(), drB.getId().toString(), patient.getId().toString(),
                    otherPatient.getId().toString());
        }
        assertThat(JsonPath.<Map<String, Object>>read(a, "$")).containsOnlyKeys("period", "appointmentsByStatus",
                "outcomes", "leadTimes", "workload", "clinicalActivity");
    }

    @Test
    void aDoctorGetsTheSameFiguresAsTheirPhase7Views() throws Exception {
        UserAccount dr = doctor();
        Patient patient = patientProfile();
        appointment(dr, patient, inCurrentMonth(8), "TERMINE");
        appointment(dr, patient, inCurrentMonth(9), "ABSENT");
        appointment(dr, patient, inCurrentMonth(10), "CONFIRME");
        Provisioned p = provision(dr);
        String json = body(DOCTOR, bearer(dr));
        String month = currentMonth().toString();

        try (Connection c = open(p)) {
            Map<String, Object> view = rows(c, "SELECT * FROM reporting_doctor.my_appointment_outcomes_monthly "
                    + "WHERE month = '" + month + "'").getFirst();
            Map<String, Object> api = JsonPath.<List<Map<String, Object>>>read(json,
                    "$.outcomes[?(@.month == '" + month + "')]").getFirst();
            assertThat(((Number) api.get("booked")).longValue()).isEqualTo(((Number) view.get("booked")).longValue());
            assertThat(((Number) api.get("completed")).longValue())
                    .isEqualTo(((Number) view.get("completed")).longValue());
            assertThat(((Number) api.get("noShow")).longValue()).isEqualTo(((Number) view.get("no_show")).longValue());
            assertThat(new BigDecimal(api.get("noShowRate").toString()))
                    .isEqualByComparingTo((BigDecimal) view.get("no_show_rate"));

            List<Map<String, Object>> daily = rows(c, "SELECT status, sum(appointments) AS n "
                    + "FROM reporting_doctor.my_appointments_daily WHERE day >= '" + month + "' GROUP BY status");
            List<Map<String, Object>> byStatus = JsonPath.read(json,
                    "$.appointmentsByStatus[?(@.month == '" + month + "')]");
            assertThat(byStatus).extracting(r -> r.get("status") + "=" + r.get("appointments"))
                    .containsExactlyInAnyOrderElementsOf(daily.stream()
                            .map(r -> r.get("status") + "=" + ((Number) r.get("n")).longValue()).toList());

            // No consultation yet: both the Phase 7 view and the API are empty.
            assertThat(rows(c, "SELECT * FROM reporting_doctor.my_clinical_activity_monthly")).isEmpty();
            assertThat(JsonPath.<List<Object>>read(json, "$.clinicalActivity")).isEmpty();
        }
    }

    // ------------------------------------------------------------------ SECRETARY

    @Test
    void theSecretarySeesPracticeWideSchedulingWithoutAmountsMedicalActivityOrDoctors() throws Exception {
        UserAccount dr = doctor();
        Patient patient = patientProfile();
        appointment(dr, patient, inCurrentMonth(8), "TERMINE");
        appointment(dr, patient, inCurrentMonth(9), "ANNULE");
        String json = body(SECRETARY, secretary);
        String month = currentMonth().toString();

        assertThat(JsonPath.<Map<String, Object>>read(json, "$")).containsOnlyKeys("period", "appointmentsByStatus",
                "outcomes", "leadTimes", "reschedules", "patients", "notifications");
        assertThat(json).doesNotContain("doctorId", "Tnd", "consultation", "prescription", "invoic", "payment",
                "ageBand", "displayName", dr.getId().toString(), patient.getId().toString());

        // Practice-wide totals, equal to the sum of the ADMIN view over every doctor for that month.
        Map<String, Object> totals = jdbc.queryForMap("SELECT sum(booked) AS booked, sum(completed) AS completed, "
                + "sum(cancelled) AS cancelled FROM reporting.appointment_outcomes_monthly WHERE month = ?::date",
                month);
        Map<String, Object> api = JsonPath.<List<Map<String, Object>>>read(json,
                "$.outcomes[?(@.month == '" + month + "')]").getFirst();
        assertThat(((Number) api.get("booked")).longValue()).isEqualTo(((Number) totals.get("booked")).longValue());
        assertThat(((Number) api.get("completed")).longValue())
                .isEqualTo(((Number) totals.get("completed")).longValue());
        assertThat(((Number) api.get("cancelled")).longValue())
                .isEqualTo(((Number) totals.get("cancelled")).longValue());

        long inMonth = jdbc.queryForObject("SELECT count(*) FROM appointment WHERE (start_at AT TIME ZONE "
                + "'Africa/Tunis')::date >= ?::date AND (start_at AT TIME ZONE 'Africa/Tunis')::date < "
                + "(?::date + INTERVAL '1 month')", Long.class, month, month);
        assertThat(JsonPath.<List<Integer>>read(json, "$.leadTimes[?(@.month == '" + month + "')].appointments"))
                .containsExactly((int) inMonth);
        // The same practice-wide appointment counts as the admin page.
        assertThat(JsonPath.<Object>read(json, "$.appointmentsByStatus"))
                .isEqualTo(JsonPath.read(body(ADMIN, admin), "$.appointmentsByStatus"));
    }

    // ------------------------------------------------------------------ ADMIN

    @Test
    void theAdminGetsEveryReportingViewWithExactAmountsAndK5Suppression() throws Exception {
        Billed b = issued("120.500");
        pay(b.invoiceId(), "CASH", "20.250");
        UUID doctorId = jdbc.queryForObject("SELECT doctor_id FROM invoice WHERE id = ?", UUID.class, b.invoiceId());
        String issuedMonth = jdbc.queryForObject("SELECT date_trunc('month', issued_at AT TIME ZONE "
                + "'Africa/Tunis')::date::text FROM invoice WHERE id = ?", String.class, b.invoiceId());
        String json = body(ADMIN + "?months=24", admin);

        Map<String, Object> inv = JsonPath.<List<Map<String, Object>>>read(json, "$.invoicing[?(@.doctorId == '"
                + doctorId + "' && @.month == '" + issuedMonth + "')]").getFirst();
        assertThat(inv).containsEntry("invoicedTnd", "120.500").containsEntry("paidTnd", "20.250")
                .containsEntry("outstandingTnd", "100.250").containsEntry("cancelledTnd", "0.000");
        assertThat(JsonPath.<List<String>>read(json, "$.receivables[*].bucket"))
                .containsExactly("0-30", "31-60", "61-90", "91+");
        assertThat(JsonPath.<List<String>>read(json, "$.doctors[*].doctorId")).contains(doctorId.toString());

        // k = 5: the age bands are exactly the view's rows; a suppressed band has no count.
        List<Map<String, Object>> view = jdbc.queryForList("SELECT band_order, age_band, patients, suppressed "
                + "FROM reporting.patient_age_bands ORDER BY band_order");
        List<Map<String, Object>> bands = JsonPath.read(json, "$.ageBands");
        assertThat(bands).hasSize(6).hasSameSizeAs(view);
        for (int i = 0; i < view.size(); i++) {
            assertThat(bands.get(i).get("ageBand")).isEqualTo(view.get(i).get("age_band"));
            assertThat(bands.get(i).get("suppressed")).isEqualTo(view.get(i).get("suppressed"));
            Object n = view.get(i).get("patients");
            assertThat(bands.get(i).get("patients") == null ? null : ((Number) bands.get(i).get("patients"))
                    .longValue()).isEqualTo(n == null ? null : ((Number) n).longValue());
            if (Boolean.TRUE.equals(bands.get(i).get("suppressed"))) {
                assertThat(bands.get(i).get("patients")).isNull();
            } else {
                assertThat(((Number) bands.get(i).get("patients")).longValue()).isGreaterThanOrEqualTo(5);
            }
        }

        // No patient identifier or person name other than the doctors' display names.
        assertThat(json).doesNotContain(b.profile().getId().toString(), b.profile().getLastName(),
                b.patientAccount().getEmail(), "fileNumber", "email");
        assertThat(JsonPath.<Map<String, Object>>read(json, "$")).containsOnlyKeys("period", "doctors",
                "appointmentsByStatus", "outcomes", "leadTimes", "workload", "reschedules", "patients", "ageBands",
                "notifications", "medicalActivity", "invoicing", "payments", "receivables", "onlinePayments");
    }

    @Test
    void statisticsWriteNothing() throws Exception {
        String doctor = bearer(doctor());
        String patient = bearer(linkedPatient());
        int audit = count("SELECT count(*) FROM audit_log");
        int exports = count("SELECT count(*) FROM reporting_export_log");
        body(ADMIN, admin);
        body(SECRETARY, secretary);
        body(DOCTOR, doctor);
        body(PATIENT, patient);
        assertThat(count("SELECT count(*) FROM audit_log")).isEqualTo(audit);
        assertThat(count("SELECT count(*) FROM reporting_export_log")).isEqualTo(exports);
    }

    // ------------------------------------------------------------------ PATIENT

    @Test
    void aPatientSeesOnlyTheirOwnAppointmentsInvoicesAndDocuments() throws Exception {
        Billed b = issued("120.500");            // P1, with one past TERMINE appointment (the billed one)
        pay(b.invoiceId(), "CASH", "20.250");
        UserAccount dr = workingDoctor();
        Patient p1 = b.profile();
        Instant next = at(5, "10:00");
        appointment(dr, p1, next, "CONFIRME");
        appointment(dr, p1, at(9, "10:00"), "PLANIFIE");
        appointment(dr, p1, at(12, "10:00"), "ANNULE");          // not upcoming
        // At least two calendar years back: never the year of the billed appointment (at most 301 days back).
        Instant past = Instant.now().minus(Duration.ofDays(800));
        appointment(dr, p1, past, "TERMINE");
        assertThat(mvc.perform(multipart("/api/v1/patients/me/documents")
                        .file(new MockMultipartFile("file", "bilan.pdf", "application/pdf", PDF))
                        .param("category", "LAB_RESULT").param("title", "Bilan")
                        .header(HttpHeaders.AUTHORIZATION, b.patient()))
                .andReturn().getResponse().getStatus()).isEqualTo(201);

        UserAccount p2Account = linkedPatient();
        Patient p2 = profileOf(p2Account);
        appointment(dr, p2, at(6, "11:00"), "CONFIRME");

        String json = body(PATIENT, b.patient());
        assertThat((String) JsonPath.read(json, "$.nextAppointment.start")).isEqualTo(next.toString());
        assertThat((String) JsonPath.read(json, "$.nextAppointment.status")).isEqualTo("CONFIRME");
        assertThat((String) JsonPath.read(json, "$.nextAppointment.doctorName")).startsWith("Dr ");
        assertThat((Integer) JsonPath.read(json, "$.upcomingAppointments")).isEqualTo(2);
        assertThat((Integer) JsonPath.read(json, "$.totalAppointments")).isEqualTo(5);
        assertThat((Integer) JsonPath.read(json, "$.completedVisits")).isEqualTo(2);
        int pastYear = past.atZone(TUNIS).getYear();
        assertThat(JsonPath.<List<Integer>>read(json,
                "$.appointmentsByYear[?(@.year == " + pastYear + " && @.status == 'TERMINE')].appointments"))
                .containsExactly(1);
        assertThat(JsonPath.<Map<String, Object>>read(json, "$.invoices")).containsEntry("invoices", 1)
                .containsEntry("cancelled", 0).containsEntry("invoicedTnd", "120.500")
                .containsEntry("paidTnd", "20.250").containsEntry("outstandingTnd", "100.250");
        long documents = jdbc.queryForObject("SELECT count(*) FROM medical_document WHERE patient_id = ? "
                + "AND status = 'AVAILABLE'", Long.class, p1.getId());
        assertThat(documents).isEqualTo(1);
        assertThat((Integer) JsonPath.read(json, "$.documents")).isEqualTo(1);
        assertThat(json).doesNotContain(p2.getId().toString(), p1.getId().toString(), "diagnos", "notes",
                "title", "Bilan");

        String other = body(PATIENT, bearer(p2Account));
        assertThat((Integer) JsonPath.read(other, "$.totalAppointments")).isEqualTo(1);
        assertThat((Integer) JsonPath.read(other, "$.documents")).isZero();
        assertThat(JsonPath.<Map<String, Object>>read(other, "$.invoices")).containsEntry("invoices", 0)
                .containsEntry("invoicedTnd", "0.000");
        assertThat((String) JsonPath.read(other, "$.nextAppointment.start"))
                .isEqualTo(at(6, "11:00").toString());
    }

    @Test
    void aDraftOrCancelledInvoiceCountsAsThePatientsInvoiceListDoes() throws Exception {
        Billed b = issued("50.000");
        cancel(b.invoiceId());
        UUID draftId = draft(completedAppointment(b.profile()), "[" + line(item("Acte", "30.000"), 1) + "]");
        assertThat(jdbc.queryForObject("SELECT status FROM invoice WHERE id = ?", String.class, draftId))
                .isEqualTo("DRAFT");
        String json = body(PATIENT, b.patient());
        assertThat(JsonPath.<Map<String, Object>>read(json, "$.invoices")).containsEntry("invoices", 1)
                .containsEntry("cancelled", 1).containsEntry("invoicedTnd", "0.000")
                .containsEntry("outstandingTnd", "0.000");
        int listed = JsonPath.<List<Object>>read(body("/api/v1/patients/me/invoices", b.patient()), "$").size();
        assertThat(listed).isEqualTo(1);
    }

    @Test
    void aPatientAccountWithoutALinkedFileGetsTheSameAnswerAsItsOtherPages() throws Exception {
        String pending = bearer(activeUser(Role.PATIENT));
        int invoices = status("/api/v1/patients/me/invoices", pending);
        assertThat(invoices).isNotEqualTo(200);
        assertThat(status(PATIENT, pending)).isEqualTo(invoices);
    }
}
