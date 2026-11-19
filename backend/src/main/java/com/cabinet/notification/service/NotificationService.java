package com.cabinet.notification.service;

import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import com.cabinet.common.security.AuthenticatedUser;
import com.cabinet.common.security.CurrentUser;
import com.cabinet.common.security.Role;
import com.cabinet.notification.api.NotificationViews.NotificationListItem;
import com.cabinet.notification.api.NotificationViews.NotificationView;
import com.cabinet.notification.domain.Notification;
import com.cabinet.notification.domain.NotificationEnums.NotificationStatus;
import com.cabinet.notification.domain.NotificationEnums.NotificationType;
import com.cabinet.notification.domain.NotificationEnums.SkipReason;
import com.cabinet.notification.domain.NotificationRepository;
import com.cabinet.scheduling.api.AppointmentViews.PatientRef;
import com.cabinet.scheduling.domain.Appointment;
import com.cabinet.scheduling.domain.AppointmentRepository;
import com.cabinet.scheduling.domain.AppointmentStatus;
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The outbox side of the notifications (approved plan §3, §6, §10). The {@code enqueue…} methods run inside the
 * appointment transaction (MANDATORY), so a committed appointment change always has its notification and a rolled-back
 * one never has; delivery happens later, outside that transaction ({@link NotificationDispatcher}).
 */
@Service
public class NotificationService {

    private final NotificationRepository notifications;
    private final AppointmentRepository appointments;
    private final EntityManager em;
    private final JdbcTemplate jdbc;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public NotificationService(NotificationRepository notifications, AppointmentRepository appointments,
                               EntityManager em, JdbcTemplate jdbc, ApplicationEventPublisher events, Clock clock) {
        this.notifications = notifications;
        this.appointments = appointments;
        this.em = em;
        this.jdbc = jdbc;
        this.events = events;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- outbox (appointment transaction)

    /** Confirmation, plus the reminder when the appointment starts more than 24 h from now. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueueBooked(Appointment a) {
        Instant now = clock.instant();
        em.persist(Notification.immediate(NotificationType.APPOINTMENT_BOOKED, a.getId(), a.getPatientId(),
                a.getStartAt(), a.getDoctorId(), now));
        reminderIfFarEnough(a, now);
        events.publishEvent(new NotificationsEnqueuedEvent());
    }

    /** Cancellation e-mail; the pending reminder is cancelled. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueueCancelled(Appointment a) {
        Instant now = clock.instant();
        cancelActiveReminders(a.getId(), now);
        em.persist(Notification.immediate(NotificationType.APPOINTMENT_CANCELLED, a.getId(), a.getPatientId(),
                a.getStartAt(), a.getDoctorId(), now));
        events.publishEvent(new NotificationsEnqueuedEvent());
    }

    /** Reschedule e-mail; the old reminder is cancelled and a new one planned for the new start. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueueRescheduled(Appointment a, UUID previousDoctorId, Instant previousStartAt) {
        Instant now = clock.instant();
        cancelActiveReminders(a.getId(), now);
        em.persist(Notification.rescheduled(a.getId(), a.getPatientId(), a.getStartAt(), a.getDoctorId(),
                previousDoctorId, previousStartAt, now));
        reminderIfFarEnough(a, now);
        events.publishEvent(new NotificationsEnqueuedEvent());
    }

    /**
     * Any other change that makes the reminder pointless (e.g. TERMINE, ABSENT) needs nothing here: the dispatcher's
     * strict check skips it. Cancelling covers SENDING rows too; a reminder being sent under the appointment share lock
     * has already finished (this transaction holds the appointment row lock, so it waited for it).
     */
    private void cancelActiveReminders(UUID appointmentId, Instant now) {
        jdbc.update("""
                UPDATE notification SET status = 'CANCELLED', locked_until = NULL, updated_at = ?
                 WHERE appointment_id = ? AND type = 'APPOINTMENT_REMINDER' AND status IN ('PENDING', 'SENDING')
                """, Timestamp.from(now), appointmentId);
    }

    private void reminderIfFarEnough(Appointment a, Instant now) {
        if (Duration.between(now, a.getStartAt()).compareTo(NotificationProperties.REMINDER_LEAD) > 0) {
            em.persist(Notification.reminder(a.getId(), a.getPatientId(), a.getStartAt(), a.getDoctorId(),
                    a.getStartAt().minus(NotificationProperties.REMINDER_LEAD), now));
        }
    }

    // ---------------------------------------------------------------- staff views

    /** Notifications of one appointment: secretaries any, doctors their own appointments (404 otherwise). */
    @Transactional(readOnly = true)
    public List<NotificationView> forAppointment(UUID appointmentId) {
        AuthenticatedUser caller = CurrentUser.require();
        Appointment appointment = appointments.findById(appointmentId)
                .orElseThrow(() -> ApiException.notFound("Appointment"));
        if (caller.role() == Role.DOCTOR && !appointment.getDoctorId().equals(caller.id())) {
            throw ApiException.notFound("Appointment");
        }
        return notifications.findByAppointmentIdOrderByCreatedAtAscIdAsc(appointmentId).stream()
                .map(NotificationService::view).toList();
    }

    /** Secretary list, newest first, optionally by status and creation period. */
    @Transactional(readOnly = true)
    public Page<NotificationListItem> search(NotificationStatus status, Instant from, Instant to, int page,
                                             int size) {
        StringBuilder where = new StringBuilder(" WHERE TRUE");
        List<Object> args = new ArrayList<>();
        if (status != null) {
            where.append(" AND n.status = ?");
            args.add(status.name());
        }
        if (from != null) {
            where.append(" AND n.created_at >= ?");
            args.add(Timestamp.from(from));
        }
        if (to != null) {
            where.append(" AND n.created_at < ?");
            args.add(Timestamp.from(to));
        }
        long total = jdbc.queryForObject("SELECT count(*) FROM notification n" + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(size);
        pageArgs.add((long) page * size);
        List<NotificationListItem> rows = jdbc.query("""
                        SELECT n.id, n.type, n.status, n.attempts, n.scheduled_for, n.sent_at, n.last_error,
                               n.skip_reason, n.resend_of, n.created_at, n.appointment_id, a.start_at,
                               p.id AS patient_id, p.file_number, p.first_name, p.last_name
                          FROM notification n
                          JOIN appointment a ON a.id = n.appointment_id
                          JOIN patient p ON p.id = n.patient_id
                        """ + where + " ORDER BY n.created_at DESC, n.id DESC LIMIT ? OFFSET ?",
                (rs, i) -> new NotificationListItem(rs.getObject("id", UUID.class),
                        NotificationType.valueOf(rs.getString("type")),
                        NotificationStatus.valueOf(rs.getString("status")), rs.getInt("attempts"),
                        instant(rs.getTimestamp("scheduled_for")), instant(rs.getTimestamp("sent_at")),
                        rs.getString("last_error"),
                        rs.getString("skip_reason") == null ? null : SkipReason.valueOf(rs.getString("skip_reason")),
                        rs.getObject("resend_of", UUID.class), instant(rs.getTimestamp("created_at")),
                        rs.getObject("appointment_id", UUID.class), instant(rs.getTimestamp("start_at")),
                        new PatientRef(rs.getObject("patient_id", UUID.class), rs.getString("file_number"),
                                rs.getString("first_name"), rs.getString("last_name"))),
                pageArgs.toArray());
        return new PageImpl<>(rows, PageRequest.of(page, size), total);
    }

    // ---------------------------------------------------------------- manual resend (secretary)

    public record ResendResult(NotificationView notification, boolean created) {
    }

    /**
     * New delivery of a FAILED notification, idempotent: the failed row is locked, and if it already has a resend
     * (repeated request, double click) that resend is returned instead of creating another one. The unique index on
     * {@code resend_of} enforces "at most one resend" in the database too. The failed row is never modified.
     */
    @Transactional
    public ResendResult resend(UUID id) {
        Notification failed = notifications.findByIdForUpdate(id)
                .orElseThrow(() -> ApiException.notFound("Notification"));
        var existing = notifications.findByResendOf(failed.getId());
        if (existing.isPresent()) {
            return new ResendResult(view(existing.get()), false);
        }
        if (failed.getStatus() != NotificationStatus.FAILED) {
            throw notResendable("Only failed notifications can be sent again.");
        }
        Instant now = clock.instant();
        Appointment appointment = appointments.findById(failed.getAppointmentId()).orElseThrow();
        String stale = staleReason(failed, appointment, now);
        if (stale != null) {
            throw notResendable(stale);
        }
        Notification resend = Notification.resendOf(failed, CurrentUser.require().id(), now);
        em.persist(resend);
        em.flush();
        events.publishEvent(new NotificationsEnqueuedEvent());
        return new ResendResult(view(resend), true);
    }

    /**
     * Why the e-mail would no longer tell the truth, or null if it still does. "Same details" = the start time and the
     * doctor recorded with the notification, i.e. what the e-mail says.
     * <ul>
     *   <li>Confirmation and rescheduling: still CONFIRME, same start, same doctor.</li>
     *   <li>Cancellation: still ANNULE.</li>
     *   <li>Reminder: still CONFIRME, same start, and more than 2 hours away (reminder timing rule).</li>
     * </ul>
     */
    static String staleReason(Notification n, Appointment a, Instant now) {
        boolean sameDetails = a.getStartAt().equals(n.getAppointmentStartAt())
                && a.getDoctorId().equals(n.getAppointmentDoctorId());
        return switch (n.getType()) {
            case APPOINTMENT_BOOKED, APPOINTMENT_RESCHEDULED ->
                    a.getStatus() == AppointmentStatus.CONFIRME && sameDetails ? null
                            : "This e-mail is out of date: the appointment is no longer confirmed with this date, time "
                            + "and doctor.";
            case APPOINTMENT_CANCELLED -> a.getStatus() == AppointmentStatus.ANNULE ? null
                    : "This e-mail is out of date: the appointment is no longer cancelled.";
            case APPOINTMENT_REMINDER -> a.getStatus() == AppointmentStatus.CONFIRME
                    && a.getStartAt().equals(n.getAppointmentStartAt())
                    && Duration.between(now, a.getStartAt()).compareTo(NotificationProperties.REMINDER_LATE_LIMIT) > 0
                    ? null : "This reminder is no longer relevant: the appointment changed or starts within 2 hours.";
        };
    }

    private static ApiException notResendable(String message) {
        return new ApiException(HttpStatus.CONFLICT, ErrorCode.NOTIFICATION_NOT_RESENDABLE, message);
    }

    static NotificationView view(Notification n) {
        return new NotificationView(n.getId(), n.getType(), n.getStatus(), n.getAttempts(), n.getScheduledFor(),
                n.getSentAt(), n.getLastError(), n.getSkipReason(), n.getResendOf(), n.getCreatedAt());
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
