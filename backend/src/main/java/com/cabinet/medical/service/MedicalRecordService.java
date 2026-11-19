package com.cabinet.medical.service;

import com.cabinet.audit.AuditAction;
import com.cabinet.audit.AuditService;
import com.cabinet.common.security.CurrentUser;
import com.cabinet.medical.api.MedicalViews.MedicalRecordView;
import com.cabinet.medical.api.MedicalViews.PatientMedicalRecordView;
import com.cabinet.medical.domain.Consultation;
import com.cabinet.medical.domain.ConsultationRepository;
import com.cabinet.medical.domain.DocumentRepository;
import com.cabinet.medical.domain.HistoryEntryRepository;
import com.cabinet.medical.domain.MedicalEnums.ConsultationStatus;
import com.cabinet.medical.domain.MedicalEnums.DocumentStatus;
import com.cabinet.medical.domain.MedicalEnums.EntryStatus;
import com.cabinet.medical.domain.MedicalEnums.PrescriptionStatus;
import com.cabinet.medical.domain.Prescription;
import com.cabinet.medical.domain.PrescriptionRepository;
import com.cabinet.patient.domain.Patient;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Summary of a patient's record (one audit row per request): active entries, latest consultations, etc. */
@Service
public class MedicalRecordService {

    static final String TARGET = "MEDICAL_RECORD";
    private static final int LATEST = 10;
    private static final int DOCUMENTS = 20;

    private final HistoryEntryRepository entries;
    private final ConsultationRepository consultations;
    private final PrescriptionRepository prescriptions;
    private final DocumentRepository documents;
    private final MedicalAccessGuard guard;
    private final MedicalMapper mapper;
    private final AuditService audit;

    public MedicalRecordService(HistoryEntryRepository entries, ConsultationRepository consultations,
                                PrescriptionRepository prescriptions, DocumentRepository documents,
                                MedicalAccessGuard guard, MedicalMapper mapper, AuditService audit) {
        this.entries = entries;
        this.consultations = consultations;
        this.prescriptions = prescriptions;
        this.documents = documents;
        this.guard = guard;
        this.mapper = mapper;
        this.audit = audit;
    }

    @Transactional
    public MedicalRecordView forDoctor(UUID patientId) {
        Patient patient = guard.doctorPatient(patientId);
        UUID doctorId = CurrentUser.require().id();
        audit.record(AuditAction.READ, TARGET, patient.getId(), patient.getId());
        List<Consultation> latest = consultations.visibleToDoctor(patient.getId(), doctorId, PageRequest.of(0, LATEST))
                .getContent();
        List<Prescription> active = prescriptions.visibleToDoctor(patient.getId(), doctorId, PageRequest.of(0, 100))
                .getContent().stream().filter(p -> p.getStatus() == PrescriptionStatus.ACTIVE).toList();
        var doctors = mapper.doctors(doctorIds(latest, active));
        return new MedicalRecordView(patient.getId(),
                entries.findByPatientIdOrderByCategoryAscCreatedAtAsc(patient.getId()).stream()
                        .filter(e -> e.getStatus() == EntryStatus.ACTIVE).map(mapper::entry).toList(),
                latest.stream().map(c -> mapper.consultation(c, doctors)).toList(),
                active.stream().map(p -> mapper.prescription(p, doctors)).toList(),
                documents.findByPatientIdOrderByUploadedAtDescIdAsc(patient.getId(), PageRequest.of(0, DOCUMENTS))
                        .map(mapper::document).getContent());
    }

    @Transactional
    public PatientMedicalRecordView forOwnPatient() {
        Patient patient = guard.ownPatient();
        UUID me = CurrentUser.require().id();
        audit.record(AuditAction.READ, TARGET, patient.getId(), patient.getId());
        List<Consultation> latest = consultations.findByPatientIdAndStatusOrderByConsultedAtDescIdAsc(patient.getId(),
                ConsultationStatus.FINALIZED, PageRequest.of(0, LATEST)).getContent();
        List<Prescription> active = prescriptions.visibleToPatient(patient.getId(), PageRequest.of(0, 100))
                .getContent().stream().filter(p -> p.getStatus() == PrescriptionStatus.ACTIVE).toList();
        var doctors = mapper.doctors(doctorIds(latest, active));
        return new PatientMedicalRecordView(
                entries.findByPatientIdOrderByCategoryAscCreatedAtAsc(patient.getId()).stream()
                        .filter(e -> e.getStatus() == EntryStatus.ACTIVE).map(mapper::patientEntry).toList(),
                latest.stream().map(c -> mapper.patientConsultation(c, doctors)).toList(),
                active.stream().map(p -> mapper.prescription(p, doctors)).toList(),
                documents.findByPatientIdAndStatusOrderByUploadedAtDescIdAsc(patient.getId(), DocumentStatus.AVAILABLE,
                        PageRequest.of(0, DOCUMENTS)).map(d -> mapper.patientDocument(d, me)).getContent());
    }

    private static Set<UUID> doctorIds(List<Consultation> consultations, List<Prescription> prescriptions) {
        Set<UUID> ids = new HashSet<>();
        consultations.forEach(c -> ids.add(c.getDoctorId()));
        prescriptions.forEach(p -> ids.add(p.getDoctorId()));
        return ids;
    }
}
