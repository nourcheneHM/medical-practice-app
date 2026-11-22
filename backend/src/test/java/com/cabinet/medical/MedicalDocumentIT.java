package com.cabinet.medical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.support.MedicalTestSupport;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** Documents (approved plan §8): content-based types, size limit, uploader-only withdrawal, secure downloads. */
class MedicalDocumentIT extends MedicalTestSupport {

    @Test
    void typesAreDetectedFromTheContentNotTheNameOrDeclaredType() throws Exception {
        Pair pair = pair();
        String url = "/api/v1/patients/me/documents";
        String patient = bearer(pair.patientAccount());

        byte[] exe = "MZ\u0090\u0000 fake executable".getBytes(StandardCharsets.ISO_8859_1);
        byte[] html = "<html><script>alert(1)</script>%PDF-1.7".getBytes(StandardCharsets.US_ASCII);
        for (byte[] bad : new byte[][] {exe, html, "plain text".getBytes(StandardCharsets.US_ASCII)}) {
            upload(patient, url, bad, "scan.pdf", "application/pdf")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("DOCUMENT_TYPE_NOT_ALLOWED"));
        }
        upload(patient, url, new byte[0], "empty.pdf", "application/pdf").andExpect(status().isBadRequest());

        // a real PNG declared as PDF with an .exe name: stored with the detected type
        upload(patient, url, PNG, "photo.exe", "application/pdf")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.contentType").value("image/png"))
                .andExpect(jsonPath("$.uploaderRole").value("PATIENT"));
        assertThat(jdbc.queryForObject("select count(*) from medical_document where patient_id = ?", Long.class,
                pair.patient().getId())).isEqualTo(1);
    }

    @Test
    void filesOverTenMegabytesAreRefused() throws Exception {
        Pair pair = pair();
        byte[] big = Arrays.copyOf(PDF, 10 * 1024 * 1024 + 1);
        uploadAsDoctor(pair.doctor(), pair.patient().getId(), big)
                .andExpect(status().isContentTooLarge())
                .andExpect(jsonPath("$.code").value("DOCUMENT_TOO_LARGE"));
        byte[] limit = Arrays.copyOf(PDF, 10 * 1024 * 1024);
        uploadAsDoctor(pair.doctor(), pair.patient().getId(), limit).andExpect(status().isCreated());
    }

    @Test
    void downloadsAreIdenticalAndServedAsAttachments() throws Exception {
        Pair pair = pair();
        String doc = id(upload(bearer(pair.doctor()), "/api/v1/patients/" + pair.patient().getId() + "/documents",
                PDF, "../../rapport \"final\".pdf", "text/html").andReturn());

        for (String[] call : new String[][] {
                {"/api/v1/documents/" + doc + "/content", bearer(pair.doctor())},
                {"/api/v1/patients/me/documents/" + doc + "/content", bearer(pair.patientAccount())}}) {
            mvc.perform(authed(get(call[0]), call[1]))
                    .andExpect(status().isOk())
                    .andExpect(content().bytes(PDF))
                    .andExpect(content().contentType("application/pdf"))
                    .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(header().string("Content-Disposition",
                            org.hamcrest.Matchers.allOf(org.hamcrest.Matchers.startsWith("attachment;"),
                                    org.hamcrest.Matchers.containsString("rapport"),
                                    org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("..")))));
        }
    }

    @Test
    void onlyTheUploaderWithdrawsAndDoctorsStillSeeWithdrawnDocuments() throws Exception {
        Pair pair = pair();
        String doctor = bearer(pair.doctor());
        String patient = bearer(pair.patientAccount());
        String byDoctor = id(uploadAsDoctor(pair.doctor(), pair.patient().getId(), PDF).andReturn());
        String byPatient = id(upload(patient, "/api/v1/patients/me/documents", PDF, "a.pdf", "application/pdf")
                .andReturn());

        withdraw(patient, "/api/v1/patients/me/documents/" + byDoctor + "/withdraw")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_AUTHOR"));
        withdraw(doctor, "/api/v1/documents/" + byPatient + "/withdraw")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_AUTHOR"));

        withdraw(patient, "/api/v1/patients/me/documents/" + byPatient + "/withdraw").andExpect(status().isOk());
        withdraw(doctor, "/api/v1/documents/" + byDoctor + "/withdraw")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WITHDRAWN"));

        mvc.perform(authed(get("/api/v1/patients/" + pair.patient().getId() + "/documents"), doctor))
                .andExpect(jsonPath("$.content.length()").value(2));
        mvc.perform(authed(get("/api/v1/documents/" + byPatient + "/content"), doctor)).andExpect(status().isOk());
        mvc.perform(authed(get("/api/v1/patients/me/documents"), patient))
                .andExpect(jsonPath("$.content.length()").value(0));
        assertThat(jdbc.queryForObject("select count(*) from medical_document where patient_id = ?", Long.class,
                pair.patient().getId())).as("nothing is deleted").isEqualTo(2);
    }
}
