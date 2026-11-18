package com.cabinet.patient.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A patient account waiting for an admin to link it to a profile (automatic linking was not reliable). */
@Entity
@Table(name = "patient_link_request")
public class PatientLinkRequest {

    public enum Reason { AMBIGUOUS_MATCH, MISSING_BIRTH_DATE }

    public enum Resolution { LINKED, PROFILE_CREATED }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30, updatable = false)
    private Reason reason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "resolved_by")
    private UUID resolvedBy;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private Resolution resolution;

    @Column(name = "patient_id")
    private UUID patientId;

    protected PatientLinkRequest() {
        // for JPA
    }

    public PatientLinkRequest(UUID userId, Reason reason, Instant createdAt) {
        this.userId = userId;
        this.reason = reason;
        this.createdAt = createdAt;
    }

    public void resolve(Resolution how, UUID patient, UUID by, Instant at) {
        this.resolution = how;
        this.patientId = patient;
        this.resolvedBy = by;
        this.resolvedAt = at;
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public Reason getReason() {
        return reason;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getResolvedAt() {
        return resolvedAt;
    }

    public UUID getResolvedBy() {
        return resolvedBy;
    }

    public Resolution getResolution() {
        return resolution;
    }

    public UUID getPatientId() {
        return patientId;
    }
}
