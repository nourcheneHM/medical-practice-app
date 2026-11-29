package com.cabinet.settings.stamp;

import com.cabinet.audit.AuditAction;
import com.cabinet.audit.AuditService;
import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import com.cabinet.common.security.CurrentUser;
import com.cabinet.settings.stamp.StampImageValidator.NormalizedStamp;
import java.io.IOException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

/**
 * The practice stamp (OBS-30 approved plan §5): one active version, earlier ones retired and kept because issued
 * documents point at them (D1, D10). Replacing is one transaction (retire the active version, insert the new one),
 * serialised by a transaction-scoped advisory lock, with the database's one-active index as the last guard
 * (safeguard 1). Audit: CREATE / REVOKE on target PRACTICE_STAMP, never any content. Logs carry sizes and hashes only.
 */
@Service
public class PracticeStampService {

    static final String AUDIT_TARGET = "PRACTICE_STAMP";
    private static final Logger log = LoggerFactory.getLogger(PracticeStampService.class);
    /** Serialises every change of the active stamp (pg_advisory_xact_lock key). */
    private static final long LOCK_KEY = 0x0B5_30_57A3BL;

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private TransactionTemplate tx;
    @Autowired
    private AuditService audit;
    @Autowired
    private Clock clock;

    public record StampView(UUID id, int widthPx, int heightPx, int sizeBytes, Instant uploadedAt, UUID uploadedById,
                            String uploadedByName) {
    }

    /** The active stamp, if any (metadata only). */
    public Optional<StampView> current() {
        List<StampView> rows = jdbc.query("""
                SELECT s.id, s.width_px, s.height_px, s.size_bytes, s.uploaded_at, s.uploaded_by,
                       u.first_name || ' ' || u.last_name AS uploader
                  FROM practice_stamp s JOIN users u ON u.id = s.uploaded_by
                 WHERE s.retired_at IS NULL
                """, (rs, i) -> new StampView(rs.getObject("id", UUID.class), rs.getInt("width_px"), rs.getInt("height_px"),
                rs.getInt("size_bytes"), rs.getTimestamp("uploaded_at").toInstant(), rs.getObject("uploaded_by", UUID.class),
                rs.getString("uploader")));
        return rows.stream().findFirst();
    }

    public StampView requireCurrent() {
        return current().orElseThrow(PracticeStampService::notSet);
    }

    /** The active stamp's PNG (admin preview). */
    public byte[] currentImage() {
        return jdbc.query("SELECT content FROM practice_stamp WHERE retired_at IS NULL", (rs, i) -> rs.getBytes(1))
                .stream().findFirst().orElseThrow(PracticeStampService::notSet);
    }

    /** Id of the active stamp, read inside the caller's transaction (issue, payment); empty when none. */
    public Optional<UUID> activeId() {
        return jdbc.query("SELECT id FROM practice_stamp WHERE retired_at IS NULL", (rs, i) -> rs.getObject(1, UUID.class))
                .stream().findFirst();
    }

    /** PNG of a given version (retired ones included): what a document printed. */
    public Optional<byte[]> content(UUID id) {
        if (id == null) {
            return Optional.empty();
        }
        return jdbc.query("SELECT content FROM practice_stamp WHERE id = ?", (rs, i) -> rs.getBytes(1), id)
                .stream().findFirst();
    }

    public StampView upload(MultipartFile file) {
        UUID by = CurrentUser.require().id();
        if (file == null || file.isEmpty()) {
            return upload(new byte[0], by);
        }
        if (file.getSize() > StampImageValidator.MAX_BYTES) {   // refused before reading it
            throw StampImageValidator.tooLarge();
        }
        try {
            return upload(file.getBytes(), by);
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.STAMP_FILE_INVALID, "The file could not be read.")
                    .with("reason", "UNREADABLE");
        }
    }

    StampView upload(byte[] bytes, UUID by) {
        NormalizedStamp stamp = StampImageValidator.normalize(bytes);
        UUID id = UUID.randomUUID();
        Instant now = clock.instant();
        try {
            tx.executeWithoutResult(status -> {
                lock();
                List<UUID> retired = jdbc.query("""
                        UPDATE practice_stamp SET retired_at = greatest(?, uploaded_at), retired_by = ?
                         WHERE retired_at IS NULL RETURNING id
                        """, (rs, i) -> rs.getObject(1, UUID.class), Timestamp.from(now), by);
                jdbc.update("""
                        INSERT INTO practice_stamp (id, content, media_type, sha256, width_px, height_px, size_bytes,
                                                    uploaded_at, uploaded_by)
                        VALUES (?, ?, 'image/png', ?, ?, ?, ?, ?, ?)
                        """, id, stamp.png(), stamp.sha256(), stamp.width(), stamp.height(), stamp.png().length,
                        Timestamp.from(now), by);
                retired.forEach(old -> audit.record(AuditAction.REVOKE, AUDIT_TARGET, old));
                audit.record(AuditAction.CREATE, AUDIT_TARGET, id);
            });
        } catch (DuplicateKeyException e) {
            // cannot happen while every change takes the lock; kept as a clean answer if it ever does
            throw ApiException.conflict(ErrorCode.CONFLICT, "The stamp was changed at the same time. Try again.");
        }
        log.info("Practice stamp {} uploaded ({}x{} px, {} bytes, sha256 {})", id, stamp.width(), stamp.height(),
                stamp.png().length, stamp.sha256());
        return requireCurrent();
    }

    /** Retires the active stamp: documents already issued keep theirs, the next ones have none. */
    public void retire() {
        UUID by = CurrentUser.require().id();
        Instant now = clock.instant();
        UUID retired = tx.execute(status -> {
            lock();
            List<UUID> ids = jdbc.query("""
                    UPDATE practice_stamp SET retired_at = greatest(?, uploaded_at), retired_by = ?
                     WHERE retired_at IS NULL RETURNING id
                    """, (rs, i) -> rs.getObject(1, UUID.class), Timestamp.from(now), by);
            if (ids.isEmpty()) {
                throw notSet();
            }
            audit.record(AuditAction.REVOKE, AUDIT_TARGET, ids.getFirst());
            return ids.getFirst();
        });
        log.info("Practice stamp {} retired", retired);
    }

    private void lock() {
        jdbc.query("SELECT pg_advisory_xact_lock(?)", rs -> { }, LOCK_KEY);
    }

    private static ApiException notSet() {
        return new ApiException(HttpStatus.NOT_FOUND, ErrorCode.STAMP_NOT_SET, "No practice stamp is set.");
    }
}
