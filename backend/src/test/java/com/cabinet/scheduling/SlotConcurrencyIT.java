package com.cabinet.scheduling;

import static org.assertj.core.api.Assertions.assertThat;

import com.cabinet.common.security.Role;
import com.cabinet.patient.domain.Patient;
import com.cabinet.support.SchedulingTestSupport;
import com.cabinet.user.domain.UserAccount;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Many requests competing for the same slot at the same instant (bug fix after Phase 5): exactly one wins, every other
 * one gets a clean 409, never a 500, and PostgreSQL never has to break a deadlock. Each scenario runs several rounds.
 */
class SlotConcurrencyIT extends SchedulingTestSupport {

    private static final int THREADS = 6;
    private static final int ROUNDS = 4;
    /** Distinct working-hour slots (12:00-13:00 is the break of the test doctors). */
    private static final String[] TIMES = {"08:00", "09:00", "10:00", "11:00", "14:00", "15:00"};

    private ExecutorService pool;
    private long deadlocksBefore;

    @FunctionalInterface
    private interface Request {
        MvcResult send(int index) throws Exception;
    }

    private long deadlocks() {
        jdbc.execute("select pg_stat_clear_snapshot()");
        return jdbc.queryForObject("select deadlocks from pg_stat_database where datname = current_database()",
                Long.class);
    }

    @BeforeEach
    void startPool() {
        pool = Executors.newFixedThreadPool(THREADS);
        // statistics of earlier tests are published asynchronously: start from a settled value
        long previous;
        long current = deadlocks();
        do {
            previous = current;
            sleep(1200);
            current = deadlocks();
        } while (current != previous);
        deadlocksBefore = current;
    }

    @AfterEach
    void noDeadlockAnywhere() throws InterruptedException {
        pool.shutdownNow();
        pool.awaitTermination(10, TimeUnit.SECONDS);
        sleep(1200);
        assertThat(deadlocks()).as("no deadlock had to be broken by PostgreSQL").isEqualTo(deadlocksBefore);
    }

    /** Releases all requests at the same instant; returns status + code of each. */
    private List<String> race(int count, Request request) throws Exception {
        CountDownLatch go = new CountDownLatch(1);
        List<Future<MvcResult>> futures = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int index = i;
            futures.add(pool.submit(() -> {
                go.await();
                return request.send(index);
            }));
        }
        go.countDown();
        List<String> outcomes = new ArrayList<>();
        for (Future<MvcResult> f : futures) {
            MvcResult r = f.get(30, TimeUnit.SECONDS);
            int status = r.getResponse().getStatus();
            outcomes.add(status >= 400 ? status + " " + read(r, "$.code") : String.valueOf(status));
        }
        return outcomes;
    }

    private static void expectOneWinner(List<String> outcomes, String winner, String loserCode) {
        assertThat(outcomes).as(outcomes.toString()).filteredOn(winner::equals).hasSize(1);
        assertThat(outcomes).as(outcomes.toString()).filteredOn(o -> !o.equals(winner))
                .hasSize(outcomes.size() - 1).allMatch(("409 " + loserCode)::equals);
    }

    private long countAt(UserAccount doctor, Instant start) {
        return jdbc.queryForObject("select count(*) from appointment where doctor_id = ? and start_at = ? "
                + "and status <> 'ANNULE'", Long.class, doctor.getId(), Timestamp.from(start));
    }

    @Test
    void simultaneousBookingsOfOneSlot() throws Exception {
        String secretary = bearer(activeUser(Role.SECRETARY));
        for (int round = 0; round < ROUNDS; round++) {
            UserAccount doctor = workingDoctor();
            Instant slot = at(3 + round, "09:00");
            List<Patient> patients = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                patients.add(patientProfile());
            }
            List<String> outcomes = race(THREADS,
                    i -> book(secretary, doctor.getId(), patients.get(i).getId(), slot).andReturn());
            expectOneWinner(outcomes, "201", "SLOT_CONFLICT");
            assertThat(countAt(doctor, slot)).isEqualTo(1);
        }
    }

    @Test
    void simultaneousReschedulesIntoOneSlot() throws Exception {
        String secretary = bearer(activeUser(Role.SECRETARY));
        for (int round = 0; round < ROUNDS; round++) {
            UserAccount doctor = workingDoctor();
            Instant target = at(3 + round, "16:00");
            List<String> ids = new ArrayList<>();
            List<Instant> origins = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                Instant origin = at(3 + round, TIMES[i]);
                origins.add(origin);
                ids.add(bookAsSecretary(doctor, patientProfile(), origin));
            }
            List<String> outcomes = race(THREADS, i -> reschedule(secretary, ids.get(i), target, null).andReturn());
            expectOneWinner(outcomes, "200", "SLOT_CONFLICT");
            assertThat(countAt(doctor, target)).isEqualTo(1);
            // every loser kept its old slot; the winner's old slot is free
            long keptOldSlot = 0;
            for (int i = 0; i < THREADS; i++) {
                keptOldSlot += countAt(doctor, origins.get(i));
            }
            assertThat(keptOldSlot).isEqualTo(THREADS - 1);
        }
    }

    @Test
    void simultaneousReschedulesFromOtherDoctorsAndBookingsIntoOneSlot() throws Exception {
        String secretary = bearer(activeUser(Role.SECRETARY));
        for (int round = 0; round < ROUNDS; round++) {
            UserAccount doctor = workingDoctor();
            Instant slot = at(3 + round, "11:00");
            // half the requests move an appointment from another doctor's agenda (old doctor, new doctor),
            // the other half book directly
            List<String> moving = new ArrayList<>();
            List<Patient> booking = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                if (i % 2 == 0) {
                    moving.add(bookAsSecretary(workingDoctor(), patientProfile(), at(3 + round, "14:00")));
                } else {
                    booking.add(patientProfile());
                }
            }
            List<String> outcomes = race(THREADS, i -> i % 2 == 0
                    ? reschedule(secretary, moving.get(i / 2), slot, doctor.getId()).andReturn()
                    : book(secretary, doctor.getId(), booking.get(i / 2).getId(), slot).andReturn());
            assertThat(outcomes).as(outcomes.toString()).filteredOn(o -> o.equals("200") || o.equals("201"))
                    .hasSize(1);
            assertThat(outcomes).as(outcomes.toString()).filteredOn(o -> o.startsWith("409"))
                    .hasSize(THREADS - 1).allMatch("409 SLOT_CONFLICT"::equals);
            assertThat(countAt(doctor, slot)).isEqualTo(1);
        }
    }

    @Test
    void simultaneousBookingsOfOnePatientWithDifferentDoctors() throws Exception {
        String secretary = bearer(activeUser(Role.SECRETARY));
        for (int round = 0; round < ROUNDS; round++) {
            Patient patient = patientProfile();
            Instant slot = at(3 + round, "10:00");
            List<UserAccount> doctors = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                doctors.add(workingDoctor());
            }
            List<String> outcomes = race(THREADS,
                    i -> book(secretary, doctors.get(i).getId(), patient.getId(), slot).andReturn());
            expectOneWinner(outcomes, "201", "PATIENT_OVERLAP");
            assertThat(jdbc.queryForObject("select count(*) from appointment where patient_id = ?", Long.class,
                    patient.getId())).isEqualTo(1);
        }
    }

    @Test
    void crossedReschedulesNeverDeadlock() throws Exception {
        String secretary = bearer(activeUser(Role.SECRETARY));
        for (int round = 0; round < ROUNDS; round++) {
            // pairs swapping their slots in opposite directions, all at once: every move hits an occupied slot
            UserAccount doctor = workingDoctor();
            List<String> ids = new ArrayList<>();
            List<Instant> starts = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                Instant start = at(3 + round, TIMES[i]);
                starts.add(start);
                ids.add(bookAsSecretary(doctor, patientProfile(), start));
            }
            List<String> outcomes = race(THREADS, i -> reschedule(secretary, ids.get(i),
                    starts.get(i % 2 == 0 ? i + 1 : i - 1), null).andReturn());
            assertThat(outcomes).as(outcomes.toString()).containsOnly("409 SLOT_CONFLICT");
        }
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
