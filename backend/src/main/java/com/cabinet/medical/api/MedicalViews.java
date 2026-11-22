package com.cabinet.medical.api;

import com.cabinet.medical.domain.MedicalEnums.AddendumField;
import com.cabinet.medical.domain.MedicalEnums.ConsultationStatus;
import com.cabinet.medical.domain.MedicalEnums.DocumentCategory;
import com.cabinet.medical.domain.MedicalEnums.DocumentStatus;
import com.cabinet.medical.domain.MedicalEnums.EntryStatus;
import com.cabinet.medical.domain.MedicalEnums.HistoryCategory;
import com.cabinet.medical.domain.MedicalEnums.PrescriptionStatus;
import com.cabinet.medical.domain.MedicalEnums.UploaderRole;
import com.cabinet.scheduling.api.AppointmentViews.DoctorRef;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Medical response types. Doctor and patient views are separate types: patient views have no field for clinical
 * notes, notes addenda, drafts or revision histories, so these can never be serialised to a patient.
 */
public final class MedicalViews {

    private MedicalViews() {
    }

    // ---------------------------------------------------------------- history entries

    public record HistoryEntryView(UUID id, HistoryCategory category, String content, EntryStatus status,
                                   Instant createdAt, UUID createdBy, Instant updatedAt, UUID updatedBy) {
    }

    @Schema(name = "PatientHistoryEntryView")
    public record PatientHistoryEntryView(UUID id, HistoryCategory category, String content, EntryStatus status,
                                          Instant updatedAt) {
    }

    public record HistoryRevisionView(int revision, HistoryCategory category, String content, EntryStatus status,
                                      UUID changedBy, Instant changedAt) {
    }

    // ---------------------------------------------------------------- consultations

    public record AddendumView(UUID id, AddendumField field, String content, UUID authorId, Instant createdAt) {
    }

    @Schema(name = "PatientAddendumView")
    public record PatientAddendumView(AddendumField field, String content, Instant createdAt) {
    }

    public record ConsultationView(UUID id, UUID patientId, DoctorRef doctor, UUID appointmentId, Instant consultedAt,
                                   String reason, String notes, String diagnosis, String patientSummary,
                                   ConsultationStatus status, Instant finalizedAt, List<AddendumView> addenda,
                                   Instant createdAt, Instant updatedAt) {
    }

    /** Finalized consultations only; never the clinical notes. */
    @Schema(name = "PatientConsultationView")
    public record PatientConsultationView(UUID id, Instant consultedAt, DoctorRef doctor, String reason,
                                          String diagnosis, String patientSummary,
                                          List<PatientAddendumView> addenda) {
    }

    public record ConsultationRevisionView(int revision, String reason, String notes, String diagnosis,
                                           String patientSummary, UUID changedBy, Instant changedAt) {
    }

    // ---------------------------------------------------------------- prescriptions

    public record PrescriptionItem(
            @NotBlank @Size(max = 200) String medication,
            @Size(max = 200) String dosage,
            @Size(max = 200) String frequency,
            @Size(max = 200) String duration,
            @Size(max = 1000) String instructions) {
    }

    public record PrescriptionView(UUID id, UUID consultationId, UUID patientId, DoctorRef doctor, Instant issuedAt,
                                   List<PrescriptionItem> items, PrescriptionStatus status, Instant cancelledAt) {
    }

    // ---------------------------------------------------------------- documents

    public record DocumentView(UUID id, UUID patientId, DocumentCategory category, String title,
                               String originalFilename, String contentType, long sizeBytes, Instant uploadedAt,
                               UploaderRole uploaderRole, UUID uploadedBy, DocumentStatus status,
                               Instant withdrawnAt) {
    }

    /** Available documents only. */
    @Schema(name = "PatientDocumentView")
    public record PatientDocumentView(UUID id, DocumentCategory category, String title, String originalFilename,
                                      String contentType, long sizeBytes, Instant uploadedAt,
                                      UploaderRole uploaderRole, boolean uploadedByMe) {
    }

    // ---------------------------------------------------------------- record summaries

    public record MedicalRecordView(UUID patientId, List<HistoryEntryView> historyEntries,
                                    List<ConsultationView> consultations, List<PrescriptionView> prescriptions,
                                    List<DocumentView> documents) {
    }

    @Schema(name = "PatientMedicalRecordView")
    public record PatientMedicalRecordView(List<PatientHistoryEntryView> historyEntries,
                                           List<PatientConsultationView> consultations,
                                           List<PrescriptionView> prescriptions,
                                           List<PatientDocumentView> documents) {
    }
}
