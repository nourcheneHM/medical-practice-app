package com.cabinet.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.mail.EmailMessage;
import com.cabinet.common.security.Role;
import com.cabinet.support.NotificationTestSupport;
import com.cabinet.user.domain.UserAccount;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** Reminders (approved plan §5): sent once at start − 24 h, never stale, never too late. */
class ReminderIT extends NotificationTestSupport {

    private static final String REMINDER = "APPOINTMENT_REMINDER";

    private List<String> subjects(UserAccount patient) {
        return mail.sentTo(patient.getEmail()).stream().map(EmailMessage::subject).toList();
    }

    @Test
    void sentAt24HoursBeforeAndNotEarlier() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount patient = linkedPatient();
        Instant start = at(3, "09:00");
        String id = bookAsSecretary(doctor, profileOf(patient), start);
        awaitStatus(id, "APPOINTMENT_BOOKED", "SENT");

        moveClockTo(start.minus(Duration.ofHours(24)).minusSeconds(60));
        drain();
        assertThat(row(id, REMINDER).get("status")).isEqualTo("PENDING");

        moveClockTo(start.minus(Duration.ofHours(24)).plusSeconds(60));
        drain();
        assertThat(row(id, REMINDER).get("status")).isEqualTo("SENT");
        EmailMessage reminder = mail.awaitNth(patient.getEmail(), 2);
        assertThat(reminder.subject()).isEqualTo("Rappel de votre rendez-vous");
        assertThat(reminder.body()).contains("demain", "appeler le cabinet");

        drain();
        assertThat(mail.countAfterSettling(patient.getEmail())).as("sent once").isEqualTo(2);
    }

    @Test
    void appointmentChangedOutsideTheNormalFlowsIsNeverReminded() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount patient = linkedPatient();
        Instant start = at(3, "09:00");
        String id = bookAsSecretary(doctor, profileOf(patient), start);
        awaitStatus(id, "APPOINTMENT_BOOKED", "SENT");
        // the start changes without going through the reschedule flow: the reminder row is still PENDING
        jdbc.update("update appointment set start_at = start_at + interval '1 hour', end_at = end_at + interval "
                + "'1 hour' where id = ?::uuid", id);

        moveClockTo(start.minus(Duration.ofHours(23)));
        drain();
        assertThat(row(id, REMINDER)).containsEntry("status", "SKIPPED")
                .containsEntry("skip_reason", "APPOINTMENT_CHANGED");
        assertThat(subjects(patient)).containsExactly("Confirmation de votre rendez-vous");
    }

    @Test
    void lateRemindersAreSentUntilTwoHoursBeforeThenSkipped() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount early = linkedPatient();
        UserAccount late = linkedPatient();
        String stillUseful = bookAsSecretary(doctor, profileOf(early), at(3, "15:00"));
        String tooLate = bookAsSecretary(doctor, profileOf(late), at(3, "11:00"));
        awaitStatus(stillUseful, "APPOINTMENT_BOOKED", "SENT");
        awaitStatus(tooLate, "APPOINTMENT_BOOKED", "SENT");

        // the server was "down" until 09:30 on the day: 5 h 30 before one, 1 h 30 before the other
        moveClockTo(at(3, "09:30"));
        drain();
        assertThat(row(stillUseful, REMINDER).get("status")).isEqualTo("SENT");
        assertThat(row(tooLate, REMINDER)).containsEntry("status", "SKIPPED").containsEntry("skip_reason", "TOO_LATE");
        assertThat(subjects(late)).containsExactly("Confirmation de votre rendez-vous");
    }

    @Test
    void cancellationNeverLetsAStaleReminderOut() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount patient = linkedPatient();
        Instant start = at(3, "09:00");
        String id = bookAsSecretary(doctor, profileOf(patient), start);
        awaitStatus(id, "APPOINTMENT_BOOKED", "SENT");
        String secretary = bearer(activeUser(Role.SECRETARY));

        // cancelled before the reminder is due: nothing is ever sent
        setStatus(secretary, id, "ANNULE").andExpect(status().isOk());
        moveClockTo(start.minus(Duration.ofHours(20)));
        drain();
        assertThat(row(id, REMINDER).get("status")).isEqualTo("CANCELLED");
        awaitStatus(id, "APPOINTMENT_CANCELLED", "SENT");
        assertThat(subjects(patient)).doesNotContain("Rappel de votre rendez-vous");
    }

    @Test
    void cancellationArrivingWhileTheReminderIsBeingSentWaitsForIt() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount patient = linkedPatient();
        Instant start = at(3, "09:00");
        String id = bookAsSecretary(doctor, profileOf(patient), start);
        awaitStatus(id, "APPOINTMENT_BOOKED", "SENT");
        String secretary = bearer(activeUser(Role.SECRETARY));

        moveClockTo(start.minus(Duration.ofHours(20)));
        mail.setDelay(Duration.ofMillis(1500), patient.getEmail());   // slow SMTP for this patient only
        // Own thread: on Java 25 with 2 CPUs the shared async pool has one thread, which another task may hold.
        CompletableFuture<Void> sending = CompletableFuture.runAsync(this::drain, Thread::startVirtualThread);
        mail.awaitInFlight(patient.getEmail());   // the dispatcher holds the appointment share lock, "talking to SMTP"

        long t0 = System.nanoTime();
        setStatus(secretary, id, "ANNULE").andExpect(status().isOk());
        long waitedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
        sending.get(10, TimeUnit.SECONDS);
        mail.setDelay(Duration.ZERO);

        assertThat(waitedMs).as("the cancellation waited for the reminder in progress").isGreaterThan(500);
        assertThat(row(id, REMINDER).get("status")).isEqualTo("SENT");
        awaitStatus(id, "APPOINTMENT_CANCELLED", "SENT");
        mail.awaitNth(patient.getEmail(), 3);
        // the reminder (valid when sent) precedes the cancellation; nothing is sent after the cancellation
        assertThat(subjects(patient)).containsExactly("Confirmation de votre rendez-vous",
                "Rappel de votre rendez-vous", "Annulation de votre rendez-vous");
    }

    @Test
    void rescheduleReplacesTheReminderWithOneForTheNewTime() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount patient = linkedPatient();
        String id = bookAsSecretary(doctor, profileOf(patient), at(3, "09:00"));
        awaitStatus(id, "APPOINTMENT_BOOKED", "SENT");
        reschedule(bearer(activeUser(Role.SECRETARY)), id, at(4, "10:00"), null).andExpect(status().isOk());
        awaitStatus(id, "APPOINTMENT_RESCHEDULED", "SENT");

        moveClockTo(at(3, "08:00"));   // the old reminder time (and later): nothing for the old start
        drain();
        assertThat(subjects(patient)).doesNotContain("Rappel de votre rendez-vous");
        moveClockTo(at(3, "10:30"));
        drain();
        assertThat(row(id, REMINDER).get("status")).isEqualTo("SENT");
        assertThat(mail.awaitNth(patient.getEmail(), 3).body()).contains("10h00");
    }
}
