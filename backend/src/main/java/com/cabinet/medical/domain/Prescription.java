package com.cabinet.medical.domain;

import com.cabinet.medical.domain.MedicalEnums.PrescriptionStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/** A prescription: encrypted JSON list of items, never edited; cancelled (kept) when wrong. */
@Entity
@Table(name = "prescription")
public class Prescription {

    public static final String CONTENT_COLUMN = "prescription.content";

    @Id
    private UUID id;

    @Column(name = "consultation_id", nullable = false, updatable = false)
    private UUID consultationId;

    @Column(name = "patient_id", nullable = false, updatable = false)
    private UUID patientId;

    @Column(name = "doctor_id", nullable = false, updatable = false)
    private UUID doctorId;

    @Column(name = "issued_at", nullable = false, updatable = false)
    private Instant issuedAt;

    @Column(nullable = false, updatable = false, columnDefinition = "text")
    private String content;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private PrescriptionStatus status;

    @Column(name = "cancelled_by")
    private UUID cancelledBy;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    /** The practice stamp active at issue, printed on the PDF (V28); NULL: issued earlier, or no active stamp. */
    @Column(name = "stamp_id", updatable = false)
    private UUID stampId;

    @Version
    @Column(nullable = false)
    private long version;

    protected Prescription() {
        // for JPA
    }

    public Prescription(UUID id, UUID consultationId, UUID patientId, UUID doctorId, Instant issuedAt,
                        String encryptedContent, UUID stampId) {
        this.id = id;
        this.consultationId = consultationId;
        this.patientId = patientId;
        this.doctorId = doctorId;
        this.issuedAt = issuedAt;
        this.content = encryptedContent;
        this.stampId = stampId;
        this.status = PrescriptionStatus.ACTIVE;
    }

    public void cancel(UUID by, Instant at) {
        this.status = PrescriptionStatus.CANCELLED;
        this.cancelledBy = by;
        this.cancelledAt = at;
    }

    public UUID getId() {
        return id;
    }

    public UUID getConsultationId() {
        return consultationId;
    }

    public UUID getPatientId() {
        return patientId;
    }

    public UUID getDoctorId() {
        return doctorId;
    }

    public Instant getIssuedAt() {
        return issuedAt;
    }

    public String getContent() {
        return content;
    }

    public UUID getStampId() {
        return stampId;
    }

    public PrescriptionStatus getStatus() {
        return status;
    }

    public UUID getCancelledBy() {
        return cancelledBy;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }
}
