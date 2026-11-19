package com.cabinet.medical.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

/** Append-only snapshot of a consultation's texts after each save; values bound to the revision's own id. */
@Entity
@Immutable
@Table(name = "consultation_revision")
public class ConsultationRevision {

    public static final String REASON = "consultation_revision.reason";
    public static final String NOTES = "consultation_revision.notes";
    public static final String DIAGNOSIS = "consultation_revision.diagnosis";
    public static final String PATIENT_SUMMARY = "consultation_revision.patient_summary";

    @Id
    private UUID id;

    @Column(name = "consultation_id", nullable = false)
    private UUID consultationId;

    @Column(nullable = false)
    private int revision;

    @Column(columnDefinition = "text")
    private String reason;

    @Column(columnDefinition = "text")
    private String notes;

    @Column(columnDefinition = "text")
    private String diagnosis;

    @Column(name = "patient_summary", columnDefinition = "text")
    private String patientSummary;

    @Column(name = "changed_by", nullable = false)
    private UUID changedBy;

    @Column(name = "changed_at", nullable = false)
    private Instant changedAt;

    protected ConsultationRevision() {
        // for JPA
    }

    public ConsultationRevision(UUID id, UUID consultationId, int revision, String encReason, String encNotes,
                                String encDiagnosis, String encSummary, UUID changedBy, Instant changedAt) {
        this.id = id;
        this.consultationId = consultationId;
        this.revision = revision;
        this.reason = encReason;
        this.notes = encNotes;
        this.diagnosis = encDiagnosis;
        this.patientSummary = encSummary;
        this.changedBy = changedBy;
        this.changedAt = changedAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getConsultationId() {
        return consultationId;
    }

    public int getRevision() {
        return revision;
    }

    public String getReason() {
        return reason;
    }

    public String getNotes() {
        return notes;
    }

    public String getDiagnosis() {
        return diagnosis;
    }

    public String getPatientSummary() {
        return patientSummary;
    }

    public UUID getChangedBy() {
        return changedBy;
    }

    public Instant getChangedAt() {
        return changedAt;
    }
}
