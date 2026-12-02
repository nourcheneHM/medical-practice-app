package com.cabinet.medical;

import static com.cabinet.support.StampImages.png;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.support.MedicalTestSupport;
import com.cabinet.support.PdfInspector;
import com.cabinet.common.security.Role;
import com.cabinet.user.domain.UserAccount;
import java.io.IOException;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneId;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Printable prescriptions (approved 2 Dec. 2026): who may download which PDF, what it prints (and never prints), the
 * EXPORT audit, the stamp frozen at issue (V28) and its database lock.
 */
class PrescriptionPdfIT extends MedicalTestSupport {

    @AfterEach
    void noActiveStampLeft() {
        jdbc.update("UPDATE practice_stamp SET retired_at = greatest(now(), uploaded_at), retired_by = uploaded_by "
                + "WHERE retired_at IS NULL");
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private record Issued(Pair pair, String consultationId, String prescriptionId) {
    }

    /** A finalized consultation with one prescription. */
    private Issued issued() throws Exception {
        Pair p = pair();
        String consultation = finalized(p.doctor(), p.patient().getId());
        return new Issued(p, consultation, id(prescribe(bearer(p.doctor()), consultation).andReturn()));
    }

    private MvcResult doctorPdf(UserAccount doctor, String prescriptionId) throws Exception {
        return mvc.perform(authed(get("/api/v1/prescriptions/" + prescriptionId + "/pdf"), bearer(doctor))).andReturn();
    }

    private MvcResult patientPdf(UserAccount patient, String prescriptionId) throws Exception {
        return mvc.perform(authed(get("/api/v1/patients/me/prescriptions/" + prescriptionId + "/pdf"), bearer(patient)))
                .andReturn();
    }

    private static String text(MvcResult result) throws IOException {
        try (PDDocument doc = Loader.loadPDF(result.getResponse().getContentAsByteArray())) {
            return new PDFTextStripper().getText(doc);
        }
    }

    private UUID uploadStamp(int width, int height) throws Exception {
        MvcResult r = mvc.perform(multipart(HttpMethod.PUT, "/api/v1/settings/stamp")
                        .file(new MockMultipartFile("file", "cachet.png", "image/png", png(width, height, false)))
                        .header(HttpHeaders.AUTHORIZATION, bearer(activeUser(Role.ADMIN))))
                .andExpect(status().isCreated()).andReturn();
        return UUID.fromString(MedicalTestSupport.<String>read(r, "$.id"));
    }

    private void cancel(UserAccount doctor, String prescriptionId) throws Exception {
        mvc.perform(authed(patch("/api/v1/prescriptions/" + prescriptionId + "/cancel"), bearer(doctor)))
                .andExpect(status().isOk());
    }

    @Test
    void doctorDownloadsAPrintablePrescriptionWithOnlyWhatItNeeds() throws Exception {
        Issued i = issued();
        MvcResult r = mvc.perform(authed(get("/api/v1/prescriptions/" + i.prescriptionId() + "/pdf"),
                        bearer(i.pair().doctor())))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/pdf"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Cache-Control", Matchers.containsString("no-store")))
                .andExpect(header().string("Content-Disposition",
                        Matchers.allOf(Matchers.startsWith("attachment"), Matchers.containsString("ordonnance-"))))
                .andReturn();
        String text = text(r);
        var patient = i.pair().patient();
        int age = Period.between(patient.getBirthDate(), LocalDate.now(ZoneId.of("Africa/Tunis"))).getYears();
        assertThat(text).contains("ORDONNANCE", "Amoxicilline 1 g", "1 comprimé · 2 fois par jour · 7 jours",
                "Patient : " + patient.getFirstName() + " " + patient.getLastName(), age + " ans",
                "Dr " + i.pair().doctor().getFirstName(), "Signature et cachet du médecin");
        // nothing else about the patient, and nothing of the consultation itself
        assertThat(text).doesNotContain(patient.getFileNumber(), "NOTE-CLINIQUE-SECRETE", "Bronchite", "Toux",
                "ANNULÉE");
        assertThat(count("SELECT count(*) FROM audit_log WHERE actor_id = ? AND action = 'EXPORT' "
                        + "AND target_type = 'PRESCRIPTION' AND target_id = ? AND patient_id = ?",
                i.pair().doctor().getId(), UUID.fromString(i.prescriptionId()), patient.getId())).isEqualTo(1);
        // same prescription, same bytes
        assertThat(doctorPdf(i.pair().doctor(), i.prescriptionId()).getResponse().getContentAsByteArray())
                .isEqualTo(r.getResponse().getContentAsByteArray());
    }

    @Test
    void patientDownloadsTheirOwnActivePrescription() throws Exception {
        Issued i = issued();
        MvcResult r = patientPdf(i.pair().patientAccount(), i.prescriptionId());
        expectStatus(r, 200);
        assertThat(text(r)).contains("ORDONNANCE", "Amoxicilline 1 g");
        assertThat(count("SELECT count(*) FROM audit_log WHERE actor_id = ? AND action = 'EXPORT' "
                        + "AND target_type = 'PRESCRIPTION' AND target_id = ?",
                i.pair().patientAccount().getId(), UUID.fromString(i.prescriptionId()))).isEqualTo(1);
    }

    @Test
    void aCancelledPrescriptionIsWatermarkedForTheDoctorAndUnavailableToThePatient() throws Exception {
        Issued i = issued();
        cancel(i.pair().doctor(), i.prescriptionId());
        MvcResult r = doctorPdf(i.pair().doctor(), i.prescriptionId());
        expectStatus(r, 200);
        assertThat(text(r)).contains("ANNULÉE", "Ordonnance annulée le");
        expectStatus(patientPdf(i.pair().patientAccount(), i.prescriptionId()), 404);
    }

    @Test
    void patientsCannotDownloadADraftsPrescriptionOrSomeoneElses() throws Exception {
        Pair p = pair();
        String draft = draft(p.doctor(), p.patient().getId());
        String hidden = id(prescribe(bearer(p.doctor()), draft).andReturn());
        expectStatus(patientPdf(p.patientAccount(), hidden), 404);

        Issued other = issued();
        expectStatus(patientPdf(p.patientAccount(), other.prescriptionId()), 404);
        expectStatus(patientPdf(p.patientAccount(), UUID.randomUUID().toString()), 404);
        assertThat(count("SELECT count(*) FROM audit_log WHERE actor_id = ? AND action = 'EXPORT'",
                p.patientAccount().getId())).isZero();
    }

    @Test
    void onlyAnAuthorizedDoctorCanDownload() throws Exception {
        Issued i = issued();
        expectStatus(doctorPdf(doctor(), i.prescriptionId()), 404);   // a doctor without access to the patient
        for (Role role : new Role[] {Role.SECRETARY, Role.ADMIN}) {
            expectStatus(mvc.perform(authed(get("/api/v1/prescriptions/" + i.prescriptionId() + "/pdf"),
                    bearer(activeUser(role)))).andReturn(), 403);
            expectStatus(mvc.perform(authed(get("/api/v1/patients/me/prescriptions/" + i.prescriptionId() + "/pdf"),
                    bearer(activeUser(role)))).andReturn(), 403);
        }
        mvc.perform(get("/api/v1/prescriptions/" + i.prescriptionId() + "/pdf")).andExpect(status().isUnauthorized());
        // the patient cannot use the doctor's endpoint
        expectStatus(doctorPdf(i.pair().patientAccount(), i.prescriptionId()), 403);
    }

    @Test
    void theStampActiveAtIssueIsPrintedForGood() throws Exception {
        Issued before = issued();   // no active stamp yet
        assertThat(jdbc.queryForObject("SELECT stamp_id FROM prescription WHERE id = ?", UUID.class,
                UUID.fromString(before.prescriptionId()))).isNull();
        assertThat(PdfInspector.inspect(doctorPdf(before.pair().doctor(), before.prescriptionId()).getResponse()
                .getContentAsByteArray()).images()).isEmpty();

        UUID first = uploadStamp(200, 100);
        Issued stamped = issued();
        assertThat(jdbc.queryForObject("SELECT stamp_id FROM prescription WHERE id = ?", UUID.class,
                UUID.fromString(stamped.prescriptionId()))).isEqualTo(first);

        uploadStamp(260, 120);   // replaces the active stamp
        var images = PdfInspector.inspect(patientPdf(stamped.pair().patientAccount(), stamped.prescriptionId())
                .getResponse().getContentAsByteArray()).images();
        assertThat(images).hasSize(1);
        assertThat(images.getFirst().pw()).isEqualTo(200);   // still the stamp of the issue day
        assertThat(images.getFirst().ph()).isEqualTo(100);
        // a prescription issued before any stamp stays without one
        assertThat(PdfInspector.inspect(doctorPdf(before.pair().doctor(), before.prescriptionId()).getResponse()
                .getContentAsByteArray()).images()).isEmpty();
    }

    @Test
    void theDatabaseRefusesToChangeAPrescriptionsStamp() throws Exception {
        UUID stamp = uploadStamp(200, 100);
        Issued i = issued();
        UUID id = UUID.fromString(i.prescriptionId());
        assertThatThrownBy(() -> jdbc.update("UPDATE prescription SET stamp_id = NULL WHERE id = ?", id))
                .hasMessageContaining("the stamp of a prescription cannot be changed");
        assertThat(jdbc.queryForObject("SELECT stamp_id FROM prescription WHERE id = ?", UUID.class, id))
                .isEqualTo(stamp);
        // cancelling (the one allowed change) still works
        cancel(i.pair().doctor(), i.prescriptionId());
    }
}
