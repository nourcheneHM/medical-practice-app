package com.cabinet.medical.service;

import com.cabinet.audit.AuditAction;
import com.cabinet.audit.AuditService;
import com.cabinet.common.exception.ApiException;
import com.cabinet.common.security.CurrentUser;
import com.cabinet.medical.api.MedicalViews.PrescriptionItem;
import com.cabinet.medical.api.MedicalViews.PrescriptionView;
import com.cabinet.medical.domain.Consultation;
import com.cabinet.medical.domain.ConsultationRepository;
import com.cabinet.medical.domain.MedicalEnums.PrescriptionStatus;
import com.cabinet.medical.domain.Prescription;
import com.cabinet.medical.domain.PrescriptionRepository;
import com.cabinet.patient.domain.Patient;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Prescriptions (approved plan §6): issued by the consultation's author, never edited, cancelled (kept) when wrong.
 * Doctors see those of consultations visible to them; patients those of finalized consultations. All audited.
 */
@Service
public class PrescriptionService {

    static final String TARGET = "PRESCRIPTION";
    static final String LIST_TARGET = "PRESCRIPTION_LIST";

    private final PrescriptionRepository prescriptions;
    private final ConsultationRepository consultations;
    private final ConsultationService consultationService;
    private final MedicalAccessGuard guard;
    private final MedicalMapper mapper;
    private final AuditService audit;
    private final EntityManager em;
    private final Clock clock;

    public PrescriptionService(PrescriptionRepository prescriptions, ConsultationRepository consultations,
                               ConsultationService consultationService, MedicalAccessGuard guard,
                               MedicalMapper mapper, AuditService audit, EntityManager em, Clock clock) {
        this.prescriptions = prescriptions;
        this.consultations = consultations;
        this.consultationService = consultationService;
        this.guard = guard;
        this.mapper = mapper;
        this.audit = audit;
        this.em = em;
        this.clock = clock;
    }

    @Transactional
    public PrescriptionView create(UUID consultationId, List<PrescriptionItem> items) {
        Consultation c = consultations.findByIdForUpdate(consultationId)
                .orElseThrow(() -> ApiException.notFound("Consultation"));
        Patient patient = guard.doctorPatient(c.getPatientId());
        if (!c.isFinalized() && !c.getDoctorId().equals(CurrentUser.require().id())) {
            throw ApiException.notFound("Consultation");
        }
        MedicalAccessGuard.requireAuthor(c.getDoctorId(), "consultation");
        MedicalAccessGuard.requireWritable(patient);
        UUID id = UUID.randomUUID();
        Prescription p = new Prescription(id, c.getId(), c.getPatientId(), c.getDoctorId(), clock.instant(),
                mapper.sealItems(items, id));
        em.persist(p);
        audit.record(AuditAction.CREATE, TARGET, id, c.getPatientId());
        em.flush();
        return mapper.prescription(p, mapper.doctors(Set.of(p.getDoctorId())));
    }

    @Transactional
    public Page<PrescriptionView> listForDoctor(UUID patientId, int page, int size) {
        Patient patient = guard.doctorPatient(patientId);
        audit.record(AuditAction.READ, LIST_TARGET, patient.getId(), patient.getId());
        Page<Prescription> result = prescriptions.visibleToDoctor(patient.getId(), CurrentUser.require().id(),
                PageRequest.of(page, size));
        var doctors = mapper.doctors(doctorIds(result.getContent()));
        return result.map(p -> mapper.prescription(p, doctors));
    }

    @Transactional
    public Page<PrescriptionView> listOwn(int page, int size) {
        Patient patient = guard.ownPatient();
        audit.record(AuditAction.READ, LIST_TARGET, patient.getId(), patient.getId());
        Page<Prescription> result = prescriptions.visibleToPatient(patient.getId(), PageRequest.of(page, size));
        var doctors = mapper.doctors(doctorIds(result.getContent()));
        return result.map(p -> mapper.prescription(p, doctors));
    }

    @Transactional
    public PrescriptionView getForDoctor(UUID id) {
        Prescription p = prescriptions.findById(id).orElseThrow(() -> ApiException.notFound("Prescription"));
        consultationService.visibleToCurrentDoctor(p.getConsultationId());
        audit.record(AuditAction.READ, TARGET, p.getId(), p.getPatientId());
        return mapper.prescription(p, mapper.doctors(Set.of(p.getDoctorId())));
    }

    /** Idempotent: cancelling a cancelled prescription changes nothing. */
    @Transactional
    public PrescriptionView cancel(UUID id) {
        Prescription p = prescriptions.findByIdForUpdate(id).orElseThrow(() -> ApiException.notFound("Prescription"));
        consultationService.visibleToCurrentDoctor(p.getConsultationId());
        MedicalAccessGuard.requireAuthor(p.getDoctorId(), "prescription");
        if (p.getStatus() == PrescriptionStatus.ACTIVE) {
            Instant now = clock.instant();
            p.cancel(CurrentUser.require().id(), now);
            audit.record(AuditAction.UPDATE, TARGET, p.getId(), p.getPatientId());
            em.flush();
        }
        return mapper.prescription(p, mapper.doctors(Set.of(p.getDoctorId())));
    }

    private static Set<UUID> doctorIds(List<Prescription> list) {
        return list.stream().map(Prescription::getDoctorId).collect(Collectors.toSet());
    }
}
