package com.cabinet.audit;

import com.cabinet.common.exception.ApiException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Views of the audit log (approved plan §8.2–8.3). Neither ever returns medical content (the audit log
 * contains none) nor IP addresses. The admin view returns identifiers only (no names).
 *
 * <p>Every successful query is itself recorded (one row, written after the query so a response never contains its
 * own entry): target {@code AUDIT_LOG} for the admin view, {@code PATIENT_ACCESS_LOG} for a patient's access log. These
 * rows have no {@code patient_id}: they never appear in a patient's access log and reading them is not access to
 * medical data, so viewing them creates one more row of the same kind and nothing else (no recursion).
 */
@Service
public class AuditQueryService {

    static final Duration MAX_RANGE = Duration.ofDays(366);

    static final String ADMIN_VIEW_TARGET = "AUDIT_LOG";
    static final String PATIENT_VIEW_TARGET = "PATIENT_ACCESS_LOG";

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    public AuditQueryService(JdbcTemplate jdbc, AuditService audit) {
        this.audit = audit;
        this.jdbc = jdbc;
    }

    /** Admin: actor, role, action, timestamp and target identifiers. */
    public record AdminAuditEntry(Instant occurredAt, UUID actorId, String actorRole, String action,
                                  String targetType, UUID targetId, UUID patientId) {
    }

    /** Patient: when, what kind of access, and who (role; a doctor's name; "vous" for the patient). */
    public record AccessLogEntry(Instant occurredAt, String action, String targetType, String actorRole,
                                 String actorName) {
    }

    public record AuditPage<T>(List<T> content, int page, int size, long totalElements) {
    }

    @Transactional
    public AuditPage<AdminAuditEntry> search(UUID patientId, UUID actorId, String action, String targetType,
                                             Instant from, Instant to,
                                             int page, int size) {
        requireRange(from, to);
        StringBuilder where = new StringBuilder(" WHERE occurred_at >= ? AND occurred_at < ?");
        List<Object> args = new ArrayList<>(List.of(Timestamp.from(from), Timestamp.from(to)));
        if (patientId != null) {
            where.append(" AND patient_id = ?");
            args.add(patientId);
        }
        if (actorId != null) {
            where.append(" AND actor_id = ?");
            args.add(actorId);
        }
        if (action != null) {
            where.append(" AND action = ?");
            args.add(action);
        }
        if (targetType != null) {
            where.append(" AND target_type = ?");
            args.add(targetType);
        }
        long total = jdbc.queryForObject("SELECT count(*) FROM audit_log" + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(size);
        pageArgs.add((long) page * size);
        List<AdminAuditEntry> rows = jdbc.query("SELECT occurred_at, actor_id, actor_role, action, target_type, "
                        + "target_id, patient_id FROM audit_log" + where + " ORDER BY occurred_at DESC, id DESC "
                        + "LIMIT ? OFFSET ?",
                (rs, i) -> new AdminAuditEntry(rs.getTimestamp("occurred_at").toInstant(),
                        rs.getObject("actor_id", UUID.class), rs.getString("actor_role"), rs.getString("action"),
                        rs.getString("target_type"), rs.getObject("target_id", UUID.class),
                        rs.getObject("patient_id", UUID.class)),
                pageArgs.toArray());
        // who consulted the audit log, and for which patient filter if any (target_id); never tied to a patient
        audit.record(AuditAction.READ, ADMIN_VIEW_TARGET, patientId, null);
        return new AuditPage<>(rows, page, size, total);
    }

    /** Accesses to one patient's record, for that patient. */
    @Transactional
    public AuditPage<AccessLogEntry> accessLog(UUID patientId, UUID patientUserId, Instant from, Instant to,
                                               int page, int size) {
        requireRange(from, to);
        Object[] args = {patientId, Timestamp.from(from), Timestamp.from(to)};
        long total = jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE patient_id = ? AND occurred_at >= ? "
                + "AND occurred_at < ?", Long.class, args);
        List<AccessLogEntry> rows = jdbc.query("""
                        SELECT a.occurred_at, a.action, a.target_type, a.actor_role, a.actor_id,
                               u.first_name, u.last_name
                          FROM audit_log a LEFT JOIN users u ON u.id = a.actor_id
                         WHERE a.patient_id = ? AND a.occurred_at >= ? AND a.occurred_at < ?
                         ORDER BY a.occurred_at DESC, a.id DESC LIMIT ? OFFSET ?
                        """,
                (rs, i) -> {
                    String role = rs.getString("actor_role");
                    UUID actor = rs.getObject("actor_id", UUID.class);
                    String name = patientUserId.equals(actor) ? "vous"
                            : "DOCTOR".equals(role) ? "Dr " + rs.getString("first_name") + " " + rs.getString("last_name")
                            : null;
                    return new AccessLogEntry(rs.getTimestamp("occurred_at").toInstant(), rs.getString("action"),
                            rs.getString("target_type"), role, name);
                },
                patientId, Timestamp.from(from), Timestamp.from(to), size, (long) page * size);
        audit.record(AuditAction.READ, PATIENT_VIEW_TARGET, patientId, null);
        return new AuditPage<>(rows, page, size, total);
    }

    private static void requireRange(Instant from, Instant to) {
        if (from == null || to == null || !from.isBefore(to)) {
            throw ApiException.fieldError("to", "must be after from");
        }
        if (Duration.between(from, to).compareTo(MAX_RANGE) > 0) {
            throw ApiException.fieldError("to", "the range must not exceed 366 days");
        }
    }
}
