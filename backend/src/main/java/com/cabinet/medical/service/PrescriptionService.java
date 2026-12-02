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
import com.cabinet.settings.service.SettingsService;
import com.cabinet.settings.stamp.PracticeStampService;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Prescriptions (approved plan §6): issued by the consultation's author, never edited, cancelled (kept) when wrong.
 * Doctors see those of consultations visible to them; patients those of finalized consultations. All audited.
 * Printable PDF (approved 2 Dec. 2026): doctors, any prescription they can see (a cancelled one watermarked); patients,
 * their own active prescriptions of finalized consultations. Each download is audited as an EXPORT.
 */
@Service
public class PrescriptionService {

    static final String TARGET = "PRESCRIPTION";
    static final String LIST_TARGET = "PRESCRIPTION_LIST";

    @Autowired
    private PrescriptionRepository prescriptions;
    @Autowired
    private ConsultationRepository consultations;
    @Autowired
    private ConsultationService consultationService;
    @Autowired
    private MedicalAccessGuard guard;
    @Autowired
    private MedicalMapper mapper;
    @Autowired
    private AuditService audit;
    @Autowired
    private EntityManager em;
    @Autowired
    private Clock clock;
    @Autowired
    private PracticeStampService stamps;
    @Autowired
    private PrescriptionPdfService pdf;
    @Autowired
    private SettingsService settings;

    /** A generated prescription PDF and its download name. */
    public record PdfFile(String filename, byte[] content) {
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
        // V28: the stamp active now is the one this prescription prints, for good (NULL without an active stamp)
        Prescription p = new Prescription(id, c.getId(), c.getPatientId(), c.getDoctorId(), clock.instant(),
                mapper.sealItems(items, id), stamps.activeId().orElse(null));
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

    /** Doctor: the PDF of a prescription they can see (same rule as reading it); a cancelled one is watermarked. */
    @Transactional
    public PdfFile pdfForDoctor(UUID id) {
        Prescription p = prescriptions.findById(id).orElseThrow(() -> ApiException.notFound("Prescription"));
        consultationService.visibleToCurrentDoctor(p.getConsultationId());
        Patient patient = guard.doctorPatient(p.getPatientId());
        return render(p, patient);
    }

    /**
     * Patient: the PDF of their own active prescription of a finalized consultation. Another patient's, one of a draft
     * consultation and a cancelled one are all 404 (a cancelled prescription must not reach a pharmacy).
     */
    @Transactional
    public PdfFile pdfOwn(UUID id) {
        Patient patient = guard.ownPatient();
        Prescription p = prescriptions.findById(id)
                .filter(x -> x.getPatientId().equals(patient.getId()))
                .filter(x -> x.getStatus() == PrescriptionStatus.ACTIVE)
                .filter(x -> consultations.findById(x.getConsultationId()).map(Consultation::isFinalized).orElse(false))
                .orElseThrow(() -> ApiException.notFound("Prescription"));
        return render(p, patient);
    }

    private PdfFile render(Prescription p, Patient patient) {
        PrescriptionView view = mapper.prescription(p, mapper.doctors(Set.of(p.getDoctorId())));
        byte[] content = pdf.render(new PrescriptionPdfService.Content(p.getId(), p.getIssuedAt(), p.getStatus(),
                p.getCancelledAt(), p.getStampId(), view.items(), view.doctor(), patient.getFirstName(),
                patient.getLastName(), patient.getBirthDate(), settings.get()));
        audit.record(AuditAction.EXPORT, TARGET, p.getId(), p.getPatientId());
        return new PdfFile(pdf.filename(p.getIssuedAt()), content);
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
