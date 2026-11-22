package com.cabinet.consent.domain;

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
import org.hibernate.annotations.Immutable;

/**
 * A consent decision with its policy version and timestamp. Rows are never updated or deleted
 * (UPDATE/DELETE are revoked from the application role): a later decision is a new row, so history is kept.
 */
@Entity
@Immutable
@Table(name = "consent")
public class Consent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "patient_id")
    private UUID patientId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private ConsentType type;

    @Column(name = "policy_version", nullable = false, length = 20)
    private String policyVersion;

    @Column(name = "granted_at", nullable = false)
    private Instant grantedAt;

    @Column(name = "recorded_by")
    private UUID recordedBy;

    protected Consent() {
        // for JPA
    }

    public static Consent forUser(UUID userId, ConsentType type, String policyVersion, Instant grantedAt,
                                  UUID recordedBy) {
        Consent consent = new Consent();
        consent.userId = userId;
        consent.type = type;
        consent.policyVersion = policyVersion;
        consent.grantedAt = grantedAt;
        consent.recordedBy = recordedBy;
        return consent;
    }

    /** Consent obtained in person and recorded on a profile by a staff member (e.g. a secretary). */
    public static Consent forPatient(UUID patientId, ConsentType type, String policyVersion, Instant grantedAt,
                                     UUID recordedBy) {
        Consent consent = new Consent();
        consent.patientId = patientId;
        consent.type = type;
        consent.policyVersion = policyVersion;
        consent.grantedAt = grantedAt;
        consent.recordedBy = recordedBy;
        return consent;
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public UUID getPatientId() {
        return patientId;
    }

    public ConsentType getType() {
        return type;
    }

    public String getPolicyVersion() {
        return policyVersion;
    }

    public Instant getGrantedAt() {
        return grantedAt;
    }

    public UUID getRecordedBy() {
        return recordedBy;
    }
}
