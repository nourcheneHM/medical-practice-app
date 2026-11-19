package com.cabinet.medical.api;

import com.cabinet.audit.AuditQueryService;
import com.cabinet.audit.AuditQueryService.AccessLogEntry;
import com.cabinet.audit.AuditQueryService.AuditPage;
import com.cabinet.common.security.CurrentUser;
import com.cabinet.medical.api.MedicalViews.PatientConsultationView;
import com.cabinet.medical.api.MedicalViews.PatientDocumentView;
import com.cabinet.medical.api.MedicalViews.PatientHistoryEntryView;
import com.cabinet.medical.api.MedicalViews.PatientMedicalRecordView;
import com.cabinet.medical.api.MedicalViews.PrescriptionView;
import com.cabinet.medical.domain.MedicalEnums.DocumentCategory;
import com.cabinet.medical.service.ConsultationService;
import com.cabinet.medical.service.DocumentService;
import com.cabinet.medical.service.MedicalAccessGuard;
import com.cabinet.medical.service.MedicalHistoryService;
import com.cabinet.medical.service.MedicalRecordService;
import com.cabinet.medical.service.PrescriptionService;
import com.cabinet.user.api.UserDtos.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * The patient's own medical record (approved plan §2, §5.3, §7, §8.3). Finalized consultations only, never the
 * clinical notes; available documents only; uploads to their own record. 409 PATIENT_PROFILE_PENDING while pending.
 */
@RestController
@RequestMapping("/api/v1/patients/me")
@PreAuthorize("hasRole('PATIENT')")
@Tag(name = "My medical record (patients)")
public class MedicalPatientController {

    private final MedicalRecordService records;
    private final MedicalHistoryService history;
    private final ConsultationService consultations;
    private final PrescriptionService prescriptions;
    private final DocumentService documents;
    private final MedicalAccessGuard guard;
    private final AuditQueryService auditQuery;

    public MedicalPatientController(MedicalRecordService records, MedicalHistoryService history,
                                    ConsultationService consultations, PrescriptionService prescriptions,
                                    DocumentService documents, MedicalAccessGuard guard,
                                    AuditQueryService auditQuery) {
        this.records = records;
        this.history = history;
        this.consultations = consultations;
        this.prescriptions = prescriptions;
        this.documents = documents;
        this.guard = guard;
        this.auditQuery = auditQuery;
    }

    @GetMapping("/medical-record")
    public PatientMedicalRecordView record() {
        return records.forOwnPatient();
    }

    @GetMapping("/history-entries")
    public List<PatientHistoryEntryView> historyEntries() {
        return history.listOwn();
    }

    @GetMapping("/consultations")
    @Operation(summary = "My finalized consultations (no clinical notes)")
    public PageResponse<PatientConsultationView> consultations(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return PageResponse.from(consultations.listOwn(page, size));
    }

    @GetMapping("/consultations/{id}")
    public PatientConsultationView consultation(@PathVariable UUID id) {
        return consultations.getOwn(id);
    }

    @GetMapping("/prescriptions")
    public PageResponse<PrescriptionView> prescriptions(@RequestParam(defaultValue = "0") @Min(0) int page,
                                                        @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return PageResponse.from(prescriptions.listOwn(page, size));
    }

    @GetMapping("/documents")
    public PageResponse<PatientDocumentView> documents(@RequestParam(defaultValue = "0") @Min(0) int page,
                                                       @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return PageResponse.from(documents.listOwn(page, size));
    }

    @PostMapping(value = "/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Upload a document to my record (PDF, JPEG or PNG, ≤ 10 MB)")
    public ResponseEntity<PatientDocumentView> upload(@RequestPart("file") MultipartFile file,
                                                      @RequestParam DocumentCategory category,
                                                      @RequestParam @NotBlank @Size(max = 200) String title) {
        PatientDocumentView created = documents.uploadOwn(category, title, file);
        return ResponseEntity.created(URI.create("/api/v1/patients/me/documents/" + created.id())).body(created);
    }

    @GetMapping("/documents/{id}/content")
    public ResponseEntity<byte[]> download(@PathVariable UUID id) {
        return DocumentResponses.download(documents.downloadOwn(id));
    }

    @PatchMapping("/documents/{id}/withdraw")
    @Operation(summary = "Withdraw a document I uploaded")
    public PatientDocumentView withdraw(@PathVariable UUID id) {
        return documents.withdrawOwn(id);
    }

    @GetMapping("/access-log")
    @Operation(summary = "Who accessed my medical record (no medical content)")
    public AuditPage<AccessLogEntry> accessLog(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int size) {
        UUID patientId = guard.ownPatient().getId();
        return auditQuery.accessLog(patientId, CurrentUser.require().id(), from.toInstant(), to.toInstant(), page,
                size);
    }
}
