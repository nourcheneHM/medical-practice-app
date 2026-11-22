package com.cabinet.medical.domain;

import com.cabinet.medical.domain.MedicalEnums.DocumentCategory;
import com.cabinet.medical.domain.MedicalEnums.DocumentStatus;
import com.cabinet.medical.domain.MedicalEnums.UploaderRole;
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
 * Metadata of a medical document. The file is stored encrypted (v2, bound to this id) under {@code storageKey};
 * title and original file name are encrypted too. Withdrawn documents are kept.
 */
@Entity
@Table(name = "medical_document")
public class MedicalDocument {

    public static final String FILE_COLUMN = "medical_document.file";
    public static final String TITLE_COLUMN = "medical_document.title";
    public static final String FILENAME_COLUMN = "medical_document.original_filename";

    @Id
    private UUID id;

    @Column(name = "patient_id", nullable = false, updatable = false)
    private UUID patientId;

    @Column(name = "uploaded_by", nullable = false, updatable = false)
    private UUID uploadedBy;

    @Enumerated(EnumType.STRING)
    @Column(name = "uploader_role", nullable = false, length = 10, updatable = false)
    private UploaderRole uploaderRole;

    @Column(name = "uploaded_at", nullable = false, updatable = false)
    private Instant uploadedAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false)
    private DocumentCategory category;

    @Column(nullable = false, updatable = false, columnDefinition = "text")
    private String title;

    @Column(name = "original_filename", nullable = false, updatable = false, columnDefinition = "text")
    private String originalFilename;

    @Column(name = "content_type", nullable = false, length = 50, updatable = false)
    private String contentType;

    @Column(name = "size_bytes", nullable = false, updatable = false)
    private long sizeBytes;

    @Column(nullable = false, length = 64, updatable = false)
    private String sha256;

    @Column(name = "storage_key", nullable = false, length = 64, updatable = false)
    private String storageKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private DocumentStatus status;

    @Column(name = "withdrawn_by")
    private UUID withdrawnBy;

    @Column(name = "withdrawn_at")
    private Instant withdrawnAt;

    @Version
    @Column(nullable = false)
    private long version;

    protected MedicalDocument() {
        // for JPA
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    public MedicalDocument(UUID id, UUID patientId, UUID uploadedBy, UploaderRole uploaderRole, Instant uploadedAt,
                           DocumentCategory category, String encTitle, String encFilename, String contentType,
                           long sizeBytes, String sha256, String storageKey) {
        this.id = id;
        this.patientId = patientId;
        this.uploadedBy = uploadedBy;
        this.uploaderRole = uploaderRole;
        this.uploadedAt = uploadedAt;
        this.category = category;
        this.title = encTitle;
        this.originalFilename = encFilename;
        this.contentType = contentType;
        this.sizeBytes = sizeBytes;
        this.sha256 = sha256;
        this.storageKey = storageKey;
        this.status = DocumentStatus.AVAILABLE;
    }

    public void withdraw(UUID by, Instant at) {
        this.status = DocumentStatus.WITHDRAWN;
        this.withdrawnBy = by;
        this.withdrawnAt = at;
    }

    public boolean isAvailable() {
        return status == DocumentStatus.AVAILABLE;
    }

    public UUID getId() {
        return id;
    }

    public UUID getPatientId() {
        return patientId;
    }

    public UUID getUploadedBy() {
        return uploadedBy;
    }

    public UploaderRole getUploaderRole() {
        return uploaderRole;
    }

    public Instant getUploadedAt() {
        return uploadedAt;
    }

    public DocumentCategory getCategory() {
        return category;
    }

    public String getTitle() {
        return title;
    }

    public String getOriginalFilename() {
        return originalFilename;
    }

    public String getContentType() {
        return contentType;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public String getSha256() {
        return sha256;
    }

    public String getStorageKey() {
        return storageKey;
    }

    public DocumentStatus getStatus() {
        return status;
    }

    public UUID getWithdrawnBy() {
        return withdrawnBy;
    }

    public Instant getWithdrawnAt() {
        return withdrawnAt;
    }
}
