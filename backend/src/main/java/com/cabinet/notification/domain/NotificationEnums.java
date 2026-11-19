package com.cabinet.notification.domain;

/** Values of the {@code notification} table (CHECK constraints in V19). */
public final class NotificationEnums {

    private NotificationEnums() {
    }

    public enum NotificationType {
        APPOINTMENT_BOOKED,
        APPOINTMENT_CANCELLED,
        APPOINTMENT_RESCHEDULED,
        APPOINTMENT_REMINDER;

        public boolean isReminder() {
            return this == APPOINTMENT_REMINDER;
        }
    }

    public enum NotificationStatus { PENDING, SENDING, SENT, FAILED, SKIPPED, CANCELLED }

    public enum SkipReason {
        /** Neither the profile nor the linked account has an e-mail address. */
        NO_RECIPIENT,
        /** Reminder: the appointment is no longer confirmed, or its start changed. */
        APPOINTMENT_CHANGED,
        /** Reminder: the appointment starts in 2 hours or less (e.g. after a server outage). */
        TOO_LATE
    }
}
