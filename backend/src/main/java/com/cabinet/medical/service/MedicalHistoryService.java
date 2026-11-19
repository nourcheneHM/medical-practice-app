package com.cabinet.medical.service;

import com.cabinet.audit.AuditAction;
import com.cabinet.audit.AuditService;
import com.cabinet.common.exception.ApiException;
import com.cabinet.common.security.CurrentUser;
import com.cabinet.medical.api.MedicalViews.HistoryEntryView;
import com.cabinet.medical.api.MedicalViews.HistoryRevisionView;
import com.cabinet.medical.api.MedicalViews.PatientHistoryEntryView;
import com.cabinet.medical.domain.HistoryEntryRepository;
import com.cabinet.medical.domain.HistoryRevisionRepository;
import com.cabinet.medical.domain.MedicalEnums.EntryStatus;
import com.cabinet.medical.domain.MedicalEnums.HistoryCategory;
import com.cabinet.medical.domain.MedicalHistoryEntry;
import com.cabinet.medical.domain.MedicalHistoryRevision;
import com.cabinet.patient.domain.Patient;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Antecedents and allergies (approved plan §4). Never deleted; every create/update appends a revision; all audited. */
@Service
public class MedicalHistoryService {

    static final String LIST_TARGET = "MEDICAL_HISTORY_LIST";
    static final String TARGET = "MEDICAL_HISTORY_ENTRY";

    private final HistoryEntryRepository entries;
    private final HistoryRevisionRepository revisions;
    private final MedicalAccessGuard guard;
    private final MedicalMapper mapper;
    private final AuditService audit;
    private final EntityManager em;
    private final Clock clock;

    public MedicalHistoryService(HistoryEntryRepository entries, HistoryRevisionRepository revisions,
                                 MedicalAccessGuard guard, MedicalMapper mapper, AuditService audit, EntityManager em,
                                 Clock clock) {
        this.entries = entries;
        this.revisions = revisions;
        this.guard = guard;
        this.mapper = mapper;
        this.audit = audit;
        this.em = em;
        this.clock = clock;
    }

    @Transactional
    public List<HistoryEntryView> listForDoctor(UUID patientId) {
        Patient patient = guard.doctorPatient(patientId);
        audit.record(AuditAction.READ, LIST_TARGET, patient.getId(), patient.getId());
        return entries.findByPatientIdOrderByCategoryAscCreatedAtAsc(patient.getId()).stream()
                .map(mapper::entry).toList();
    }

    @Transactional
    public List<PatientHistoryEntryView> listOwn() {
        Patient patient = guard.ownPatient();
        audit.record(AuditAction.READ, LIST_TARGET, patient.getId(), patient.getId());
        return entries.findByPatientIdOrderByCategoryAscCreatedAtAsc(patient.getId()).stream()
                .map(mapper::patientEntry).toList();
    }

    @Transactional
    public HistoryEntryView create(UUID patientId, HistoryCategory category, String content) {
        Patient patient = guard.doctorPatient(patientId);
        MedicalAccessGuard.requireWritable(patient);
        UUID by = CurrentUser.require().id();
        Instant now = clock.instant();
        UUID id = UUID.randomUUID();
        MedicalHistoryEntry entry = new MedicalHistoryEntry(id, patient.getId(), category,
                mapper.seal(content, MedicalHistoryEntry.CONTENT_COLUMN, id), by, now);
        em.persist(entry);
        appendRevision(entry, content, 1, by, now);
        audit.record(AuditAction.CREATE, TARGET, id, patient.getId());
        em.flush();
        return mapper.entry(entry);
    }

    @Transactional
    public HistoryEntryView update(UUID entryId, HistoryCategory category, String content, EntryStatus status) {
        MedicalHistoryEntry entry = entries.findByIdForUpdate(entryId)
                .orElseThrow(() -> ApiException.notFound("History entry"));
        Patient patient = guard.doctorPatient(entry.getPatientId());
        MedicalAccessGuard.requireWritable(patient);
        UUID by = CurrentUser.require().id();
        Instant now = clock.instant();
        entry.update(category, mapper.seal(content, MedicalHistoryEntry.CONTENT_COLUMN, entry.getId()), status, by,
                now);
        appendRevision(entry, content, revisions.lastRevision(entry.getId()) + 1, by, now);
        audit.record(AuditAction.UPDATE, TARGET, entry.getId(), patient.getId());
        em.flush();
        return mapper.entry(entry);
    }

    @Transactional
    public List<HistoryRevisionView> revisions(UUID entryId) {
        MedicalHistoryEntry entry = entries.findById(entryId).orElseThrow(() -> ApiException.notFound("History entry"));
        Patient patient = guard.doctorPatient(entry.getPatientId());
        audit.record(AuditAction.READ, TARGET, entry.getId(), patient.getId());
        return revisions.findByEntryIdOrderByRevisionAsc(entry.getId()).stream().map(mapper::revision).toList();
    }

    private void appendRevision(MedicalHistoryEntry entry, String content, int number, UUID by, Instant now) {
        UUID revisionId = UUID.randomUUID();
        em.persist(new MedicalHistoryRevision(revisionId, entry.getId(), number, entry.getCategory(),
                mapper.seal(content, MedicalHistoryRevision.CONTENT_COLUMN, revisionId), entry.getStatus(), by, now));
    }
}
