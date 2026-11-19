package com.cabinet.medical.domain;

import com.cabinet.medical.domain.MedicalEnums.ConsultationStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/**
 * A consultation. Medical texts are v2 ciphertext bound to this consultation's id and their column. Drafts are edited
 * only by their author; finalization locks it (database trigger too); corrections are addenda.
 */
@Entity
@Table(name = "consultation")
public class Consultation {

    public static final String REASON = "consultation.reason";
    public static final String NOTES = "consultation.notes";
    public static final String DIAGNOSIS = "consultation.diagnosis";
    public static final String PATIENT_SUMMARY = "consultation.patient_summary";

    @Id
    private UUID id;

    @Column(name = "patient_id", nullable = false, updatable = false)
    private UUID patientId;

    @Column(name = "doctor_id", nullable = false, updatable = false)
    private UUID doctorId;

    @Column(name = "appointment_id", updatable = false)
    private UUID appointmentId;

    @Column(name = "consulted_at", nullable = false)
    private Instant consultedAt;

    @Column(columnDefinition = "text")
    private String reason;

    @Column(columnDefinition = "text")
    private String notes;

    @Column(columnDefinition = "text")
    private String diagnosis;

    @Column(name = "patient_summary", columnDefinition = "text")
    private String patientSummary;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private ConsultationStatus status;

    @Column(name = "finalized_at")
    private Instant finalizedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(nullable = false)
    private long version;

    protected Consultation() {
        // for JPA
    }

    public Consultation(UUID id, UUID patientId, UUID doctorId, UUID appointmentId, Instant consultedAt,
                        Instant now) {
        this.id = id;
        this.patientId = patientId;
        this.doctorId = doctorId;
        this.appointmentId = appointmentId;
        this.consultedAt = consultedAt;
        this.status = ConsultationStatus.DRAFT;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** Sets the encrypted texts (already bound to this id). Only for drafts (checked by the service). */
    public void setContent(Instant newConsultedAt, String encReason, String encNotes, String encDiagnosis,
                           String encSummary, Instant now) {
        this.consultedAt = newConsultedAt;
        this.reason = encReason;
        this.notes = encNotes;
        this.diagnosis = encDiagnosis;
        this.patientSummary = encSummary;
        this.updatedAt = now;
    }

    public void finalizeAt(Instant now) {
        this.status = ConsultationStatus.FINALIZED;
        this.finalizedAt = now;
        this.updatedAt = now;
    }

    public boolean isFinalized() {
        return status == ConsultationStatus.FINALIZED;
    }

    public UUID getId() {
        return id;
    }

    public UUID getPatientId() {
        return patientId;
    }

    public UUID getDoctorId() {
        return doctorId;
    }

    public UUID getAppointmentId() {
        return appointmentId;
    }

    public Instant getConsultedAt() {
        return consultedAt;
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

    public ConsultationStatus getStatus() {
        return status;
    }

    public Instant getFinalizedAt() {
        return finalizedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
