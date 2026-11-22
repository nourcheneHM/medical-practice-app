package com.cabinet.notification.api;

import com.cabinet.notification.domain.NotificationEnums.NotificationStatus;
import com.cabinet.notification.domain.NotificationEnums.NotificationType;
import com.cabinet.notification.domain.NotificationEnums.SkipReason;
import com.cabinet.scheduling.api.AppointmentViews.PatientRef;
import java.time.Instant;
import java.util.UUID;

/** Delivery metadata only: never an e-mail address nor an e-mail body. */
public final class NotificationViews {

    private NotificationViews() {
    }

    public record NotificationView(UUID id, NotificationType type, NotificationStatus status, int attempts,
                                   Instant scheduledFor, Instant sentAt, String lastErrorType, SkipReason skipReason,
                                   UUID resendOf, Instant createdAt) {
    }

    /** Secretary list: the notification plus the appointment and patient it concerns. */
    public record NotificationListItem(UUID id, NotificationType type, NotificationStatus status, int attempts,
                                       Instant scheduledFor, Instant sentAt, String lastErrorType,
                                       SkipReason skipReason, UUID resendOf, Instant createdAt, UUID appointmentId,
                                       Instant startAt, PatientRef patient) {
    }
}
