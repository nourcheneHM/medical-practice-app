package com.cabinet.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.cabinet.patient.domain.Patient;
import com.cabinet.user.domain.UserAccount;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/** Fixtures for the Phase 4 tests: authorized doctor/patient pairs, consultations, uploads through the API. */
public abstract class MedicalTestSupport extends SchedulingTestSupport {

    /** Minimal valid files (types are detected from these leading bytes). */
    protected static final byte[] PDF = "%PDF-1.7\n% synthetic test document\n%%EOF".getBytes(StandardCharsets.US_ASCII);
    protected static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 13};

    /** A doctor and a linked patient account with an active assignment between them. */
    protected record Pair(UserAccount doctor, UserAccount patientAccount, Patient patient) {
    }

    protected Pair pair() {
        UserAccount doctor = doctor();
        UserAccount account = linkedPatient();
        Patient patient = profileOf(account);
        assign(doctor, patient);
        return new Pair(doctor, account, patient);
    }

    protected ResultActions createEntry(String bearer, UUID patientId, String category, String content)
            throws Exception {
        return mvc.perform(json(authed(post("/api/v1/patients/" + patientId + "/history-entries"), bearer),
                Json.of("category", category, "content", content)));
    }

    protected ResultActions createConsultation(String bearer, UUID patientId, String reason, String notes,
                                               String diagnosis, String summary) throws Exception {
        return mvc.perform(json(authed(post("/api/v1/patients/" + patientId + "/consultations"), bearer),
                Json.of("reason", reason, "notes", notes, "diagnosis", diagnosis, "patientSummary", summary)));
    }

    /** Creates a draft as {@code doctor} and returns its id (fails if not 201). */
    protected String draft(UserAccount doctor, UUID patientId) throws Exception {
        return id(createConsultation(bearer(doctor), patientId, "Toux persistante", "NOTE-CLINIQUE-SECRETE",
                "Bronchite aiguë", "Repos et hydratation").andReturn());
    }

    /** Creates and finalizes a consultation; returns its id. */
    protected String finalized(UserAccount doctor, UUID patientId) throws Exception {
        String id = draft(doctor, patientId);
        expectStatus(finalizeConsultation(bearer(doctor), id).andReturn(), 200);
        return id;
    }

    protected ResultActions finalizeConsultation(String bearer, String consultationId) throws Exception {
        return mvc.perform(authed(post("/api/v1/consultations/" + consultationId + "/finalize"), bearer));
    }

    protected ResultActions prescribe(String bearer, String consultationId) throws Exception {
        return mvc.perform(json(authed(post("/api/v1/consultations/" + consultationId + "/prescriptions"), bearer),
                "{\"items\":[{\"medication\":\"Amoxicilline 1 g\",\"dosage\":\"1 comprimé\","
                        + "\"frequency\":\"2 fois par jour\",\"duration\":\"7 jours\",\"instructions\":null}]}"));
    }

    protected ResultActions upload(String bearer, String url, byte[] content, String filename, String declaredType)
            throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", filename, declaredType, content);
        return mvc.perform(multipart(url).file(file).param("category", "LAB_RESULT")
                .param("title", "Bilan sanguin").header(HttpHeaders.AUTHORIZATION, bearer));
    }

    protected ResultActions uploadAsDoctor(UserAccount doctor, UUID patientId, byte[] content) throws Exception {
        return upload(bearer(doctor), "/api/v1/patients/" + patientId + "/documents", content, "bilan.pdf",
                "application/pdf");
    }

    protected ResultActions withdraw(String bearer, String url) throws Exception {
        return mvc.perform(authed(patch(url), bearer));
    }

    protected static String id(MvcResult result) throws Exception {
        expectStatus(result, 201);
        return read(result, "$.id");
    }

    protected static void expectStatus(MvcResult result, int status) throws Exception {
        if (result.getResponse().getStatus() != status) {
            throw new AssertionError("Expected " + status + " but got " + result.getResponse().getStatus() + ": "
                    + result.getResponse().getContentAsString());
        }
    }

    protected long auditCount(UUID actorId, String action, String targetType) {
        return jdbc.queryForObject("select count(*) from audit_log where actor_id = ? and action = ? "
                + "and target_type = ?", Long.class, actorId, action, targetType);
    }
}
