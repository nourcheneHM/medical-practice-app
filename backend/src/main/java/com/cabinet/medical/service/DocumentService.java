package com.cabinet.medical.service;

import com.cabinet.audit.AuditAction;
import com.cabinet.audit.AuditService;
import com.cabinet.common.crypto.EncryptionException;
import com.cabinet.common.crypto.FieldEncryptor;
import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import com.cabinet.common.security.AuthenticatedUser;
import com.cabinet.common.security.CurrentUser;
import com.cabinet.medical.api.MedicalViews.DocumentView;
import com.cabinet.medical.api.MedicalViews.PatientDocumentView;
import com.cabinet.medical.domain.DocumentRepository;
import com.cabinet.medical.domain.MedicalDocument;
import com.cabinet.medical.domain.MedicalEnums.DocumentCategory;
import com.cabinet.medical.domain.MedicalEnums.DocumentStatus;
import com.cabinet.medical.domain.MedicalEnums.UploaderRole;
import com.cabinet.patient.domain.Patient;
import jakarta.persistence.EntityManager;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.NoSuchFileException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

/**
 * Medical documents (approved plan §7). Every uploaded file is untrusted: size limit, type detected from the content,
 * encrypted (v2, bound to the document id) before it touches the disk, stored under a random key, and verified on
 * download (GCM tag + SHA-256). Only the uploader withdraws a document; nothing is deleted. All accesses audited.
 */
@Service
public class DocumentService {

    static final String TARGET = "MEDICAL_DOCUMENT";
    static final String LIST_TARGET = "MEDICAL_DOCUMENT_LIST";
    private static final Logger log = LoggerFactory.getLogger(DocumentService.class);

    private final DocumentRepository documents;
    private final DocumentStorage storage;
    private final DocumentProperties props;
    private final FieldEncryptor encryptor;
    private final MedicalAccessGuard guard;
    private final MedicalMapper mapper;
    private final AuditService audit;
    private final EntityManager em;
    private final TransactionTemplate tx;
    private final Clock clock;

    public DocumentService(DocumentRepository documents, DocumentStorage storage, DocumentProperties props,
                           FieldEncryptor encryptor, MedicalAccessGuard guard, MedicalMapper mapper,
                           AuditService audit, EntityManager em, TransactionTemplate tx, Clock clock) {
        this.documents = documents;
        this.storage = storage;
        this.props = props;
        this.encryptor = encryptor;
        this.guard = guard;
        this.mapper = mapper;
        this.audit = audit;
        this.em = em;
        this.tx = tx;
        this.clock = clock;
    }

    /** Decrypted, verified file ready to be streamed. */
    public record DownloadedDocument(byte[] content, String contentType, String filename) {
        @Override
        public String toString() {
            return "DownloadedDocument[" + contentType + ", " + content.length + " bytes]";
        }
    }

    // ---------------------------------------------------------------- upload

    public DocumentView uploadAsDoctor(UUID patientId, DocumentCategory category, String title, MultipartFile file) {
        Patient patient = guard.doctorPatient(patientId);
        MedicalAccessGuard.requireWritable(patient);
        return mapper.document(store(patient, category, title, file, UploaderRole.DOCTOR));
    }

    public PatientDocumentView uploadOwn(DocumentCategory category, String title, MultipartFile file) {
        Patient patient = guard.ownPatient();
        MedicalAccessGuard.requireWritable(patient);
        return mapper.patientDocument(store(patient, category, title, file, UploaderRole.PATIENT),
                CurrentUser.require().id());
    }

    private MedicalDocument store(Patient patient, DocumentCategory category, String title, MultipartFile file,
                                  UploaderRole role) {
        if (file == null || file.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.DOCUMENT_TYPE_NOT_ALLOWED,
                    "The file is empty or missing.");
        }
        if (file.getSize() > props.maxSizeBytes()) {
            throw tooLarge();
        }
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException e) {
            throw new UncheckedIOException("Upload could not be read", e);
        }
        if (content.length > props.maxSizeBytes()) {
            throw tooLarge();
        }
        String contentType = DocumentTypes.detect(content).orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST,
                ErrorCode.DOCUMENT_TYPE_NOT_ALLOWED, "Only PDF, JPEG and PNG files are accepted."));
        UUID id = UUID.randomUUID();
        UUID by = CurrentUser.require().id();
        String sha256 = sha256(content);
        String key = DocumentStorage.newKey();
        // Encrypt before anything touches the disk; the row is committed after the file is in place.
        storage.write(key, encryptor.encryptBytesBound(content, MedicalDocument.FILE_COLUMN, id));
        return tx.execute(status -> {
            MedicalDocument d = new MedicalDocument(id, patient.getId(), by, role, clock.instant(), category,
                    mapper.seal(title, MedicalDocument.TITLE_COLUMN, id),
                    mapper.seal(safeFilename(file.getOriginalFilename()), MedicalDocument.FILENAME_COLUMN, id),
                    contentType, content.length, sha256, key);
            em.persist(d);
            audit.record(AuditAction.CREATE, TARGET, id, patient.getId());
            em.flush();
            return d;
        });
    }

    // ---------------------------------------------------------------- read

    @Transactional
    public Page<DocumentView> listForDoctor(UUID patientId, int page, int size) {
        Patient patient = guard.doctorPatient(patientId);
        audit.record(AuditAction.READ, LIST_TARGET, patient.getId(), patient.getId());
        return documents.findByPatientIdOrderByUploadedAtDescIdAsc(patient.getId(), PageRequest.of(page, size))
                .map(mapper::document);
    }

    @Transactional
    public Page<PatientDocumentView> listOwn(int page, int size) {
        Patient patient = guard.ownPatient();
        UUID me = CurrentUser.require().id();
        audit.record(AuditAction.READ, LIST_TARGET, patient.getId(), patient.getId());
        return documents.findByPatientIdAndStatusOrderByUploadedAtDescIdAsc(patient.getId(), DocumentStatus.AVAILABLE,
                PageRequest.of(page, size)).map(d -> mapper.patientDocument(d, me));
    }

    @Transactional
    public DocumentView getForDoctor(UUID id) {
        MedicalDocument d = documents.findById(id).orElseThrow(() -> ApiException.notFound("Document"));
        guard.doctorPatient(d.getPatientId());
        audit.record(AuditAction.READ, TARGET, d.getId(), d.getPatientId());
        return mapper.document(d);
    }

    /** Doctors may also download withdrawn documents (kept for the record); audited. */
    @Transactional
    public DownloadedDocument downloadForDoctor(UUID id) {
        MedicalDocument d = documents.findById(id).orElseThrow(() -> ApiException.notFound("Document"));
        guard.doctorPatient(d.getPatientId());
        return download(d);
    }

    /** Patients: available documents of their own record only. */
    @Transactional
    public DownloadedDocument downloadOwn(UUID id) {
        Patient patient = guard.ownPatient();
        MedicalDocument d = documents.findById(id)
                .filter(x -> x.getPatientId().equals(patient.getId()) && x.isAvailable())
                .orElseThrow(() -> ApiException.notFound("Document"));
        return download(d);
    }

    private DownloadedDocument download(MedicalDocument d) {
        byte[] content;
        try {
            content = encryptor.decryptBytesBound(storage.read(d.getStorageKey()), MedicalDocument.FILE_COLUMN,
                    d.getId());
        } catch (EncryptionException e) {
            throw integrityFailure(d, "decryption failed (" + e.getClass().getSimpleName() + ")");
        } catch (UncheckedIOException e) {
            if (e.getCause() instanceof NoSuchFileException) {
                throw integrityFailure(d, "stored file is missing");
            }
            throw e;
        }
        if (!MessageDigest.isEqual(sha256(content).getBytes(), d.getSha256().getBytes())) {
            throw integrityFailure(d, "SHA-256 mismatch");
        }
        audit.record(AuditAction.DOWNLOAD, TARGET, d.getId(), d.getPatientId());
        return new DownloadedDocument(content, d.getContentType(),
                mapper.open(d.getOriginalFilename(), MedicalDocument.FILENAME_COLUMN, d.getId()));
    }

    // ---------------------------------------------------------------- withdraw (uploader only)

    @Transactional
    public DocumentView withdrawAsDoctor(UUID id) {
        MedicalDocument d = documents.findByIdForUpdate(id).orElseThrow(() -> ApiException.notFound("Document"));
        guard.doctorPatient(d.getPatientId());
        return mapper.document(withdraw(d));
    }

    @Transactional
    public PatientDocumentView withdrawOwn(UUID id) {
        Patient patient = guard.ownPatient();
        MedicalDocument d = documents.findByIdForUpdate(id)
                .filter(x -> x.getPatientId().equals(patient.getId()) && x.isAvailable())
                .orElseThrow(() -> ApiException.notFound("Document"));
        return mapper.patientDocument(withdraw(d), CurrentUser.require().id());
    }

    private MedicalDocument withdraw(MedicalDocument d) {
        MedicalAccessGuard.requireAuthor(d.getUploadedBy(), "document");
        if (d.isAvailable()) {
            AuthenticatedUser caller = CurrentUser.require();
            d.withdraw(caller.id(), clock.instant());
            audit.record(AuditAction.UPDATE, TARGET, d.getId(), d.getPatientId());
            em.flush();
        }
        return d;
    }

    // ---------------------------------------------------------------- helpers

    /**
     * Records the attempted access and the failure (committed even though this request rolls back), logs it with
     * ids only, and returns the error to throw. No content is ever returned.
     */
    private ApiException integrityFailure(MedicalDocument d, String reason) {
        log.error("SECURITY: integrity check failed for document {} (patient {}, actor {}): {}", d.getId(),
                d.getPatientId(), CurrentUser.require().id(), reason);
        audit.recordIndependently(AuditAction.INTEGRITY_FAILURE, TARGET, d.getId(), d.getPatientId());
        return new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCode.DOCUMENT_INTEGRITY_FAILED,
                "This document cannot be delivered: it failed its integrity check. The incident has been recorded.");
    }

    private ApiException tooLarge() {
        return new ApiException(HttpStatus.CONTENT_TOO_LARGE, ErrorCode.DOCUMENT_TOO_LARGE,
                "The file is too large (maximum 10 MB).");
    }

    /** Display name only (never used for storage): no path, no control characters, at most 200 characters. */
    static String safeFilename(String original) {
        if (original == null) {
            return "document";
        }
        String name = original.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}\"]", "").strip();
        if (name.isEmpty()) {
            return "document";
        }
        return name.length() > 200 ? name.substring(0, 200) : name;
    }

    static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
