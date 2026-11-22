package com.cabinet.notification.domain;

import com.cabinet.notification.domain.NotificationEnums.NotificationStatus;
import com.cabinet.notification.domain.NotificationEnums.NotificationType;
import com.cabinet.notification.domain.NotificationEnums.SkipReason;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * One appointment e-mail to a patient (outbox row). Created through JPA in the appointment transaction; its delivery
 * state is then changed only by the dispatcher with conditional SQL updates. Holds no e-mail address and no body.
 */
@Entity
@Table(name = "notification")
public class Notification {

    @Id
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 30)
    private NotificationType type;

    @Column(name = "appointment_id", nullable = false, updatable = false)
    private UUID appointmentId;

    @Column(name = "patient_id", nullable = false, updatable = false)
    private UUID patientId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private NotificationStatus status;

    @Column(name = "scheduled_for", nullable = false, updatable = false)
    private Instant scheduledFor;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(nullable = false)
    private short attempts;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "last_error", length = 100)
    private String lastError;

    @Enumerated(EnumType.STRING)
    @Column(name = "skip_reason", length = 30)
    private SkipReason skipReason;

    @Column(name = "previous_doctor_id", updatable = false)
    private UUID previousDoctorId;

    @Column(name = "previous_start_at", updatable = false)
    private Instant previousStartAt;

    @Column(name = "appointment_start_at", nullable = false, updatable = false)
    private Instant appointmentStartAt;

    /** Doctor named in the e-mail (with {@link #appointmentStartAt}: what the e-mail says). */
    @Column(name = "appointment_doctor_id", nullable = false, updatable = false)
    private UUID appointmentDoctorId;

    @Column(name = "resend_of", updatable = false)
    private UUID resendOf;

    @Column(name = "requested_by", updatable = false)
    private UUID requestedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "sent_at")
    private Instant sentAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Notification() {
        // for JPA
    }

    private Notification(NotificationType type, UUID appointmentId, UUID patientId, Instant scheduledFor,
                         Instant appointmentStartAt, UUID appointmentDoctorId, Instant now) {
        this.id = UUID.randomUUID();
        this.type = type;
        this.appointmentId = appointmentId;
        this.patientId = patientId;
        this.status = NotificationStatus.PENDING;
        this.scheduledFor = scheduledFor;
        this.nextAttemptAt = scheduledFor;
        this.appointmentStartAt = appointmentStartAt;
        this.appointmentDoctorId = appointmentDoctorId;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** Confirmation, cancellation: due now. */
    public static Notification immediate(NotificationType type, UUID appointmentId, UUID patientId,
                                         Instant appointmentStart, UUID doctorId, Instant now) {
        return new Notification(type, appointmentId, patientId, now, appointmentStart, doctorId, now);
    }

    /** Reschedule: due now, with what changed. */
    public static Notification rescheduled(UUID appointmentId, UUID patientId, Instant appointmentStart,
                                           UUID doctorId, UUID previousDoctorId, Instant previousStartAt,
                                           Instant now) {
        Notification n = new Notification(NotificationType.APPOINTMENT_RESCHEDULED, appointmentId, patientId, now,
                appointmentStart, doctorId, now);
        n.previousDoctorId = previousDoctorId;
        n.previousStartAt = previousStartAt;
        return n;
    }

    /** Reminder due at {@code scheduledFor}, for the appointment starting at {@code appointmentStart}. */
    public static Notification reminder(UUID appointmentId, UUID patientId, Instant appointmentStart,
                                        UUID doctorId, Instant scheduledFor, Instant now) {
        return new Notification(NotificationType.APPOINTMENT_REMINDER, appointmentId, patientId, scheduledFor,
                appointmentStart, doctorId, now);
    }

    /** A new delivery of a failed notification, due now, with three fresh attempts. */
    public static Notification resendOf(Notification failed, UUID requestedBy, Instant now) {
        Notification n = new Notification(failed.type, failed.appointmentId, failed.patientId, now,
                failed.appointmentStartAt, failed.appointmentDoctorId, now);
        n.previousDoctorId = failed.previousDoctorId;
        n.previousStartAt = failed.previousStartAt;
        n.resendOf = failed.id;
        n.requestedBy = requestedBy;
        return n;
    }

    public UUID getId() {
        return id;
    }

    public NotificationType getType() {
        return type;
    }

    public UUID getAppointmentId() {
        return appointmentId;
    }

    public UUID getPatientId() {
        return patientId;
    }

    public NotificationStatus getStatus() {
        return status;
    }

    public Instant getScheduledFor() {
        return scheduledFor;
    }

    public Instant getNextAttemptAt() {
        return nextAttemptAt;
    }

    public int getAttempts() {
        return attempts;
    }

    public String getLastError() {
        return lastError;
    }

    public SkipReason getSkipReason() {
        return skipReason;
    }

    public UUID getPreviousDoctorId() {
        return previousDoctorId;
    }

    public Instant getPreviousStartAt() {
        return previousStartAt;
    }

    public Instant getAppointmentStartAt() {
        return appointmentStartAt;
    }

    public UUID getAppointmentDoctorId() {
        return appointmentDoctorId;
    }

    public UUID getResendOf() {
        return resendOf;
    }

    public UUID getRequestedBy() {
        return requestedBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getSentAt() {
        return sentAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
