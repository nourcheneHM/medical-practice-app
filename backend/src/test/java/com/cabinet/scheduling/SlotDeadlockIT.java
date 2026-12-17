package com.cabinet.scheduling;

import static org.assertj.core.api.Assertions.assertThat;

import com.cabinet.common.security.Role;
import com.cabinet.patient.domain.Patient;
import com.cabinet.support.SchedulingTestSupport;
import com.cabinet.user.domain.UserAccount;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/**
 * A real PostgreSQL deadlock between a booking (or reschedule) and a concurrent transaction writing overlapping
 * appointments, reproduced deterministically. The exclusion constraints are checked index by index (doctor, then
 * patient), so:
 * <ol>
 *   <li>T1 inserts (doctor E, patient P, slot S) and keeps its transaction open;</li>
 *   <li>the request R writes (doctor D, patient P, slot S): its doctor index entry is in place, then it waits for T1
 *       on the patient constraint;</li>
 *   <li>T1 inserts (doctor D, patient Q, slot S): it waits for R on the doctor constraint — a cycle. PostgreSQL aborts
 *       R (it has waited longer; deadlock_timeout 1 s);</li>
 *   <li>R is run once more (whole transaction) and waits for T1 on the doctor constraint; T1 commits; R ends with the
 *       normal 409 SLOT_CONFLICT instead of a 500.</li>
 * </ol>
 */
class SlotDeadlockIT extends SchedulingTestSupport {

    private long deadlocks() {
        return jdbc.queryForObject("select deadlocks from pg_stat_database where datname = current_database()",
                Long.class);
    }

    /** Waits until a session of this database is waiting for a lock (the request R), unless R already finished. */
    private void awaitSomeoneWaitingForALock(CompletableFuture<MvcResult> r) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < deadline) {
            if (r.isDone()) {
                MvcResult done = r.get();
                throw new AssertionError("The request ended before the scenario completed: "
                        + done.getResponse().getStatus() + " " + done.getResponse().getContentAsString());
            }
            Long waiting = jdbc.queryForObject("select count(*) from pg_stat_activity where datname = "
                    + "current_database() and wait_event_type = 'Lock' and state = 'active'", Long.class);
            if (waiting > 0) {
                return;
            }
            sleep(20);
        }
        throw new AssertionError("No session ended up waiting for a lock");
    }

    private static void insert(Connection t1, UUID doctorId, UUID patientId, Instant start) throws SQLException {
        try (PreparedStatement ps = t1.prepareStatement("insert into appointment (doctor_id, patient_id, start_at, "
                + "end_at, status, created_at, updated_at) values (?, ?, ?, ?, 'CONFIRME', now(), now())")) {
            ps.setObject(1, doctorId);
            ps.setObject(2, patientId);
            ps.setTimestamp(3, Timestamp.from(start));
            ps.setTimestamp(4, Timestamp.from(start.plus(Duration.ofMinutes(30))));
            ps.executeUpdate();
        }
    }

    /** Runs the scenario around the request and returns its result. */
    private MvcResult deadlockAround(UserAccount doctor, Patient patient, Instant slot, Supplier<MvcResult> request)
            throws Exception {
        UserAccount otherDoctor = workingDoctor();
        Patient otherPatient = patientProfile();
        long deadlocksBefore = deadlocks();
        try (Connection t1 = connectAs(APP)) {
            t1.setAutoCommit(false);
            insert(t1, otherDoctor.getId(), patient.getId(), slot);                 // 1
            // Own thread: on Java 25 with 2 CPUs the shared async pool has one thread, which another task may hold.
            CompletableFuture<MvcResult> r = CompletableFuture.supplyAsync(request, Thread::startVirtualThread);  // 2
            awaitSomeoneWaitingForALock(r);
            insert(t1, doctor.getId(), otherPatient.getId(), slot);                 // 3: returns once R is aborted
            awaitSomeoneWaitingForALock(r);                                          // 4: R's retry waits for T1
            t1.commit();
            MvcResult result = r.get(20, TimeUnit.SECONDS);

            long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (deadlocks() == deadlocksBefore && System.nanoTime() < deadline) {
                sleep(50);   // statistics are published asynchronously
            }
            assertThat(deadlocks()).as("PostgreSQL really detected a deadlock").isGreaterThan(deadlocksBefore);
            return result;
        }
    }

    private MvcResult unchecked(CheckedSupplier<MvcResult> call) {
        try {
            return call.get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private interface CheckedSupplier<T> {
        T get() throws Exception;
    }

    @Test
    void aBookingAbortedAsDeadlockVictimIsRetriedAndEndsWithSlotConflict() throws Exception {
        UserAccount doctor = workingDoctor();
        Patient patient = patientProfile();
        Instant slot = at(3, "09:00");
        String secretary = bearer(activeUser(Role.SECRETARY));

        MvcResult result = deadlockAround(doctor, patient, slot,
                () -> unchecked(() -> book(secretary, doctor.getId(), patient.getId(), slot).andReturn()));

        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        assertThat((String) read(result, "$.code")).isEqualTo("SLOT_CONFLICT");
        // nothing of the rolled-back attempt remains: no appointment of this doctor/patient, no outbox row
        assertThat(jdbc.queryForObject("select count(*) from appointment where doctor_id = ? and patient_id = ?",
                Long.class, doctor.getId(), patient.getId())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from notification where patient_id = ?", Long.class,
                patient.getId())).isZero();
    }

    @Test
    void aRescheduleAbortedAsDeadlockVictimIsRetriedAndEndsWithSlotConflict() throws Exception {
        UserAccount doctor = workingDoctor();
        Patient patient = patientProfile();
        String secretary = bearer(activeUser(Role.SECRETARY));
        String id = bookAsSecretary(doctor, patient, at(3, "10:00"));
        Instant slot = at(3, "09:00");

        MvcResult result = deadlockAround(doctor, patient, slot,
                () -> unchecked(() -> reschedule(secretary, id, slot, null).andReturn()));

        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        assertThat((String) read(result, "$.code")).isEqualTo("SLOT_CONFLICT");
        assertThat(jdbc.queryForObject("select start_at from appointment where id = ?::uuid", Timestamp.class, id)
                .toInstant()).as("the appointment kept its slot").isEqualTo(at(3, "10:00"));
        assertThat(jdbc.queryForObject("select count(*) from appointment_change where appointment_id = ?::uuid "
                + "and change_type = 'RESCHEDULED'", Long.class, id)).isZero();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }
}
