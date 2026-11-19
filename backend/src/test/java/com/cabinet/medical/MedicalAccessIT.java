package com.cabinet.medical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.security.Role;
import com.cabinet.doctor.domain.DoctorPatientAssignment;
import com.cabinet.patient.domain.Patient;
import com.cabinet.support.Json;
import com.cabinet.support.MedicalTestSupport;
import com.cabinet.user.domain.UserAccount;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Access matrix (approved plan §12, AC-02, AC-04, AC-07). */
class MedicalAccessIT extends MedicalTestSupport {

    /** Every doctor endpoint, against real ids of the given pair. */
    private List<MockHttpServletRequestBuilder> doctorEndpoints(UUID patientId, String entryId, String consultationId,
                                                                String prescriptionId, String documentId) {
        String p = "/api/v1/patients/" + patientId;
        String body = Json.of("category", "ALLERGY", "content", "x", "status", "ACTIVE");
        String consultation = Json.of("reason", "x");
        return List.of(
                get(p + "/medical-record"),
                get(p + "/history-entries"),
                json(post(p + "/history-entries"), body),
                json(put("/api/v1/history-entries/" + entryId), body),
                get("/api/v1/history-entries/" + entryId + "/revisions"),
                get(p + "/consultations"),
                json(post(p + "/consultations"), consultation),
                get("/api/v1/consultations/" + consultationId),
                json(put("/api/v1/consultations/" + consultationId), consultation),
                post("/api/v1/consultations/" + consultationId + "/finalize"),
                json(post("/api/v1/consultations/" + consultationId + "/addenda"),
                        Json.of("field", "GENERAL", "content", "x")),
                get("/api/v1/consultations/" + consultationId + "/revisions"),
                json(post("/api/v1/consultations/" + consultationId + "/prescriptions"),
                        "{\"items\":[{\"medication\":\"x\"}]}"),
                get(p + "/prescriptions"),
                get("/api/v1/prescriptions/" + prescriptionId),
                patch("/api/v1/prescriptions/" + prescriptionId + "/cancel"),
                get(p + "/documents"),
                get("/api/v1/documents/" + documentId),
                get("/api/v1/documents/" + documentId + "/content"),
                patch("/api/v1/documents/" + documentId + "/withdraw"));
    }

    private record Fixture(Pair pair, String entryId, String consultationId, String prescriptionId,
                           String documentId) {
        List<MockHttpServletRequestBuilder> endpoints(MedicalAccessIT test) {
            return test.doctorEndpoints(pair.patient().getId(), entryId, consultationId, prescriptionId, documentId);
        }
    }

    private Fixture fixture() throws Exception {
        Pair pair = pair();
        String doctor = bearer(pair.doctor());
        String entry = id(createEntry(doctor, pair.patient().getId(), "ALLERGY", "Pénicilline").andReturn());
        String consultation = finalized(pair.doctor(), pair.patient().getId());
        String prescription = id(prescribe(doctor, consultation).andReturn());
        String document = id(uploadAsDoctor(pair.doctor(), pair.patient().getId(), PDF).andReturn());
        return new Fixture(pair, entry, consultation, prescription, document);
    }

    @Test
    void secretariesAdminsAndPatientsAreRefusedOnEveryDoctorEndpoint() throws Exception {
        Fixture f = fixture();
        long auditBefore = jdbc.queryForObject("select count(*) from audit_log", Long.class);
        for (Role role : List.of(Role.SECRETARY, Role.ADMIN, Role.PATIENT)) {
            String bearer = bearer(role == Role.PATIENT ? f.pair().patientAccount() : activeUser(role));
            for (MockHttpServletRequestBuilder request : f.endpoints(this)) {
                mvc.perform(authed(request, bearer))
                        .andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
            }
        }
        assertThat(jdbc.queryForObject("select count(*) from audit_log", Long.class))
                .as("refused requests are not audited").isEqualTo(auditBefore);
    }

    @Test
    void unauthorizedDoctorsGetNotFoundEverywhere() throws Exception {
        Fixture f = fixture();
        String stranger = bearer(doctor());
        for (MockHttpServletRequestBuilder request : f.endpoints(this)) {
            mvc.perform(authed(request, stranger)).andExpect(status().isNotFound());
        }
        mvc.perform(authed(get("/api/v1/patients/" + UUID.randomUUID() + "/medical-record"), stranger))
                .andExpect(status().isNotFound());
    }

    @Test
    void patientEndpointsAreForPatientsOnly() throws Exception {
        for (Role role : List.of(Role.DOCTOR, Role.SECRETARY, Role.ADMIN)) {
            String bearer = bearer(activeUser(role));
            for (String path : List.of("medical-record", "history-entries", "consultations", "prescriptions",
                    "documents")) {
                mvc.perform(authed(get("/api/v1/patients/me/" + path), bearer)).andExpect(status().isForbidden());
            }
        }
        mvc.perform(get("/api/v1/patients/me/medical-record")).andExpect(status().isUnauthorized());
    }

    @Test
    void adminAuditViewIsForAdminsOnly() throws Exception {
        String range = "?from=2026-01-01T00:00:00Z&to=2026-12-31T00:00:00Z";
        for (Role role : List.of(Role.DOCTOR, Role.SECRETARY, Role.PATIENT)) {
            mvc.perform(authed(get("/api/v1/audit" + range), bearer(activeUser(role))))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(authed(get("/api/v1/audit" + range), bearer(activeUser(Role.ADMIN)))).andExpect(status().isOk());
    }

    @Test
    void accessFollowsAssignmentsAndAppointments() throws Exception {
        UserAccount doctor = workingDoctor();
        Patient patient = patientProfile();
        String record = "/api/v1/patients/" + patient.getId() + "/medical-record";

        mvc.perform(authed(get(record), bearer(doctor))).andExpect(status().isNotFound());

        DoctorPatientAssignment assignment = assign(doctor, patient);
        mvc.perform(authed(get(record), bearer(doctor))).andExpect(status().isOk());
        assignment.revoke(doctor.getId(), clock.instant());
        assignmentRepository.saveAndFlush(assignment);
        mvc.perform(authed(get(record), bearer(doctor))).andExpect(status().isNotFound());

        String appointment = bookAsSecretary(doctor, patient, at(2, "09:00"));
        mvc.perform(authed(get(record), bearer(doctor))).andExpect(status().isOk());
        setStatus(bearer(activeUser(Role.SECRETARY)), appointment, "ANNULE").andExpect(status().isOk());
        mvc.perform(authed(get(record), bearer(doctor))).andExpect(status().isNotFound());
    }

    @Test
    void pendingPatientsGetConflictAndArchivedRecordsAreReadOnly() throws Exception {
        String pending = bearer(activeUser(Role.PATIENT));
        mvc.perform(authed(get("/api/v1/patients/me/medical-record"), pending))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PATIENT_PROFILE_PENDING"));

        Pair pair = pair();
        String doctor = bearer(pair.doctor());
        id(createEntry(doctor, pair.patient().getId(), "ALLERGY", "Pollen").andReturn());
        Patient archived = patientRepository.findById(pair.patient().getId()).orElseThrow();
        archived.setActive(false);
        patientRepository.saveAndFlush(archived);

        String own = bearer(pair.patientAccount());
        mvc.perform(authed(get("/api/v1/patients/me/history-entries"), own))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].content").value("Pollen"));
        upload(own, "/api/v1/patients/me/documents", PDF, "scan.pdf", "application/pdf")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEDICAL_RECORD_READ_ONLY"));
        mvc.perform(authed(get("/api/v1/patients/" + archived.getId() + "/medical-record"), doctor))
                .andExpect(status().isNotFound());
    }
}
