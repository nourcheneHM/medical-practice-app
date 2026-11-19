package com.cabinet.medical.domain;

import com.cabinet.medical.domain.MedicalEnums.AddendumField;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

/** Append-only correction of a finalized consultation; names the field it corrects. */
@Entity
@Immutable
@Table(name = "consultation_addendum")
public class ConsultationAddendum {

    public static final String CONTENT_COLUMN = "consultation_addendum.content";

    @Id
    private UUID id;

    @Column(name = "consultation_id", nullable = false)
    private UUID consultationId;

    @Column(name = "author_id", nullable = false)
    private UUID authorId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AddendumField field;

    @Column(nullable = false, columnDefinition = "text")
    private String content;

    protected ConsultationAddendum() {
        // for JPA
    }

    public ConsultationAddendum(UUID id, UUID consultationId, UUID authorId, Instant createdAt, AddendumField field,
                                String encryptedContent) {
        this.id = id;
        this.consultationId = consultationId;
        this.authorId = authorId;
        this.createdAt = createdAt;
        this.field = field;
        this.content = encryptedContent;
    }

    public UUID getId() {
        return id;
    }

    public UUID getConsultationId() {
        return consultationId;
    }

    public UUID getAuthorId() {
        return authorId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public AddendumField getField() {
        return field;
    }

    public String getContent() {
        return content;
    }
}
