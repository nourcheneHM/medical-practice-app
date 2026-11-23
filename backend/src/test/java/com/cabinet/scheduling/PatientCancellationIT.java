package com.cabinet.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.security.Role;
import com.cabinet.support.SchedulingTestSupport;
import com.cabinet.user.domain.UserAccount;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Patient self-cancellation (rule of 23 nov. 2026): a patient cancels their own appointment, whoever booked it, until
 * 24 hours before its start (exactly 24 hours is allowed), through PATCH /appointments/{id}/status with ANNULE. Staff
 * permissions are unchanged. History, notifications and the row lock are those of every cancellation.
 */
class PatientCancellationIT extends SchedulingTestSupport {

    private static final Duration DAY = Duration.ofHours(24);

    private String statusOf(String id) {
        return appointmentStatus(id);
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private int cancellationNotifications(String id) {
        return count("select count(*) from notification where appointment_id = ?::uuid and type = 'APPOINTMENT_CANCELLED'",
                id);
    }

    private int statusChanges(String id) {
        return count("select count(*) from appointment_change where appointment_id = ?::uuid "
                + "and change_type = 'STATUS_CHANGED'", id);
    }

    // ---------------------------------------------------------------- allowed

    @Test
    void aPatientCancelsTheirOwnAppointmentBookedByTheSecretary() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount patient = linkedPatient();
        Instant start = at(3, "09:00");
        String id = bookAsSecretary(doctor, profileOf(patient), start);

        setStatus(bearer(patient), id, "ANNULE")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ANNULE"))
                .andExpect(jsonPath("$.patient").doesNotExist());   // patient view, as for every patient read

        // history: one STATUS_CHANGED row written by the patient's account
        List<String> history = jdbc.queryForList("select change_type || ':' || coalesce(previous_status, '-') || '>' "
                + "|| new_status from appointment_change where appointment_id = ?::uuid order by changed_at, id",
                String.class, id);
        assertThat(history).containsExactly("CREATED:->CONFIRME", "STATUS_CHANGED:CONFIRME>ANNULE");
        assertThat(jdbc.queryForObject("select changed_by from appointment_change where appointment_id = ?::uuid "
                + "and change_type = 'STATUS_CHANGED'", UUID.class, id)).isEqualTo(patient.getId());
        // notifications: the cancellation e-mail is queued and sent; the 24-hour reminder is cancelled
        assertThat(cancellationNotifications(id)).isEqualTo(1);
        assertThat(jdbc.queryForList("select status from notification where appointment_id = ?::uuid "
                + "and type = 'APPOINTMENT_REMINDER'", String.class, id)).containsOnly("CANCELLED");
        assertThat(mail.awaitNth(patient.getEmail(), 2).subject()).isEqualTo("Annulation de votre rendez-vous");
        // the slot is free again
        bookAsSecretary(doctor, patientProfile(), start);
    }

    @Test
    void aPatientCancelsAnAppointmentTheyBookedThemselves() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount patient = linkedPatient();
        String patientToken = bearer(patient);
        MvcResult booked = book(patientToken, doctor.getId(), null, at(4, "10:00"))
                .andExpect(status().isCreated()).andReturn();
        String id = read(booked, "$.id");

        setStatus(patientToken, id, "ANNULE").andExpect(status().isOk());
        assertThat(statusOf(id)).isEqualTo("ANNULE");
    }

    @Test
    void exactlyTwentyFourHoursBeforeTheStartIsAllowed() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount patient = linkedPatient();
        Instant start = at(3, "11:00");
        String id = bookAsSecretary(doctor, profileOf(patient), start);

        clock.freezeAt(start.minus(DAY));
        setStatus(bearer(patient), id, "ANNULE").andExpect(status().isOk());
        assertThat(statusOf(id)).isEqualTo("ANNULE");
    }

    // ---------------------------------------------------------------- refused: too late

    @Test
    void oneMillisecondLessThanTwentyFourHoursIsRefused() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount patient = linkedPatient();
        Instant start = at(3, "14:00");
        String id = bookAsSecretary(doctor, profileOf(patient), start);

        clock.freezeAt(start.minus(DAY).plusMillis(1));
        setStatus(bearer(patient), id, "ANNULE")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CANCELLATION_TOO_LATE"))
                .andExpect(jsonPath("$.cancellableUntil").value(start.minus(DAY).toString()));
        assertNothingChanged(id);
    }

    @Test
    void lessThanTwentyFourHoursAndAfterTheStartAreRefused() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount patient = linkedPatient();
        Instant start = at(3, "15:00");
        String id = bookAsSecretary(doctor, profileOf(patient), start);
        String token = bearer(patient);

        for (Duration beforeStart : List.of(Duration.ofHours(23), Duration.ofHours(1), Duration.ZERO,
                Duration.ofMinutes(-10))) {
            clock.freezeAt(start.minus(beforeStart));
            setStatus(token, id, "ANNULE")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("CANCELLATION_TOO_LATE"));
        }
        assertNothingChanged(id);
    }

    @Test
    void theLimitDependsOnlyOnInstantsNotOnTimeZones() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount patient = linkedPatient();
        Instant start = at(5, "08:00");          // 08:00 Africa/Tunis = 07:00Z
        String id = bookAsSecretary(doctor, profileOf(patient), start);

        // 08:00 Tunis the day before is exactly 24 hours earlier: allowed, whatever offset the caller would use
        clock.freezeAt(start.minus(DAY));
        assertThat(start.minus(DAY).toString()).endsWith("T07:00:00Z");
        setStatus(bearer(patient), id, "ANNULE").andExpect(status().isOk());
    }

    // ---------------------------------------------------------------- refused: ownership, target, status

    @Test
    void aPatientCannotCancelAnotherPatientsAppointment() throws Exception {
        UserAccount doctor = workingDoctor();
        String id = bookAsSecretary(doctor, profileOf(linkedPatient()), at(3, "16:00"));

        setStatus(bearer(linkedPatient()), id, "ANNULE").andExpect(status().isNotFound());
        assertNothingChanged(id);
    }

    @Test
    void aPatientCanOnlyCancelNotChangeOtherStatusesNorReschedule() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount patient = linkedPatient();
        Instant start = at(3, "17:00");
        String id = bookAsSecretary(doctor, profileOf(patient), start);
        String token = bearer(patient);

        for (String target : List.of("TERMINE", "ABSENT", "CONFIRME", "PLANIFIE")) {
            setStatus(token, id, target)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
        reschedule(token, id, at(4, "17:00"), null).andExpect(status().isForbidden());   // unchanged rule
        assertNothingChanged(id);
    }

    @Test
    void cancelledOrFinishedAppointmentsCannotBeCancelledAgain() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount patient = linkedPatient();
        String token = bearer(patient);
        String cancelled = bookAsSecretary(doctor, profileOf(patient), at(3, "08:00"));
        setStatus(bearer(activeUser(Role.SECRETARY)), cancelled, "ANNULE").andExpect(status().isOk());

        setStatus(token, cancelled, "ANNULE")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATUS_TRANSITION"));
        assertThat(statusChanges(cancelled)).isEqualTo(1);
        assertThat(cancellationNotifications(cancelled)).isEqualTo(1);

        Instant start = at(6, "09:00");
        String finished = bookAsSecretary(doctor, profileOf(patient), start);
        clock.freezeAt(start.plus(Duration.ofMinutes(35)));
        setStatus(bearer(doctor), finished, "TERMINE").andExpect(status().isOk());
        setStatus(bearer(patient), finished, "ANNULE")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATUS_TRANSITION"));
        assertThat(statusOf(finished)).isEqualTo("TERMINE");
    }

    // ---------------------------------------------------------------- staff unchanged

    @Test
    void staffKeepTheirPermissionsInsideTheTwentyFourHours() throws Exception {
        UserAccount doctor = workingDoctor();
        Instant first = at(3, "09:30");
        Instant second = at(3, "10:30");
        String bySecretary = bookAsSecretary(doctor, profileOf(linkedPatient()), first);
        String byDoctor = bookAsSecretary(doctor, profileOf(linkedPatient()), second);

        clock.freezeAt(first.minus(Duration.ofHours(1)));
        setStatus(bearer(activeUser(Role.SECRETARY)), bySecretary, "ANNULE").andExpect(status().isOk());
        setStatus(bearer(doctor), byDoctor, "ANNULE").andExpect(status().isOk());
        setStatus(bearer(activeUser(Role.ADMIN)), byDoctor, "ANNULE").andExpect(status().isForbidden());
    }

    // ---------------------------------------------------------------- concurrency

    /**
     * The patient and the secretary cancel the same appointment at the same moment: the row lock serialises them, one
     * succeeds and the other sees the cancelled appointment (409); one history row and one e-mail only.
     */
    @Test
    void simultaneousCancellationsByThePatientAndTheSecretaryCancelOnce() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            String secretary = bearer(activeUser(Role.SECRETARY));
            for (int round = 0; round < 4; round++) {
                UserAccount doctor = workingDoctor();
                UserAccount patient = linkedPatient();
                String id = bookAsSecretary(doctor, profileOf(patient), at(3 + round, "11:30"));
                List<String> tokens = List.of(bearer(patient), secretary);

                CountDownLatch go = new CountDownLatch(1);
                List<Future<MvcResult>> futures = new ArrayList<>();
                for (String token : tokens) {
                    futures.add(pool.submit(() -> {
                        go.await();
                        return setStatus(token, id, "ANNULE").andReturn();
                    }));
                }
                go.countDown();
                List<String> outcomes = new ArrayList<>();
                for (Future<MvcResult> f : futures) {
                    MvcResult r = f.get(30, TimeUnit.SECONDS);
                    int code = r.getResponse().getStatus();
                    outcomes.add(code >= 400 ? code + " " + read(r, "$.code") : String.valueOf(code));
                }
                assertThat(outcomes).as(outcomes.toString())
                        .containsExactlyInAnyOrder("200", "409 INVALID_STATUS_TRANSITION");
                assertThat(statusOf(id)).isEqualTo("ANNULE");
                assertThat(statusChanges(id)).isEqualTo(1);
                assertThat(cancellationNotifications(id)).isEqualTo(1);
            }
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(10, TimeUnit.SECONDS);
        }
    }

    // ---------------------------------------------------------------- helpers

    private void assertNothingChanged(String id) {
        assertThat(statusOf(id)).isEqualTo("CONFIRME");
        assertThat(statusChanges(id)).isZero();
        assertThat(cancellationNotifications(id)).isZero();
    }
}
