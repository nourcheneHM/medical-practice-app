package com.cabinet.medical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.crypto.FieldEncryptor;
import com.cabinet.medical.domain.MedicalDocument;
import com.cabinet.medical.service.DocumentProperties;
import com.cabinet.support.Json;
import com.cabinet.support.MedicalTestSupport;
import com.cabinet.user.domain.UserAccount;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Medical data at rest (approved plan §4): v2 ciphertext in every column, record-bound, files unreadable on disk. */
class MedicalEncryptionIT extends MedicalTestSupport {

    @Autowired
    private DocumentProperties documentProperties;
    @Autowired
    private FieldEncryptor encryptor;

    @Test
    void everyMedicalColumnHoldsV2CiphertextWithoutPlaintext() throws Exception {
        Pair pair = pair();
        String doctor = bearer(pair.doctor());
        UUID patientId = pair.patient().getId();
        id(createEntry(doctor, patientId, "ALLERGY", "ARACHIDE-PLAIN").andReturn());
        String consultation = finalized(pair.doctor(), patientId);
        mvc.perform(json(authed(post("/api/v1/consultations/" + consultation + "/addenda"), doctor),
                Json.of("field", "NOTES", "content", "ADDENDUM-PLAIN"))).andExpect(status().isOk());
        id(prescribe(doctor, consultation).andReturn());
        id(uploadAsDoctor(pair.doctor(), patientId, PDF).andReturn());

        List<String> values = jdbc.queryForList("""
                select content from medical_history_entry where patient_id = ?1
                union all select r.content from medical_history_revision r
                    join medical_history_entry e on e.id = r.entry_id where e.patient_id = ?1
                union all select unnest(array[reason, notes, diagnosis, patient_summary]) from consultation
                    where patient_id = ?1
                union all select unnest(array[r.reason, r.notes, r.diagnosis, r.patient_summary])
                    from consultation_revision r join consultation c on c.id = r.consultation_id where c.patient_id = ?1
                union all select a.content from consultation_addendum a
                    join consultation c on c.id = a.consultation_id where c.patient_id = ?1
                union all select content from prescription where patient_id = ?1
                union all select unnest(array[title, original_filename]) from medical_document where patient_id = ?1
                """.replace("?1", "'" + patientId + "'::uuid"), String.class);

        assertThat(values).hasSize(14).allSatisfy(v -> assertThat(v).startsWith("v2:"));
        String all = String.join("|", values);
        for (String plain : List.of("ARACHIDE", "NOTE-CLINIQUE", "Bronchite", "Toux", "Repos", "ADDENDUM",
                "Amoxicilline", "Bilan", "bilan.pdf")) {
            assertThat(all).doesNotContain(plain);
        }
    }

    @Test
    void ciphertextCopiedToAnotherRecordIsRejectedNotDisclosed() throws Exception {
        Pair pair = pair();
        String source = draft(pair.doctor(), pair.patient().getId());
        String target = id(createConsultation(bearer(pair.doctor()), pair.patient().getId(), "Autre", "Autre note",
                null, null).andReturn());

        try (Connection c = connectAs(OWNER); Statement st = c.createStatement()) {
            st.execute("update consultation set notes = (select notes from consultation where id = '" + source
                    + "') where id = '" + target + "'");
        }

        String response = mvc.perform(authed(get("/api/v1/consultations/" + target), bearer(pair.doctor())))
                .andExpect(status().is5xxServerError()).andReturn().getResponse().getContentAsString();
        assertThat(response).doesNotContain("NOTE-CLINIQUE-SECRETE");
        mvc.perform(authed(get("/api/v1/consultations/" + source), bearer(pair.doctor())))
                .andExpect(status().isOk());
    }

    @Test
    void storedFilesAreEncryptedAndTamperingBlocksTheDownload() throws Exception {
        Pair pair = pair();
        String doc = id(uploadAsDoctor(pair.doctor(), pair.patient().getId(), PDF).andReturn());
        String key = jdbc.queryForObject("select storage_key from medical_document where id = ?::uuid", String.class,
                doc);
        Path file = Path.of(documentProperties.storageDir()).resolve(key + ".enc");

        byte[] onDisk = Files.readAllBytes(file);
        assertThat(new String(onDisk, StandardCharsets.ISO_8859_1)).startsWith("v2:").doesNotContain("%PDF")
                .doesNotContain("synthetic");

        onDisk[onDisk.length - 5] ^= 0x01;
        Files.write(file, onDisk);
        expectIntegrityFailure("/api/v1/documents/" + doc + "/content", pair.doctor(), doc, pair.patient().getId());
    }

    @Test
    void validCiphertextOfOtherContentFailsTheHashCheckAndAMissingFileIsAnIntegrityFailure() throws Exception {
        Pair pair = pair();
        String doc = id(upload(bearer(pair.patientAccount()), "/api/v1/patients/me/documents", PDF, "a.pdf",
                "application/pdf").andReturn());
        String key = jdbc.queryForObject("select storage_key from medical_document where id = ?::uuid", String.class,
                doc);
        Path file = Path.of(documentProperties.storageDir()).resolve(key + ".enc");

        // correctly encrypted and bound to this document, but not the uploaded content: only SHA-256 detects it
        Files.write(file, encryptor.encryptBytesBound("%PDF-1.7 substituted".getBytes(StandardCharsets.US_ASCII),
                MedicalDocument.FILE_COLUMN, UUID.fromString(doc)));
        expectIntegrityFailure("/api/v1/patients/me/documents/" + doc + "/content", pair.patientAccount(), doc,
                pair.patient().getId());

        Files.delete(file);
        expectIntegrityFailure("/api/v1/documents/" + doc + "/content", pair.doctor(), doc, pair.patient().getId());
    }

    /** 500 DOCUMENT_INTEGRITY_FAILED, no content, no DOWNLOAD row, one committed INTEGRITY_FAILURE row. */
    private void expectIntegrityFailure(String url, UserAccount actor, String doc, UUID patientId) throws Exception {
        long before = auditCount(actor.getId(), "INTEGRITY_FAILURE", "MEDICAL_DOCUMENT");
        String response = mvc.perform(authed(get(url), bearer(actor)))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("DOCUMENT_INTEGRITY_FAILED"))
                .andReturn().getResponse().getContentAsString();
        assertThat(response).doesNotContain("synthetic", "substituted", "PDF");
        assertThat(auditCount(actor.getId(), "DOWNLOAD", "MEDICAL_DOCUMENT")).isZero();
        assertThat(auditCount(actor.getId(), "INTEGRITY_FAILURE", "MEDICAL_DOCUMENT")).isEqualTo(before + 1);
        assertThat(jdbc.queryForObject("select count(*) from audit_log where actor_id = ? and action = "
                        + "'INTEGRITY_FAILURE' and target_id = ?::uuid and patient_id = ? and actor_role is not null",
                Long.class, actor.getId(), doc, patientId)).isEqualTo(before + 1);
    }
}
