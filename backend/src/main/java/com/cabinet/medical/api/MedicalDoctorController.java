package com.cabinet.medical.api;

import com.cabinet.medical.api.MedicalRequests.AddendumRequest;
import com.cabinet.medical.api.MedicalRequests.ConsultationRequest;
import com.cabinet.medical.api.MedicalRequests.CreateHistoryEntryRequest;
import com.cabinet.medical.api.MedicalRequests.PrescriptionRequest;
import com.cabinet.medical.api.MedicalRequests.UpdateHistoryEntryRequest;
import com.cabinet.medical.api.MedicalViews.ConsultationRevisionView;
import com.cabinet.medical.api.MedicalViews.ConsultationView;
import com.cabinet.medical.api.MedicalViews.DocumentView;
import com.cabinet.medical.api.MedicalViews.HistoryEntryView;
import com.cabinet.medical.api.MedicalViews.HistoryRevisionView;
import com.cabinet.medical.api.MedicalViews.MedicalRecordView;
import com.cabinet.medical.api.MedicalViews.PrescriptionView;
import com.cabinet.medical.domain.MedicalEnums.DocumentCategory;
import com.cabinet.medical.service.ConsultationService;
import com.cabinet.medical.service.ConsultationService.Content;
import com.cabinet.medical.service.DocumentService;
import com.cabinet.medical.service.MedicalHistoryService;
import com.cabinet.medical.service.MedicalRecordService;
import com.cabinet.medical.service.PrescriptionService;
import com.cabinet.user.api.UserDtos.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Medical endpoints for doctors (approved plan §10). DOCTOR role only: secretaries and admins get 403 (AC-04);
 * doctors get 404 for patients they are not authorized to access. Every call is audited.
 */
@RestController
@RequestMapping("/api/v1")
@PreAuthorize("hasRole('DOCTOR')")
@Tag(name = "Medical record (doctors)")
public class MedicalDoctorController {

    @Autowired
    private MedicalRecordService records;
    @Autowired
    private MedicalHistoryService history;
    @Autowired
    private ConsultationService consultations;
    @Autowired
    private PrescriptionService prescriptions;
    @Autowired
    private DocumentService documents;

    private static Content content(ConsultationRequest r) {
        Instant at = r.consultedAt() == null ? null : r.consultedAt().toInstant();
        return new Content(at, r.reason(), r.notes(), r.diagnosis(), r.patientSummary());
    }

    // ---------------------------------------------------------------- record and history

    @GetMapping("/patients/{patientId}/medical-record")
    @Operation(summary = "Summary of the patient's record")
    public MedicalRecordView record(@PathVariable UUID patientId) {
        return records.forDoctor(patientId);
    }

    @GetMapping("/patients/{patientId}/history-entries")
    public List<HistoryEntryView> historyEntries(@PathVariable UUID patientId) {
        return history.listForDoctor(patientId);
    }

    @PostMapping("/patients/{patientId}/history-entries")
    @Operation(summary = "Add an antecedent or allergy")
    public ResponseEntity<HistoryEntryView> createEntry(@PathVariable UUID patientId,
                                                        @Valid @RequestBody CreateHistoryEntryRequest request) {
        HistoryEntryView created = history.create(patientId, request.category(), request.content());
        return ResponseEntity.created(URI.create("/api/v1/history-entries/" + created.id())).body(created);
    }

    @PutMapping("/history-entries/{id}")
    @Operation(summary = "Update an entry (set INACTIVE instead of deleting); every version is kept")
    public HistoryEntryView updateEntry(@PathVariable UUID id, @Valid @RequestBody UpdateHistoryEntryRequest request) {
        return history.update(id, request.category(), request.content(), request.status());
    }

    @GetMapping("/history-entries/{id}/revisions")
    public List<HistoryRevisionView> entryRevisions(@PathVariable UUID id) {
        return history.revisions(id);
    }

    // ---------------------------------------------------------------- consultations

    @GetMapping("/patients/{patientId}/consultations")
    @Operation(summary = "Finalized consultations of the patient, plus your own drafts")
    public PageResponse<ConsultationView> consultations(@PathVariable UUID patientId,
                                                        @RequestParam(defaultValue = "0") @Min(0) int page,
                                                        @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return PageResponse.from(consultations.listForDoctor(patientId, page, size));
    }

    @PostMapping("/patients/{patientId}/consultations")
    @Operation(summary = "Create a draft consultation (does not change the appointment status)")
    public ResponseEntity<ConsultationView> createConsultation(@PathVariable UUID patientId,
                                                               @Valid @RequestBody ConsultationRequest request) {
        ConsultationView created = consultations.create(patientId, request.appointmentId(), content(request));
        return ResponseEntity.created(URI.create("/api/v1/consultations/" + created.id())).body(created);
    }

    @GetMapping("/consultations/{id}")
    public ConsultationView consultation(@PathVariable UUID id) {
        return consultations.getForDoctor(id);
    }

    @PutMapping("/consultations/{id}")
    @Operation(summary = "Edit your draft (409 CONSULTATION_FINALIZED once finalized)")
    public ConsultationView updateConsultation(@PathVariable UUID id, @Valid @RequestBody ConsultationRequest request) {
        return consultations.update(id, content(request));
    }

    @PostMapping("/consultations/{id}/finalize")
    @Operation(summary = "Finalize your draft: it becomes visible to colleagues and to the patient, and is locked")
    public ConsultationView finalizeConsultation(@PathVariable UUID id) {
        return consultations.finalizeConsultation(id);
    }

    @PostMapping("/consultations/{id}/addenda")
    @Operation(summary = "Add a correction to your finalized consultation")
    public ConsultationView addAddendum(@PathVariable UUID id, @Valid @RequestBody AddendumRequest request) {
        return consultations.addAddendum(id, request.field(), request.content());
    }

    @GetMapping("/consultations/{id}/revisions")
    public List<ConsultationRevisionView> consultationRevisions(@PathVariable UUID id) {
        return consultations.revisions(id);
    }

    // ---------------------------------------------------------------- prescriptions

    @PostMapping("/consultations/{id}/prescriptions")
    @Operation(summary = "Issue a prescription in your consultation")
    public ResponseEntity<PrescriptionView> createPrescription(@PathVariable UUID id,
                                                               @Valid @RequestBody PrescriptionRequest request) {
        PrescriptionView created = prescriptions.create(id, request.items());
        return ResponseEntity.created(URI.create("/api/v1/prescriptions/" + created.id())).body(created);
    }

    @GetMapping("/patients/{patientId}/prescriptions")
    public PageResponse<PrescriptionView> prescriptions(@PathVariable UUID patientId,
                                                        @RequestParam(defaultValue = "0") @Min(0) int page,
                                                        @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return PageResponse.from(prescriptions.listForDoctor(patientId, page, size));
    }

    @GetMapping("/prescriptions/{id}")
    public PrescriptionView prescription(@PathVariable UUID id) {
        return prescriptions.getForDoctor(id);
    }

    @GetMapping(value = "/prescriptions/{id}/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    @Operation(summary = "Printable prescription (PDF)",
            description = "Any prescription the doctor can see; a cancelled one is watermarked « ANNULÉE ». "
                    + "Audited as an EXPORT.")
    public ResponseEntity<byte[]> prescriptionPdf(@PathVariable UUID id) {
        return MedicalFiles.pdf(prescriptions.pdfForDoctor(id));
    }

    @PatchMapping("/prescriptions/{id}/cancel")
    @Operation(summary = "Cancel your prescription (kept, marked cancelled)")
    public PrescriptionView cancelPrescription(@PathVariable UUID id) {
        return prescriptions.cancel(id);
    }

    // ---------------------------------------------------------------- documents

    @PostMapping(value = "/patients/{patientId}/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Upload a document (PDF, JPEG or PNG, ≤ 10 MB; type checked from the content)")
    public ResponseEntity<DocumentView> upload(@PathVariable UUID patientId,
                                               @RequestPart("file") MultipartFile file,
                                               @RequestParam DocumentCategory category,
                                               @RequestParam @NotBlank @Size(max = 200) String title) {
        DocumentView created = documents.uploadAsDoctor(patientId, category, title, file);
        return ResponseEntity.created(URI.create("/api/v1/documents/" + created.id())).body(created);
    }

    @GetMapping("/patients/{patientId}/documents")
    public PageResponse<DocumentView> documents(@PathVariable UUID patientId,
                                                @RequestParam(defaultValue = "0") @Min(0) int page,
                                                @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return PageResponse.from(documents.listForDoctor(patientId, page, size));
    }

    @GetMapping("/documents/{id}")
    public DocumentView document(@PathVariable UUID id) {
        return documents.getForDoctor(id);
    }

    @GetMapping("/documents/{id}/content")
    @Operation(summary = "Download (decrypted and integrity-checked)")
    public ResponseEntity<byte[]> download(@PathVariable UUID id) {
        return DocumentResponses.download(documents.downloadForDoctor(id));
    }

    @PatchMapping("/documents/{id}/withdraw")
    @Operation(summary = "Withdraw a document you uploaded (kept, hidden from the patient)")
    public DocumentView withdraw(@PathVariable UUID id) {
        return documents.withdrawAsDoctor(id);
    }
}
