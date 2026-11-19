package com.cabinet.medical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.support.Json;
import com.cabinet.support.MedicalTestSupport;
import com.cabinet.user.domain.UserAccount;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Revisions, finalization lock, addenda, cancellation and "nothing is deleted" (approved plan §5–§7, §12). */
class MedicalLifecycleIT extends MedicalTestSupport {

    @Test
    void historyEntriesKeepEveryVersion() throws Exception {
        Pair pair = pair();
        String doctor = bearer(pair.doctor());
        String entry = id(createEntry(doctor, pair.patient().getId(), "ALLERGY", "Pénicilline").andReturn());

        mvc.perform(json(authed(put("/api/v1/history-entries/" + entry), doctor),
                        Json.of("category", "ALLERGY", "content", "Pénicilline (sévère)", "status", "INACTIVE")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INACTIVE"));
        mvc.perform(authed(get("/api/v1/history-entries/" + entry + "/revisions"), doctor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].content").value("Pénicilline"))
                .andExpect(jsonPath("$[1].content").value("Pénicilline (sévère)"));

        // any authorized doctor may maintain the shared antecedents
        UserAccount colleague = doctor();
        assign(colleague, pair.patient());
        mvc.perform(json(authed(put("/api/v1/history-entries/" + entry), bearer(colleague)),
                        Json.of("category", "ALLERGY", "content", "Pénicilline", "status", "ACTIVE")))
                .andExpect(status().isOk());
        createEntry(doctor, pair.patient().getId(), "UNKNOWN", "x").andExpect(status().isBadRequest());
        createEntry(doctor, pair.patient().getId(), "ALLERGY", " ").andExpect(status().isBadRequest());
    }

    @Test
    void draftsAreRevisedThenFinalizationLocksAndAddendaAppend() throws Exception {
        Pair pair = pair();
        String doctor = bearer(pair.doctor());
        String id = draft(pair.doctor(), pair.patient().getId());

        mvc.perform(json(authed(put("/api/v1/consultations/" + id), doctor),
                        Json.of("reason", "Toux", "notes", "N2", "diagnosis", "D2", "patientSummary", "S2")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.notes").value("N2"));
        mvc.perform(authed(post("/api/v1/consultations/" + id + "/addenda"), doctor)
                        .contentType("application/json").content(Json.of("field", "NOTES", "content", "x")))
                .andExpect(status().isConflict());

        // only the author edits or finalizes
        UserAccount colleague = doctor();
        assign(colleague, pair.patient());
        finalizeConsultation(bearer(colleague), id).andExpect(status().isNotFound());

        finalizeConsultation(doctor, id)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FINALIZED"))
                .andExpect(jsonPath("$.finalizedAt").isNotEmpty());
        mvc.perform(json(authed(put("/api/v1/consultations/" + id), doctor), Json.of("reason", "changed")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONSULTATION_FINALIZED"));
        finalizeConsultation(doctor, id)
                .andExpect(jsonPath("$.code").value("CONSULTATION_FINALIZED"));
        mvc.perform(json(authed(post("/api/v1/consultations/" + id + "/addenda"), bearer(colleague)),
                        Json.of("field", "GENERAL", "content", "x")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_AUTHOR"));
        mvc.perform(json(authed(post("/api/v1/consultations/" + id + "/addenda"), doctor),
                        Json.of("field", "DIAGNOSIS", "content", "Correction: bronchite virale")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.addenda.length()").value(1))
                .andExpect(jsonPath("$.diagnosis").value("D2"));

        mvc.perform(authed(get("/api/v1/consultations/" + id + "/revisions"), doctor))
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].notes").value("NOTE-CLINIQUE-SECRETE"));

        // the database refuses changes to a finalized consultation even for the application role
        try (Connection c = connectAs(APP); Statement st = c.createStatement()) {
            assertThatThrownBy(() -> st.execute("update consultation set status = 'DRAFT' where id = '" + id + "'"))
                    .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23514"));
        }
    }

    @Test
    void consultationsMayReferenceOnlyTheDoctorsOwnAppointmentWithThePatientWithoutChangingIt() throws Exception {
        UserAccount doctor = workingDoctor();
        var patient = patientProfile();
        String appointment = bookAsSecretary(doctor, patient, at(2, "09:00"));
        String other = bookAsSecretary(doctor, patientProfile(), at(2, "10:00"));

        mvc.perform(json(authed(post("/api/v1/patients/" + patient.getId() + "/consultations"), bearer(doctor)),
                        Json.of("appointmentId", other, "reason", "x")))
                .andExpect(status().isBadRequest());
        mvc.perform(json(authed(post("/api/v1/patients/" + patient.getId() + "/consultations"), bearer(doctor)),
                        Json.of("appointmentId", appointment, "reason", "x")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.appointmentId").value(appointment));
        assertThat(appointmentStatus(appointment)).isEqualTo("CONFIRME");
        mvc.perform(json(authed(post("/api/v1/patients/" + patient.getId() + "/consultations"), bearer(doctor)),
                        Json.of("consultedAt", clock.instant().plusSeconds(3600).toString())))
                .andExpect(status().isBadRequest());
    }

    @Test
    void prescriptionsAreIssuedAndCancelledByTheirAuthorOnly() throws Exception {
        Pair pair = pair();
        String doctor = bearer(pair.doctor());
        String consultation = finalized(pair.doctor(), pair.patient().getId());
        UserAccount colleague = doctor();
        assign(colleague, pair.patient());

        prescribe(bearer(colleague), consultation).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_AUTHOR"));
        mvc.perform(json(authed(post("/api/v1/consultations/" + consultation + "/prescriptions"), doctor),
                "{\"items\":[]}")).andExpect(status().isBadRequest());
        mvc.perform(json(authed(post("/api/v1/consultations/" + consultation + "/prescriptions"), doctor),
                "{\"items\":[{\"medication\":\" \"}]}")).andExpect(status().isBadRequest());

        String id = id(prescribe(doctor, consultation).andReturn());
        mvc.perform(authed(get("/api/v1/prescriptions/" + id), bearer(colleague)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].medication").value("Amoxicilline 1 g"))
                .andExpect(jsonPath("$.status").value("ACTIVE"));
        mvc.perform(authed(patch("/api/v1/prescriptions/" + id + "/cancel"), bearer(colleague)))
                .andExpect(status().isForbidden());
        for (int i = 0; i < 2; i++) {
            mvc.perform(authed(patch("/api/v1/prescriptions/" + id + "/cancel"), doctor))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("CANCELLED"));
        }
        assertThat(auditCount(pair.doctor().getId(), "UPDATE", "PRESCRIPTION")).as("idempotent").isEqualTo(1);
        mvc.perform(authed(get("/api/v1/patients/me/prescriptions"), bearer(pair.patientAccount())))
                .andExpect(jsonPath("$.content[0].status").value("CANCELLED"));
    }

    @Test
    void theApplicationRoleCannotDeleteMedicalDataOrRewriteHistory() throws SQLException {
        try (Connection c = connectAs(APP); Statement st = c.createStatement()) {
            for (String table : List.of("medical_history_entry", "medical_history_revision", "consultation",
                    "consultation_revision", "consultation_addendum", "prescription", "medical_document")) {
                assertThatThrownBy(() -> st.execute("delete from " + table))
                        .as(table).isInstanceOfSatisfying(SQLException.class,
                                e -> assertThat(e.getSQLState()).isEqualTo("42501"));
                assertThatThrownBy(() -> st.execute("truncate " + table))
                        .as(table).isInstanceOfSatisfying(SQLException.class,
                                e -> assertThat(e.getSQLState()).isEqualTo("42501"));
            }
            for (String table : List.of("medical_history_revision", "consultation_revision",
                    "consultation_addendum")) {
                assertThatThrownBy(() -> st.execute("update " + table + " set id = id"))
                        .as(table).isInstanceOfSatisfying(SQLException.class,
                                e -> assertThat(e.getSQLState()).isEqualTo("42501"));
            }
            assertThatThrownBy(() -> st.execute("update audit_log set patient_id = null"))
                    .isInstanceOf(SQLException.class);
        }
    }
}
