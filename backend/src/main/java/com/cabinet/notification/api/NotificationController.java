package com.cabinet.notification.api;

import com.cabinet.notification.api.NotificationViews.NotificationListItem;
import com.cabinet.notification.api.NotificationViews.NotificationView;
import com.cabinet.notification.domain.NotificationEnums.NotificationStatus;
import com.cabinet.notification.service.NotificationService;
import com.cabinet.notification.service.NotificationService.ResendResult;
import com.cabinet.user.api.UserDtos.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Delivery status of the appointment e-mails (approved plan §10). Metadata only: no e-mail address, no body.
 * Secretaries: everything; doctors: notifications of their own appointments; patients and admins: 403.
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Notifications")
public class NotificationController {

    private final NotificationService notifications;

    public NotificationController(NotificationService notifications) {
        this.notifications = notifications;
    }

    @GetMapping("/appointments/{id}/notifications")
    @PreAuthorize("hasAnyRole('SECRETARY', 'DOCTOR')")
    @Operation(summary = "E-mails of one appointment and their delivery status")
    public List<NotificationView> forAppointment(@PathVariable UUID id) {
        return notifications.forAppointment(id);
    }

    @GetMapping("/notifications")
    @PreAuthorize("hasRole('SECRETARY')")
    @Operation(summary = "Notifications, newest first (e.g. status=FAILED to follow up failed deliveries)")
    public PageResponse<NotificationListItem> search(
            @RequestParam(required = false) NotificationStatus status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return PageResponse.from(notifications.search(status, from == null ? null : from.toInstant(),
                to == null ? null : to.toInstant(), page, size));
    }

    @PostMapping("/notifications/{id}/resend")
    @PreAuthorize("hasRole('SECRETARY')")
    @Operation(summary = "Send a failed notification again (idempotent: a repeated request returns the same resend)")
    public ResponseEntity<NotificationView> resend(@PathVariable UUID id) {
        ResendResult result = notifications.resend(id);
        if (result.created()) {
            return ResponseEntity.created(URI.create("/api/v1/notifications/" + result.notification().id()))
                    .body(result.notification());
        }
        return ResponseEntity.ok(result.notification());
    }
}
