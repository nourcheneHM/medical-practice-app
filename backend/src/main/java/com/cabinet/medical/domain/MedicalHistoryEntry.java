package com.cabinet.medical.domain;

import com.cabinet.medical.domain.MedicalEnums.EntryStatus;
import com.cabinet.medical.domain.MedicalEnums.HistoryCategory;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/** One antecedent or allergy. {@code content} is v2 ciphertext bound to this entry's id; never deleted. */
@Entity
@Table(name = "medical_history_entry")
public class MedicalHistoryEntry {

    public static final String CONTENT_COLUMN = "medical_history_entry.content";

    @Id
    private UUID id;

    @Column(name = "patient_id", nullable = false, updatable = false)
    private UUID patientId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private HistoryCategory category;

    @Column(nullable = false, columnDefinition = "text")
    private String content;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private EntryStatus status;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_by", nullable = false)
    private UUID updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(nullable = false)
    private long version;

    protected MedicalHistoryEntry() {
        // for JPA
    }

    public MedicalHistoryEntry(UUID id, UUID patientId, HistoryCategory category, String encryptedContent,
                               UUID by, Instant at) {
        this.id = id;
        this.patientId = patientId;
        this.category = category;
        this.content = encryptedContent;
        this.status = EntryStatus.ACTIVE;
        this.createdBy = by;
        this.createdAt = at;
        this.updatedBy = by;
        this.updatedAt = at;
    }

    public void update(HistoryCategory newCategory, String encryptedContent, EntryStatus newStatus, UUID by,
                       Instant at) {
        this.category = newCategory;
        this.content = encryptedContent;
        this.status = newStatus;
        this.updatedBy = by;
        this.updatedAt = at;
    }

    public UUID getId() {
        return id;
    }

    public UUID getPatientId() {
        return patientId;
    }

    public HistoryCategory getCategory() {
        return category;
    }

    public String getContent() {
        return content;
    }

    public EntryStatus getStatus() {
        return status;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public UUID getUpdatedBy() {
        return updatedBy;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
