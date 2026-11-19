package com.cabinet.medical.service;

import com.cabinet.audit.AuditAction;
import com.cabinet.audit.AuditService;
import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import com.cabinet.common.security.CurrentUser;
import com.cabinet.medical.api.MedicalViews.ConsultationRevisionView;
import com.cabinet.medical.api.MedicalViews.ConsultationView;
import com.cabinet.medical.api.MedicalViews.PatientConsultationView;
import com.cabinet.medical.domain.Consultation;
import com.cabinet.medical.domain.ConsultationAddendum;
import com.cabinet.medical.domain.ConsultationRepository;
import com.cabinet.medical.domain.ConsultationRevision;
import com.cabinet.medical.domain.ConsultationRevisionRepository;
import com.cabinet.medical.domain.MedicalEnums.AddendumField;
import com.cabinet.medical.domain.MedicalEnums.ConsultationStatus;
import com.cabinet.patient.domain.Patient;
import com.cabinet.scheduling.domain.Appointment;
import com.cabinet.scheduling.domain.AppointmentRepository;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Duration;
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
 * Consultations (approved plan §5). Drafts are visible and editable only by their author; explicit finalization
 * locks them (also enforced by a trigger); corrections are append-only addenda. Patients see finalized consultations
 * only, without the clinical notes. Every read and modification is audited in the same transaction.
 */
@Service
public class ConsultationService {

    static final String TARGET = "CONSULTATION";
    static final String LIST_TARGET = "CONSULTATION_LIST";
    static final String ADDENDUM_TARGET = "CONSULTATION_ADDENDUM";
    private static final Duration FUTURE_TOLERANCE = Duration.ofMinutes(5);

    private final ConsultationRepository consultations;
    private final ConsultationRevisionRepository revisions;
    private final AppointmentRepository appointments;
    private final MedicalAccessGuard guard;
    private final MedicalMapper mapper;
    private final AuditService audit;
    private final EntityManager em;
    private final Clock clock;

    public ConsultationService(ConsultationRepository consultations, ConsultationRevisionRepository revisions,
                               AppointmentRepository appointments, MedicalAccessGuard guard, MedicalMapper mapper,
                               AuditService audit, EntityManager em, Clock clock) {
        this.consultations = consultations;
        this.revisions = revisions;
        this.appointments = appointments;
        this.guard = guard;
        this.mapper = mapper;
        this.audit = audit;
        this.em = em;
        this.clock = clock;
    }

    /** Texts of a consultation (plaintext, encrypted by the service). */
    public record Content(Instant consultedAt, String reason, String notes, String diagnosis, String patientSummary) {
        @Override
        public String toString() {
            return "Content[...]";   // never log medical content
        }
    }

    // ---------------------------------------------------------------- doctor: read

    @Transactional
    public Page<ConsultationView> listForDoctor(UUID patientId, int page, int size) {
        Patient patient = guard.doctorPatient(patientId);
        audit.record(AuditAction.READ, LIST_TARGET, patient.getId(), patient.getId());
        Page<Consultation> result = consultations.visibleToDoctor(patient.getId(), CurrentUser.require().id(),
                PageRequest.of(page, size));
        var doctors = mapper.doctors(doctorIds(result.getContent()));
        return result.map(c -> mapper.consultation(c, doctors));
    }

    @Transactional
    public ConsultationView getForDoctor(UUID id) {
        Consultation c = visibleToCurrentDoctor(id);
        audit.record(AuditAction.READ, TARGET, c.getId(), c.getPatientId());
        return mapper.consultation(c, mapper.doctors(Set.of(c.getDoctorId())));
    }

    @Transactional
    public List<ConsultationRevisionView> revisions(UUID id) {
        Consultation c = visibleToCurrentDoctor(id);
        audit.record(AuditAction.READ, TARGET, c.getId(), c.getPatientId());
        return revisions.findByConsultationIdOrderByRevisionAsc(c.getId()).stream()
                .map(mapper::consultationRevision).toList();
    }

    // ---------------------------------------------------------------- patient: read (finalized only)

    @Transactional
    public Page<PatientConsultationView> listOwn(int page, int size) {
        Patient patient = guard.ownPatient();
        audit.record(AuditAction.READ, LIST_TARGET, patient.getId(), patient.getId());
        Page<Consultation> result = consultations.findByPatientIdAndStatusOrderByConsultedAtDescIdAsc(
                patient.getId(), ConsultationStatus.FINALIZED, PageRequest.of(page, size));
        var doctors = mapper.doctors(doctorIds(result.getContent()));
        return result.map(c -> mapper.patientConsultation(c, doctors));
    }

    @Transactional
    public PatientConsultationView getOwn(UUID id) {
        Patient patient = guard.ownPatient();
        Consultation c = consultations.findById(id)
                .filter(x -> x.getPatientId().equals(patient.getId()) && x.isFinalized())
                .orElseThrow(() -> ApiException.notFound("Consultation"));
        audit.record(AuditAction.READ, TARGET, c.getId(), patient.getId());
        return mapper.patientConsultation(c, mapper.doctors(Set.of(c.getDoctorId())));
    }

    // ---------------------------------------------------------------- doctor: write

    @Transactional
    public ConsultationView create(UUID patientId, UUID appointmentId, Content content) {
        Patient patient = guard.doctorPatient(patientId);
        MedicalAccessGuard.requireWritable(patient);
        UUID doctorId = CurrentUser.require().id();
        if (appointmentId != null) {
            Appointment appointment = appointments.findById(appointmentId).orElse(null);
            if (appointment == null || !appointment.getDoctorId().equals(doctorId)
                    || !appointment.getPatientId().equals(patient.getId())) {
                throw ApiException.fieldError("appointmentId", "must be one of your appointments with this patient");
            }
        }
        Instant now = clock.instant();
        Instant consultedAt = validConsultedAt(content.consultedAt(), now);
        UUID id = UUID.randomUUID();
        Consultation c = new Consultation(id, patient.getId(), doctorId, appointmentId, consultedAt, now);
        applyContent(c, content, consultedAt, now);
        em.persist(c);
        appendRevision(c, content, 1, doctorId, now);
        audit.record(AuditAction.CREATE, TARGET, id, patient.getId());
        em.flush();
        return mapper.consultation(c, mapper.doctors(Set.of(doctorId)));
    }

    @Transactional
    public ConsultationView update(UUID id, Content content) {
        Consultation c = lockedOwnDraft(id);
        UUID doctorId = CurrentUser.require().id();
        Instant now = clock.instant();
        applyContent(c, content, validConsultedAt(content.consultedAt(), now), now);
        appendRevision(c, content, revisions.lastRevision(c.getId()) + 1, doctorId, now);
        audit.record(AuditAction.UPDATE, TARGET, c.getId(), c.getPatientId());
        em.flush();
        return mapper.consultation(c, mapper.doctors(Set.of(doctorId)));
    }

    @Transactional
    public ConsultationView finalizeConsultation(UUID id) {
        Consultation c = lockedOwnDraft(id);
        c.finalizeAt(clock.instant());
        audit.record(AuditAction.UPDATE, TARGET, c.getId(), c.getPatientId());
        em.flush();
        return mapper.consultation(c, mapper.doctors(Set.of(c.getDoctorId())));
    }

    /** Corrections after finalization: append-only, by the author, naming the corrected field. */
    @Transactional
    public ConsultationView addAddendum(UUID id, AddendumField field, String text) {
        Consultation c = consultations.findByIdForUpdate(id).orElseThrow(() -> ApiException.notFound("Consultation"));
        guard.doctorPatient(c.getPatientId());
        MedicalAccessGuard.requireAuthor(c.getDoctorId(), "consultation");
        if (!c.isFinalized()) {
            throw ApiException.conflict(ErrorCode.CONFLICT,
                    "This consultation is still a draft: edit it instead of adding an addendum.");
        }
        UUID addendumId = UUID.randomUUID();
        em.persist(new ConsultationAddendum(addendumId, c.getId(), c.getDoctorId(), clock.instant(), field,
                mapper.seal(text, ConsultationAddendum.CONTENT_COLUMN, addendumId)));
        audit.record(AuditAction.CREATE, ADDENDUM_TARGET, addendumId, c.getPatientId());
        em.flush();
        return mapper.consultation(c, mapper.doctors(Set.of(c.getDoctorId())));
    }

    // ---------------------------------------------------------------- helpers

    /** A consultation the current doctor may see: patient authorized, and finalized or their own draft; else 404. */
    @Transactional(readOnly = true)
    public Consultation visibleToCurrentDoctor(UUID id) {
        Consultation c = consultations.findById(id).orElseThrow(() -> ApiException.notFound("Consultation"));
        guard.doctorPatient(c.getPatientId());
        if (!c.isFinalized() && !c.getDoctorId().equals(CurrentUser.require().id())) {
            throw ApiException.notFound("Consultation");   // a colleague's draft is not visible
        }
        return c;
    }

    private Consultation lockedOwnDraft(UUID id) {
        Consultation c = consultations.findByIdForUpdate(id).orElseThrow(() -> ApiException.notFound("Consultation"));
        Patient patient = guard.doctorPatient(c.getPatientId());
        if (!c.isFinalized() && !c.getDoctorId().equals(CurrentUser.require().id())) {
            throw ApiException.notFound("Consultation");
        }
        MedicalAccessGuard.requireAuthor(c.getDoctorId(), "consultation");
        if (c.isFinalized()) {
            throw ApiException.conflict(ErrorCode.CONSULTATION_FINALIZED,
                    "This consultation is finalized; add an addendum instead.");
        }
        MedicalAccessGuard.requireWritable(patient);
        return c;
    }

    private void applyContent(Consultation c, Content content, Instant consultedAt, Instant now) {
        UUID id = c.getId();
        c.setContent(consultedAt, mapper.seal(content.reason(), Consultation.REASON, id),
                mapper.seal(content.notes(), Consultation.NOTES, id),
                mapper.seal(content.diagnosis(), Consultation.DIAGNOSIS, id),
                mapper.seal(content.patientSummary(), Consultation.PATIENT_SUMMARY, id), now);
    }

    private void appendRevision(Consultation c, Content content, int number, UUID by, Instant now) {
        UUID rid = UUID.randomUUID();
        em.persist(new ConsultationRevision(rid, c.getId(), number,
                mapper.seal(content.reason(), ConsultationRevision.REASON, rid),
                mapper.seal(content.notes(), ConsultationRevision.NOTES, rid),
                mapper.seal(content.diagnosis(), ConsultationRevision.DIAGNOSIS, rid),
                mapper.seal(content.patientSummary(), ConsultationRevision.PATIENT_SUMMARY, rid), by, now));
    }

    private static Instant validConsultedAt(Instant requested, Instant now) {
        Instant value = requested == null ? now : requested;
        if (value.isAfter(now.plus(FUTURE_TOLERANCE))) {
            throw ApiException.fieldError("consultedAt", "must not be in the future");
        }
        return value;
    }

    private static Set<UUID> doctorIds(List<Consultation> list) {
        return list.stream().map(Consultation::getDoctorId).collect(Collectors.toSet());
    }
}
