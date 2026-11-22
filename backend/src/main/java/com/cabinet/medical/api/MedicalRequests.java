package com.cabinet.medical.api;

import com.cabinet.medical.api.MedicalViews.PrescriptionItem;
import com.cabinet.medical.domain.MedicalEnums.AddendumField;
import com.cabinet.medical.domain.MedicalEnums.EntryStatus;
import com.cabinet.medical.domain.MedicalEnums.HistoryCategory;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** Request bodies of the medical endpoints (texts are encrypted by the services; never logged). */
public final class MedicalRequests {

    private MedicalRequests() {
    }

    public record CreateHistoryEntryRequest(
            @NotNull HistoryCategory category,
            @NotBlank @Size(max = 2000) String content) {
        @Override
        public String toString() {
            return "CreateHistoryEntryRequest[" + category + "]";
        }
    }

    public record UpdateHistoryEntryRequest(
            @NotNull HistoryCategory category,
            @NotBlank @Size(max = 2000) String content,
            @NotNull EntryStatus status) {
        @Override
        public String toString() {
            return "UpdateHistoryEntryRequest[" + category + ", " + status + "]";
        }
    }

    public record ConsultationRequest(
            @Schema(description = "Creation only: one of your appointments with this patient (optional)")
            UUID appointmentId,
            @Schema(description = "Defaults to now; not in the future") OffsetDateTime consultedAt,
            @Size(max = 10000) String reason,
            @Size(max = 10000) @Schema(description = "Clinical notes: never shown to the patient") String notes,
            @Size(max = 10000) String diagnosis,
            @Size(max = 10000) @Schema(description = "Written for the patient") String patientSummary) {
        @Override
        public String toString() {
            return "ConsultationRequest[...]";
        }
    }

    public record AddendumRequest(
            @NotNull @Schema(description = "Field corrected; patients only see REASON, DIAGNOSIS and PATIENT_SUMMARY")
            AddendumField field,
            @NotBlank @Size(max = 10000) String content) {
        @Override
        public String toString() {
            return "AddendumRequest[" + field + "]";
        }
    }

    public record PrescriptionRequest(@NotEmpty @Size(max = 30) List<@Valid PrescriptionItem> items) {
        @Override
        public String toString() {
            return "PrescriptionRequest[" + items.size() + " items]";
        }
    }
}
