package com.cabinet.notification.service;

import com.cabinet.common.mail.EmailSender;
import com.cabinet.notification.domain.NotificationEnums.NotificationType;
import com.cabinet.notification.domain.NotificationEnums.SkipReason;
import com.cabinet.patient.domain.Patient;
import com.cabinet.patient.domain.PatientRepository;
import com.cabinet.scheduling.api.AppointmentViews;
import com.cabinet.scheduling.api.AppointmentViews.DoctorRef;
import com.cabinet.settings.service.SettingsService;
import com.cabinet.user.domain.UserAccount;
import com.cabinet.user.domain.UserAccountRepository;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Delivers due notifications (approved plan §4–§5).
 *
 * <ol>
 *   <li>Claim: one short transaction, {@code FOR UPDATE SKIP LOCKED}, sets {@code SENDING}, counts the attempt and
 *       sets a 5-minute lease. Several dispatchers (threads or instances) never claim the same row.</li>
 *   <li>Confirmation, cancellation, reschedule: the recipient is read in a short read-only transaction, the e-mail is
 *       sent with no transaction open, and a second short transaction records the result.</li>
 *   <li>Reminder: one transaction locks the appointment row {@code FOR SHARE}, checks it is still CONFIRME with the
 *       planned start and more than 2 hours away, and sends while holding the lock. A cancellation or reschedule
 *       (which locks the appointment FOR UPDATE) waits until then, so a reminder is never sent after it.</li>
 * </ol>
 * Result updates are conditional on {@code status = 'SENDING'}. The recipient address is read at each attempt, used
 * for that send only, and never stored or logged.
 */
@Component
public class NotificationDispatcher {

    private static final Logger log = LoggerFactory.getLogger(NotificationDispatcher.class);

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final TransactionTemplate readOnlyTx;
    private final PatientRepository patients;
    private final UserAccountRepository users;
    private final AppointmentViews views;
    private final SettingsService settings;
    private final AppointmentEmailComposer composer;
    private final EmailSender sender;
    private final NotificationProperties props;
    private final Clock clock;

    public NotificationDispatcher(JdbcTemplate jdbc, TransactionTemplate tx, PatientRepository patients,
                                  UserAccountRepository users, AppointmentViews views, SettingsService settings,
                                  AppointmentEmailComposer composer, EmailSender sender, NotificationProperties props,
                                  Clock clock) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.readOnlyTx = new TransactionTemplate(tx.getTransactionManager());
        this.readOnlyTx.setReadOnly(true);
        this.patients = patients;
        this.users = users;
        this.views = views;
        this.settings = settings;
        this.composer = composer;
        this.sender = sender;
        this.props = props;
        this.clock = clock;
    }

    /** A claimed row: everything needed to deliver it (no address, no body). */
    record Claimed(UUID id, NotificationType type, UUID appointmentId, UUID patientId, Instant appointmentStartAt,
                   UUID appointmentDoctorId, UUID previousDoctorId, Instant previousStartAt, int attempts) {
    }

    /** Runs one dispatch pass, never throwing (scheduler and wake-up entry point). */
    public void dispatchDueSafely() {
        try {
            dispatchDue();
        } catch (RuntimeException e) {
            log.error("Notification dispatch failed: {}", e.getClass().getSimpleName(), e);
        }
    }

    /** Claims and delivers the due rows; returns how many were claimed. */
    public int dispatchDue() {
        if (!props.enabled()) {
            return 0;
        }
        failInterruptedLastAttempts();
        List<Claimed> claimed = claim();
        for (Claimed c : claimed) {
            try {
                if (c.type().isReminder()) {
                    deliverReminder(c);
                } else {
                    deliverImmediate(c);
                }
            } catch (RuntimeException e) {
                // database problem while recording: the lease expires and the row is retried (or failed) later
                log.error("Notification {} could not be processed: {}", c.id(), e.getClass().getSimpleName());
            }
        }
        return claimed.size();
    }

    // ---------------------------------------------------------------- claim

    /** Third attempt interrupted (server stopped while SENDING, lease expired): no fourth automatic attempt. */
    private void failInterruptedLastAttempts() {
        Instant now = clock.instant();
        List<UUID> failed = tx.execute(status -> jdbc.query("""
                        UPDATE notification SET status = 'FAILED', last_error = 'INTERRUPTED', locked_until = NULL,
                               updated_at = ?
                         WHERE status = 'SENDING' AND locked_until <= ? AND attempts >= ?
                        RETURNING id
                        """, (rs, i) -> rs.getObject(1, UUID.class), Timestamp.from(now), Timestamp.from(now),
                NotificationProperties.MAX_ATTEMPTS));
        failed.forEach(id -> log.warn("Notification {} failed: last attempt interrupted", id));
    }

    private List<Claimed> claim() {
        Instant now = clock.instant();
        return tx.execute(status -> jdbc.query("""
                        UPDATE notification n
                           SET status = 'SENDING', attempts = n.attempts + 1, locked_until = ?, updated_at = ?
                         WHERE n.id IN (SELECT id FROM notification
                                         WHERE (status = 'PENDING' AND next_attempt_at <= ?)
                                            OR (status = 'SENDING' AND locked_until <= ? AND attempts < ?)
                                         ORDER BY next_attempt_at, id
                                         LIMIT ? FOR UPDATE SKIP LOCKED)
                        RETURNING n.id, n.type, n.appointment_id, n.patient_id, n.appointment_start_at,
                                  n.appointment_doctor_id, n.previous_doctor_id, n.previous_start_at, n.attempts
                        """,
                (rs, i) -> new Claimed(rs.getObject("id", UUID.class), NotificationType.valueOf(rs.getString("type")),
                        rs.getObject("appointment_id", UUID.class), rs.getObject("patient_id", UUID.class),
                        rs.getTimestamp("appointment_start_at").toInstant(),
                        rs.getObject("appointment_doctor_id", UUID.class),
                        rs.getObject("previous_doctor_id", UUID.class),
                        rs.getTimestamp("previous_start_at") == null ? null
                                : rs.getTimestamp("previous_start_at").toInstant(),
                        rs.getInt("attempts")),
                Timestamp.from(now.plus(NotificationProperties.LEASE)), Timestamp.from(now), Timestamp.from(now),
                Timestamp.from(now), NotificationProperties.MAX_ATTEMPTS, props.batchSize()));
    }

    // ---------------------------------------------------------------- delivery

    private void deliverImmediate(Claimed c) {
        AppointmentEmailComposer.Details details = readOnlyTx.execute(status -> details(c));
        if (details == null) {
            tx.executeWithoutResult(status -> skip(c, SkipReason.NO_RECIPIENT));
            return;
        }
        RuntimeException failure = send(c, details);   // no transaction open here
        tx.executeWithoutResult(status -> record(c, failure));
    }

    private void deliverReminder(Claimed c) {
        tx.executeWithoutResult(status -> {
            List<Map<String, Object>> appointment = jdbc.queryForList(
                    "SELECT status, start_at FROM appointment WHERE id = ? FOR SHARE", c.appointmentId());
            String current = jdbc.queryForObject("SELECT status FROM notification WHERE id = ?", String.class,
                    c.id());
            if (!"SENDING".equals(current)) {
                return;   // cancelled meanwhile (cancellation or reschedule committed before our lock)
            }
            Instant start = appointment.isEmpty() ? null
                    : ((Timestamp) appointment.getFirst().get("start_at")).toInstant();
            if (appointment.isEmpty() || !"CONFIRME".equals(appointment.getFirst().get("status"))
                    || !c.appointmentStartAt().equals(start)) {
                skip(c, SkipReason.APPOINTMENT_CHANGED);
                return;
            }
            if (Duration.between(clock.instant(), start).compareTo(NotificationProperties.REMINDER_LATE_LIMIT) <= 0) {
                skip(c, SkipReason.TOO_LATE);
                return;
            }
            AppointmentEmailComposer.Details details = details(c);
            if (details == null) {
                skip(c, SkipReason.NO_RECIPIENT);
                return;
            }
            record(c, send(c, details));   // sent while holding the appointment share lock
        });
    }

    private RuntimeException send(Claimed c, AppointmentEmailComposer.Details details) {
        try {
            sender.send(composer.compose(c.type(), details));
            return null;
        } catch (RuntimeException e) {
            return e;
        }
    }

    /** Recipient resolved now (profile e-mail, else linked account e-mail); null if none. Never stored. */
    private AppointmentEmailComposer.Details details(Claimed c) {
        Patient patient = patients.findById(c.patientId()).orElseThrow();
        String to = patient.getEmail();
        if (to == null && patient.getUserId() != null) {
            to = users.findById(patient.getUserId()).map(UserAccount::getEmail).orElse(null);
        }
        if (to == null || to.isBlank()) {
            return null;
        }
        UUID doctorId = c.appointmentDoctorId();   // what the notification records (checked by a manual resend)
        Set<UUID> doctorIds = new HashSet<>();
        doctorIds.add(doctorId);
        if (c.previousDoctorId() != null) {
            doctorIds.add(c.previousDoctorId());
        }
        Map<UUID, DoctorRef> doctors = views.doctors(doctorIds);
        return new AppointmentEmailComposer.Details(to, patient.getFirstName(), name(doctors.get(doctorId)),
                c.appointmentStartAt(), c.previousDoctorId() == null ? null : name(doctors.get(c.previousDoctorId())),
                c.previousStartAt(), settings.get());
    }

    private static String name(DoctorRef doctor) {
        return doctor == null ? "votre médecin" : "le Dr " + doctor.firstName() + " " + doctor.lastName();
    }

    // ---------------------------------------------------------------- results (conditional on SENDING)

    private void record(Claimed c, RuntimeException failure) {
        Instant now = clock.instant();
        if (failure == null) {
            jdbc.update("""
                    UPDATE notification SET status = 'SENT', sent_at = ?, locked_until = NULL, last_error = NULL,
                           updated_at = ?
                     WHERE id = ? AND status = 'SENDING'
                    """, Timestamp.from(now), Timestamp.from(now), c.id());
            return;
        }
        String error = truncate(failure.getClass().getSimpleName());
        if (c.attempts() >= NotificationProperties.MAX_ATTEMPTS) {
            jdbc.update("""
                    UPDATE notification SET status = 'FAILED', last_error = ?, locked_until = NULL, updated_at = ?
                     WHERE id = ? AND status = 'SENDING'
                    """, error, Timestamp.from(now), c.id());
            log.warn("Notification {} ({}) for appointment {} failed after {} attempts: {}", c.id(), c.type(),
                    c.appointmentId(), c.attempts(), error);
        } else {
            Duration delay = c.attempts() == 1 ? NotificationProperties.FIRST_RETRY_DELAY
                    : NotificationProperties.SECOND_RETRY_DELAY;
            jdbc.update("""
                    UPDATE notification SET status = 'PENDING', next_attempt_at = ?, last_error = ?,
                           locked_until = NULL, updated_at = ?
                     WHERE id = ? AND status = 'SENDING'
                    """, Timestamp.from(now.plus(delay)), error, Timestamp.from(now), c.id());
            log.info("Notification {} ({}) attempt {} failed: {}; retry in {} min", c.id(), c.type(), c.attempts(),
                    error, delay.toMinutes());
        }
    }

    private void skip(Claimed c, SkipReason reason) {
        jdbc.update("""
                UPDATE notification SET status = 'SKIPPED', skip_reason = ?, locked_until = NULL, updated_at = ?
                 WHERE id = ? AND status = 'SENDING'
                """, reason.name(), Timestamp.from(clock.instant()), c.id());
        log.debug("Notification {} ({}) skipped: {}", c.id(), c.type(), reason);
    }

    private static String truncate(String s) {
        return s.length() <= 100 ? s : s.substring(0, 100);
    }
}
