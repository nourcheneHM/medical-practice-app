package com.cabinet.medical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.support.Json;
import com.cabinet.support.MedicalTestSupport;
import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** What patients see of their own record (approved plan §2, §5.3): never drafts, never clinical notes. */
class PatientMedicalViewIT extends MedicalTestSupport {

    private String body(String bearer, String path) throws Exception {
        return mvc.perform(authed(get("/api/v1/patients/me/" + path), bearer))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    @Test
    void patientsSeeFinalizedConsultationsWithoutNotesAndOnlyPatientVisibleAddenda() throws Exception {
        Pair pair = pair();
        String doctor = bearer(pair.doctor());
        String patient = bearer(pair.patientAccount());
        String draft = draft(pair.doctor(), pair.patient().getId());
        String done = finalized(pair.doctor(), pair.patient().getId());
        for (String field : List.of("NOTES", "GENERAL", "DIAGNOSIS")) {
            mvc.perform(json(authed(post("/api/v1/consultations/" + done + "/addenda"), doctor),
                    Json.of("field", field, "content", "ADDENDUM-" + field))).andExpect(status().isOk());
        }
        id(prescribe(doctor, done).andReturn());
        // a prescription can be issued in a draft too: it stays hidden from the patient
        id(prescribe(doctor, draft).andReturn());

        String list = body(patient, "consultations");
        assertThat(JsonPath.<List<String>>read(list, "$.content[*].id")).containsExactly(done);
        String one = body(patient, "consultations/" + done);
        assertThat(JsonPath.<Map<String, Object>>read(one, "$").keySet())
                .containsExactlyInAnyOrder("id", "consultedAt", "doctor", "reason", "diagnosis", "patientSummary",
                        "addenda");
        assertThat(JsonPath.<Map<String, Object>>read(one, "$.addenda[0]").keySet())
                .containsExactlyInAnyOrder("field", "content", "createdAt");
        assertThat(JsonPath.<List<String>>read(one, "$.addenda[*].field")).containsExactly("DIAGNOSIS");
        assertThat(one).contains("Bronchite aiguë", "Repos et hydratation")
                .doesNotContain("NOTE-CLINIQUE-SECRETE", "ADDENDUM-NOTES", "ADDENDUM-GENERAL");

        mvc.perform(authed(get("/api/v1/patients/me/consultations/" + draft), patient))
                .andExpect(status().isNotFound());

        String prescriptions = body(patient, "prescriptions");
        assertThat(JsonPath.<List<String>>read(prescriptions, "$.content[*].consultationId")).containsExactly(done);

        String record = body(patient, "medical-record");
        assertThat(record).doesNotContain("NOTE-CLINIQUE-SECRETE", "ADDENDUM-NOTES", "ADDENDUM-GENERAL", draft);
        assertThat(JsonPath.<Map<String, Object>>read(record, "$").keySet())
                .containsExactlyInAnyOrder("historyEntries", "consultations", "prescriptions", "documents");
    }

    @Test
    void draftsAreVisibleOnlyToTheirAuthor() throws Exception {
        Pair pair = pair();
        var colleague = doctor();
        assign(colleague, pair.patient());
        String draft = draft(pair.doctor(), pair.patient().getId());
        String done = finalized(pair.doctor(), pair.patient().getId());
        String path = "/api/v1/patients/" + pair.patient().getId() + "/consultations";

        String own = mvc.perform(authed(get(path), bearer(pair.doctor()))).andReturn().getResponse()
                .getContentAsString();
        assertThat(JsonPath.<List<String>>read(own, "$.content[*].id")).containsExactlyInAnyOrder(draft, done);
        String theirs = mvc.perform(authed(get(path), bearer(colleague))).andReturn().getResponse()
                .getContentAsString();
        assertThat(JsonPath.<List<String>>read(theirs, "$.content[*].id")).containsExactly(done);
        mvc.perform(authed(get("/api/v1/consultations/" + draft), bearer(colleague)))
                .andExpect(status().isNotFound());
        mvc.perform(authed(get("/api/v1/consultations/" + done), bearer(colleague)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notes").value("NOTE-CLINIQUE-SECRETE"));
    }

    @Test
    void historyEntriesAndDocumentFieldSets() throws Exception {
        Pair pair = pair();
        String doctor = bearer(pair.doctor());
        String patient = bearer(pair.patientAccount());
        id(createEntry(doctor, pair.patient().getId(), "ALLERGY", "Arachide").andReturn());
        String withdrawn = id(uploadAsDoctor(pair.doctor(), pair.patient().getId(), PDF).andReturn());
        withdraw(doctor, "/api/v1/documents/" + withdrawn + "/withdraw").andExpect(status().isOk());
        String own = id(upload(patient, "/api/v1/patients/me/documents", PNG, "photo.png", "image/png").andReturn());

        String history = body(patient, "history-entries");
        assertThat(JsonPath.<Map<String, Object>>read(history, "$[0]").keySet())
                .containsExactlyInAnyOrder("id", "category", "content", "status", "updatedAt");

        String documents = body(patient, "documents");
        assertThat(JsonPath.<List<String>>read(documents, "$.content[*].id")).containsExactly(own);
        assertThat(JsonPath.<Map<String, Object>>read(documents, "$.content[0]").keySet())
                .containsExactlyInAnyOrder("id", "category", "title", "originalFilename", "contentType", "sizeBytes",
                        "uploadedAt", "uploaderRole", "uploadedByMe");
        assertThat(JsonPath.<Boolean>read(documents, "$.content[0].uploadedByMe")).isTrue();
        mvc.perform(authed(get("/api/v1/patients/me/documents/" + withdrawn + "/content"), patient))
                .andExpect(status().isNotFound());
    }

    @Test
    void patientsCannotReachAnotherPatientsData() throws Exception {
        Pair mine = pair();
        Pair other = pair();
        String theirDoc = id(uploadAsDoctor(other.doctor(), other.patient().getId(), PDF).andReturn());
        String theirConsultation = finalized(other.doctor(), other.patient().getId());
        String me = bearer(mine.patientAccount());

        mvc.perform(authed(get("/api/v1/patients/me/documents/" + theirDoc + "/content"), me))
                .andExpect(status().isNotFound());
        mvc.perform(authed(get("/api/v1/patients/me/consultations/" + theirConsultation), me))
                .andExpect(status().isNotFound());
        withdraw(me, "/api/v1/patients/me/documents/" + theirDoc + "/withdraw").andExpect(status().isNotFound());
    }
}
