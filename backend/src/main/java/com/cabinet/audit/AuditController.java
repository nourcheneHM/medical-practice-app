package com.cabinet.audit;

import com.cabinet.audit.AuditQueryService.AdminAuditEntry;
import com.cabinet.audit.AuditQueryService.AuditPage;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Admin view of the audit log: metadata only (actor, role, action, timestamp, target ids); never medical content. */
@RestController
@RequestMapping("/api/v1/audit")
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Audit (admin)")
public class AuditController {

    private final AuditQueryService audit;

    public AuditController(AuditQueryService audit) {
        this.audit = audit;
    }

    @GetMapping
    @Operation(summary = "Audit entries (metadata only), newest first; range ≤ 366 days. Each call is itself recorded "
            + "(targetType AUDIT_LOG): filter on it to see who consulted the audit log.")
    public AuditPage<AdminAuditEntry> search(
            @RequestParam(required = false) UUID patientId,
            @RequestParam(required = false) UUID actorId,
            @RequestParam(required = false) AuditAction action,
            @RequestParam(required = false) @Pattern(regexp = "[A-Z_]{1,40}") String targetType,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int size) {
        return audit.search(patientId, actorId, action == null ? null : action.name(), targetType, from.toInstant(),
                to.toInstant(), page, size);
    }
}
