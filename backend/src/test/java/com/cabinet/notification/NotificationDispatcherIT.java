package com.cabinet.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.cabinet.patient.domain.Patient;
import com.cabinet.support.NotificationTestSupport;
import com.cabinet.user.domain.UserAccount;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** Delivery, retries, leases and concurrency (approved plan §4). */
class NotificationDispatcherIT extends NotificationTestSupport {

    private static final String BOOKED = "APPOINTMENT_BOOKED";

    private static int attempts(Map<String, Object> row) {
        return ((Number) row.get("attempts")).intValue();
    }

    private Map<String, Object> awaitAttempts(String appointmentId, String type, int attempts) {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        Map<String, Object> current = row(appointmentId, type);
        while (System.nanoTime() < deadline) {
            current = row(appointmentId, type);
            if (attempts(current) == attempts && !"SENDING".equals(current.get("status"))) {
                return current;
            }
            sleep(20);
        }
        throw new AssertionError("Still " + current);
    }

    @Test
    void threeAttemptsAtPlus5And30MinutesThenFailed() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount patient = linkedPatient();
        mail.setFailing(true);
        String id = bookAsSecretary(doctor, profileOf(patient), at(3, "09:00"));

        Map<String, Object> first = awaitAttempts(id, BOOKED, 1);
        assertThat(first).containsEntry("status", "PENDING").containsEntry("last_error", "IllegalStateException");
        Instant firstRetry = ((Timestamp) first.get("next_attempt_at")).toInstant();
        assertThat(Duration.between(((Timestamp) first.get("updated_at")).toInstant(), firstRetry))
                .isEqualTo(Duration.ofMinutes(5));

        clock.advance(Duration.ofMinutes(4));
        drain();
        assertThat(attempts(row(id, BOOKED))).as("not due yet").isEqualTo(1);

        moveClockTo(firstRetry.plusSeconds(1));
        drain();
        Map<String, Object> second = row(id, BOOKED);
        assertThat(second).containsEntry("status", "PENDING");
        assertThat(attempts(second)).isEqualTo(2);
        Instant secondRetry = ((Timestamp) second.get("next_attempt_at")).toInstant();
        assertThat(Duration.between(((Timestamp) second.get("updated_at")).toInstant(), secondRetry))
                .isEqualTo(Duration.ofMinutes(30));

        moveClockTo(secondRetry.plusSeconds(1));
        drain();
        Map<String, Object> failed = row(id, BOOKED);
        assertThat(failed).containsEntry("status", "FAILED").containsEntry("last_error", "IllegalStateException");
        assertThat(attempts(failed)).isEqualTo(3);

        mail.setFailing(false);
        clock.advance(Duration.ofHours(2));
        drain();
        assertThat(attempts(row(id, BOOKED))).as("never a fourth automatic attempt").isEqualTo(3);
        assertThat(mail.sentTo(patient.getEmail())).isEmpty();
    }

    @Test
    void aRetryUsesTheAddressCurrentAtThatTime() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount patient = linkedPatient();
        mail.setFailing(true);
        String id = bookAsSecretary(doctor, profileOf(patient), at(3, "09:00"));
        Map<String, Object> first = awaitAttempts(id, BOOKED, 1);

        Patient profile = profileOf(patient);
        String corrected = uniqueEmail("corrected");
        profile.setEmail(corrected);
        patientRepository.saveAndFlush(profile);
        mail.setFailing(false);
        moveClockTo(((Timestamp) first.get("next_attempt_at")).toInstant().plusSeconds(1));
        drain();

        assertThat(row(id, BOOKED)).containsEntry("status", "SENT");
        assertThat(mail.sentTo(corrected)).hasSize(1);
        assertThat(mail.sentTo(patient.getEmail())).isEmpty();
    }

    @Test
    void patientsWithoutAnAddressAreSkipped() throws Exception {
        String id = bookAsSecretary(workingDoctor(), patientProfile(), at(3, "09:00"));
        assertThat(awaitStatus(id, BOOKED, "SKIPPED")).containsEntry("skip_reason", "NO_RECIPIENT");
    }

    @Test
    void anInterruptedSendIsRetriedAfterItsLeaseAndNeverBeyondThreeAttempts() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount patient = linkedPatient();
        Instant start = at(3, "09:00");
        String retried = bookAsSecretary(doctor, profileOf(patient), start);
        String exhausted = bookAsSecretary(doctor, profileOf(patient), at(3, "10:00"));
        awaitStatus(retried, BOOKED, "SENT");
        awaitStatus(exhausted, BOOKED, "SENT");
        moveClockTo(start.minus(Duration.ofHours(23)));

        // as if the server stopped while sending: SENDING with an expired lease
        String crash = "update notification set status = 'SENDING', attempts = ?, locked_until = ? "
                + "where appointment_id = ?::uuid and type = 'APPOINTMENT_REMINDER'";
        Timestamp expired = Timestamp.from(clock.instant().minusSeconds(1));
        jdbc.update(crash, 1, expired, retried);
        jdbc.update(crash, 3, expired, exhausted);
        drain();

        Map<String, Object> again = row(retried, "APPOINTMENT_REMINDER");
        assertThat(again).containsEntry("status", "SENT");
        assertThat(attempts(again)).isEqualTo(2);
        assertThat(row(exhausted, "APPOINTMENT_REMINDER")).containsEntry("status", "FAILED")
                .containsEntry("last_error", "INTERRUPTED");
    }

    @Test
    void twoDispatchersNeverDeliverTheSameRow() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount patient = linkedPatient();
        Patient profile = profileOf(patient);
        String id = bookAsSecretary(doctor, profile, at(3, "09:00"));
        awaitStatus(id, BOOKED, "SENT");
        Instant start = ((Timestamp) jdbc.queryForObject("select start_at from appointment where id = ?::uuid",
                Timestamp.class, id)).toInstant();
        Timestamp now = Timestamp.from(clock.instant());
        for (int i = 0; i < 12; i++) {
            jdbc.update("insert into notification (id, type, appointment_id, patient_id, status, scheduled_for, "
                            + "next_attempt_at, appointment_start_at, appointment_doctor_id, created_at, updated_at) values "
                            + "(?, 'APPOINTMENT_BOOKED', ?::uuid, ?, 'PENDING', ?, ?, ?, ?, ?, ?)",
                    UUID.randomUUID(), id, profile.getId(), now, now, Timestamp.from(start), doctor.getId(), now, now);
        }
        mail.setDelay(Duration.ofMillis(50), patient.getEmail());

        // Own threads: on Java 25 with 2 CPUs the shared async pool has one thread, and the drains would not overlap.
        CompletableFuture<Void> a = CompletableFuture.runAsync(this::drain, Thread::startVirtualThread);
        CompletableFuture<Void> b = CompletableFuture.runAsync(this::drain, Thread::startVirtualThread);
        CompletableFuture.allOf(a, b).get(30, TimeUnit.SECONDS);

        assertThat(jdbc.queryForObject("select count(*) from notification where appointment_id = ?::uuid "
                + "and type = 'APPOINTMENT_BOOKED' and status = 'SENT' and attempts = 1", Long.class, id))
                .isEqualTo(13);
        assertThat(mail.sentTo(patient.getEmail())).hasSize(13);
    }
}
