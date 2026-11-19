package com.cabinet.medical.service;

import com.cabinet.common.crypto.FieldEncryptor;
import com.cabinet.medical.api.MedicalViews.AddendumView;
import com.cabinet.medical.api.MedicalViews.ConsultationRevisionView;
import com.cabinet.medical.api.MedicalViews.ConsultationView;
import com.cabinet.medical.api.MedicalViews.DocumentView;
import com.cabinet.medical.api.MedicalViews.HistoryEntryView;
import com.cabinet.medical.api.MedicalViews.HistoryRevisionView;
import com.cabinet.medical.api.MedicalViews.PatientAddendumView;
import com.cabinet.medical.api.MedicalViews.PatientConsultationView;
import com.cabinet.medical.api.MedicalViews.PatientDocumentView;
import com.cabinet.medical.api.MedicalViews.PatientHistoryEntryView;
import com.cabinet.medical.api.MedicalViews.PrescriptionItem;
import com.cabinet.medical.api.MedicalViews.PrescriptionView;
import com.cabinet.medical.domain.AddendumRepository;
import com.cabinet.medical.domain.Consultation;
import com.cabinet.medical.domain.ConsultationAddendum;
import com.cabinet.medical.domain.ConsultationRevision;
import com.cabinet.medical.domain.MedicalDocument;
import com.cabinet.medical.domain.MedicalHistoryEntry;
import com.cabinet.medical.domain.MedicalHistoryRevision;
import com.cabinet.medical.domain.Prescription;
import com.cabinet.scheduling.api.AppointmentViews;
import com.cabinet.scheduling.api.AppointmentViews.DoctorRef;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Decrypts medical values (v2, bound to each record's id and column) into response views. The only place where
 * medical plaintext is produced; it is never logged.
 */
@Component
public class MedicalMapper {

    private final FieldEncryptor encryptor;
    private final AddendumRepository addenda;
    private final AppointmentViews appointmentViews;
    private final ObjectMapper json;

    public MedicalMapper(FieldEncryptor encryptor, AddendumRepository addenda, AppointmentViews appointmentViews,
                         ObjectMapper json) {
        this.encryptor = encryptor;
        this.addenda = addenda;
        this.appointmentViews = appointmentViews;
        this.json = json;
    }

    // ---------------------------------------------------------------- encryption helpers

    public String seal(String plaintext, String column, UUID rowId) {
        return encryptor.encryptBound(blankToNull(plaintext), column, rowId);
    }

    public String open(String stored, String column, UUID rowId) {
        return encryptor.decryptBound(stored, column, rowId);
    }

    public String sealItems(List<PrescriptionItem> items, UUID prescriptionId) {
        return encryptor.encryptBound(json.writeValueAsString(items), Prescription.CONTENT_COLUMN, prescriptionId);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    public Map<UUID, DoctorRef> doctors(Collection<UUID> ids) {
        return appointmentViews.doctors(ids);
    }

    // ---------------------------------------------------------------- history

    public HistoryEntryView entry(MedicalHistoryEntry e) {
        return new HistoryEntryView(e.getId(), e.getCategory(), open(e.getContent(), MedicalHistoryEntry.CONTENT_COLUMN,
                e.getId()), e.getStatus(), e.getCreatedAt(), e.getCreatedBy(), e.getUpdatedAt(), e.getUpdatedBy());
    }

    public PatientHistoryEntryView patientEntry(MedicalHistoryEntry e) {
        return new PatientHistoryEntryView(e.getId(), e.getCategory(),
                open(e.getContent(), MedicalHistoryEntry.CONTENT_COLUMN, e.getId()), e.getStatus(), e.getUpdatedAt());
    }

    public HistoryRevisionView revision(MedicalHistoryRevision r) {
        return new HistoryRevisionView(r.getRevision(), r.getCategory(),
                open(r.getContent(), MedicalHistoryRevision.CONTENT_COLUMN, r.getId()), r.getStatus(),
                r.getChangedBy(), r.getChangedAt());
    }

    // ---------------------------------------------------------------- consultations

    public ConsultationView consultation(Consultation c, Map<UUID, DoctorRef> doctors) {
        UUID id = c.getId();
        List<AddendumView> addendumViews = addenda.findByConsultationIdOrderByCreatedAtAscIdAsc(id).stream()
                .map(a -> new AddendumView(a.getId(), a.getField(), addendumText(a), a.getAuthorId(),
                        a.getCreatedAt()))
                .toList();
        return new ConsultationView(id, c.getPatientId(), doctors.get(c.getDoctorId()), c.getAppointmentId(),
                c.getConsultedAt(), open(c.getReason(), Consultation.REASON, id),
                open(c.getNotes(), Consultation.NOTES, id), open(c.getDiagnosis(), Consultation.DIAGNOSIS, id),
                open(c.getPatientSummary(), Consultation.PATIENT_SUMMARY, id), c.getStatus(), c.getFinalizedAt(),
                addendumViews, c.getCreatedAt(), c.getUpdatedAt());
    }

    /** Patient view: never the notes, never the addenda on NOTES or GENERAL. Callers only pass finalized ones. */
    public PatientConsultationView patientConsultation(Consultation c, Map<UUID, DoctorRef> doctors) {
        UUID id = c.getId();
        List<PatientAddendumView> visible = addenda.findByConsultationIdOrderByCreatedAtAscIdAsc(id).stream()
                .filter(a -> a.getField().isPatientVisible())
                .map(a -> new PatientAddendumView(a.getField(), addendumText(a), a.getCreatedAt()))
                .toList();
        return new PatientConsultationView(id, c.getConsultedAt(), doctors.get(c.getDoctorId()),
                open(c.getReason(), Consultation.REASON, id), open(c.getDiagnosis(), Consultation.DIAGNOSIS, id),
                open(c.getPatientSummary(), Consultation.PATIENT_SUMMARY, id), visible);
    }

    private String addendumText(ConsultationAddendum a) {
        return open(a.getContent(), ConsultationAddendum.CONTENT_COLUMN, a.getId());
    }

    public ConsultationRevisionView consultationRevision(ConsultationRevision r) {
        UUID id = r.getId();
        return new ConsultationRevisionView(r.getRevision(), open(r.getReason(), ConsultationRevision.REASON, id),
                open(r.getNotes(), ConsultationRevision.NOTES, id),
                open(r.getDiagnosis(), ConsultationRevision.DIAGNOSIS, id),
                open(r.getPatientSummary(), ConsultationRevision.PATIENT_SUMMARY, id), r.getChangedBy(),
                r.getChangedAt());
    }

    // ---------------------------------------------------------------- prescriptions

    public PrescriptionView prescription(Prescription p, Map<UUID, DoctorRef> doctors) {
        String itemsJson = open(p.getContent(), Prescription.CONTENT_COLUMN, p.getId());
        List<PrescriptionItem> items = Arrays.asList(json.readValue(itemsJson, PrescriptionItem[].class));
        return new PrescriptionView(p.getId(), p.getConsultationId(), p.getPatientId(), doctors.get(p.getDoctorId()),
                p.getIssuedAt(), items, p.getStatus(), p.getCancelledAt());
    }

    // ---------------------------------------------------------------- documents

    public DocumentView document(MedicalDocument d) {
        return new DocumentView(d.getId(), d.getPatientId(), d.getCategory(),
                open(d.getTitle(), MedicalDocument.TITLE_COLUMN, d.getId()),
                open(d.getOriginalFilename(), MedicalDocument.FILENAME_COLUMN, d.getId()), d.getContentType(),
                d.getSizeBytes(), d.getUploadedAt(), d.getUploaderRole(), d.getUploadedBy(), d.getStatus(),
                d.getWithdrawnAt());
    }

    public PatientDocumentView patientDocument(MedicalDocument d, UUID currentUserId) {
        return new PatientDocumentView(d.getId(), d.getCategory(),
                open(d.getTitle(), MedicalDocument.TITLE_COLUMN, d.getId()),
                open(d.getOriginalFilename(), MedicalDocument.FILENAME_COLUMN, d.getId()), d.getContentType(),
                d.getSizeBytes(), d.getUploadedAt(), d.getUploaderRole(), currentUserId.equals(d.getUploadedBy()));
    }
}
