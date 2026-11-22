package com.cabinet.doctor.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Explicit admin assignment of a patient to a doctor: grounds for doctor access to that patient while active.
 * Revocation keeps the row (history); rows are never deleted.
 */
@Entity
@Table(name = "doctor_patient_assignment")
public class DoctorPatientAssignment {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "doctor_id", nullable = false, updatable = false)
    private UUID doctorId;

    @Column(name = "patient_id", nullable = false, updatable = false)
    private UUID patientId;

    @Column(name = "assigned_by", nullable = false, updatable = false)
    private UUID assignedBy;

    @Column(name = "assigned_at", nullable = false, updatable = false)
    private Instant assignedAt;

    @Column(name = "revoked_by")
    private UUID revokedBy;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    protected DoctorPatientAssignment() {
        // for JPA
    }

    public DoctorPatientAssignment(UUID doctorId, UUID patientId, UUID assignedBy, Instant assignedAt) {
        this.doctorId = doctorId;
        this.patientId = patientId;
        this.assignedBy = assignedBy;
        this.assignedAt = assignedAt;
    }

    public boolean isActive() {
        return revokedAt == null;
    }

    public void revoke(UUID by, Instant at) {
        if (revokedAt == null) {
            this.revokedBy = by;
            this.revokedAt = at.isBefore(assignedAt) ? assignedAt : at;
        }
    }

    public UUID getId() {
        return id;
    }

    public UUID getDoctorId() {
        return doctorId;
    }

    public UUID getPatientId() {
        return patientId;
    }

    public UUID getAssignedBy() {
        return assignedBy;
    }

    public Instant getAssignedAt() {
        return assignedAt;
    }

    public UUID getRevokedBy() {
        return revokedBy;
    }

    public Instant getRevokedAt() {
        return revokedAt;
    }
}
