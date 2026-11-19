package com.cabinet.audit;

import com.cabinet.common.security.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Appends to {@code audit_log} (append-only, see V5 and docs/security.md). Used by the medical services from
 * Phase 4 for every read and modification of medical data. The entry joins the caller's transaction, so it is
 * written if and only if the audited operation commits. Actor and IP are taken from the current request.
 */
@Service
public class AuditService {

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public AuditService(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.REQUIRED)
    public void record(AuditAction action, String targetType, UUID targetId) {
        record(action, targetType, targetId, null);
    }

    /** Same, with the patient concerned (Phase 4: every medical read and modification names the patient). */
    @Transactional(propagation = Propagation.REQUIRED)
    public void record(AuditAction action, String targetType, UUID targetId, UUID patientId) {
        AuthenticatedUser actor = currentActor();
        jdbc.update("""
                        INSERT INTO audit_log (occurred_at, actor_id, actor_role, action, target_type, target_id, ip,
                                               patient_id)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                Timestamp.from(clock.instant()),
                actor == null ? null : actor.id(),
                actor == null ? null : actor.role().name(),
                action.name(),
                targetType,
                targetId,
                clientIp(),
                patientId);
    }

    /**
     * Security events about a request that is going to fail (e.g. a document failing its integrity check): written
     * and committed in a separate transaction, so the entry survives the rollback of the caller. Same insert-only
     * path as {@link #record}: the append-only protections of the table are unchanged.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordIndependently(AuditAction action, String targetType, UUID targetId, UUID patientId) {
        record(action, targetType, targetId, patientId);
    }

    private static AuthenticatedUser currentActor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof AuthenticatedUser user ? user : null;
    }

    /** Remote address as seen by the server (behind the proxy, prod trusts its forwarded headers). */
    private static String clientIp() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            HttpServletRequest request = attributes.getRequest();
            String ip = request.getRemoteAddr();
            return ip != null && ip.length() <= 45 ? ip : null;
        }
        return null;
    }
}
