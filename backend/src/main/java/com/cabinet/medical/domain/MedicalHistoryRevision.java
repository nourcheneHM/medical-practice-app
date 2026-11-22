package com.cabinet.medical.domain;

import com.cabinet.medical.domain.MedicalEnums.EntryStatus;
import com.cabinet.medical.domain.MedicalEnums.HistoryCategory;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

/** Append-only snapshot of an entry after each create/update; content bound to the revision's own id. */
@Entity
@Immutable
@Table(name = "medical_history_revision")
public class MedicalHistoryRevision {

    public static final String CONTENT_COLUMN = "medical_history_revision.content";

    @Id
    private UUID id;

    @Column(name = "entry_id", nullable = false)
    private UUID entryId;

    @Column(nullable = false)
    private int revision;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private HistoryCategory category;

    @Column(nullable = false, columnDefinition = "text")
    private String content;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private EntryStatus status;

    @Column(name = "changed_by", nullable = false)
    private UUID changedBy;

    @Column(name = "changed_at", nullable = false)
    private Instant changedAt;

    protected MedicalHistoryRevision() {
        // for JPA
    }

    public MedicalHistoryRevision(UUID id, UUID entryId, int revision, HistoryCategory category,
                                  String encryptedContent, EntryStatus status, UUID changedBy, Instant changedAt) {
        this.id = id;
        this.entryId = entryId;
        this.revision = revision;
        this.category = category;
        this.content = encryptedContent;
        this.status = status;
        this.changedBy = changedBy;
        this.changedAt = changedAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getEntryId() {
        return entryId;
    }

    public int getRevision() {
        return revision;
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

    public UUID getChangedBy() {
        return changedBy;
    }

    public Instant getChangedAt() {
        return changedAt;
    }
}
