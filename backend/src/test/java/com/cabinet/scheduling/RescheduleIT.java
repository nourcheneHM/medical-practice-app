package com.cabinet.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.security.Role;
import com.cabinet.patient.domain.Patient;
import com.cabinet.support.SchedulingTestSupport;
import com.cabinet.user.domain.UserAccount;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/** Rescheduling (approved plan §7): roles, doctor change, history, failures keep the old slot, concurrency. */
class RescheduleIT extends SchedulingTestSupport {

    private Map<String, Object> row(String id) {
        return jdbc.queryForMap("select id, doctor_id, start_at, status from appointment where id = ?::uuid", id);
    }

    @Test
    void secretaryMovesTimeAndDoctorKeepingTheSameIdAndFullHistory() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount newDoctor = workingDoctor();
        UserAccount patient = linkedPatient();
        String id = bookAsSecretary(doctor, profileOf(patient), at(3, "09:00"));
        UserAccount secretary = activeUser(Role.SECRETARY);

        reschedule(bearer(secretary), id, at(4, "14:00"), newDoctor.getId())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.doctor.id").value(newDoctor.getId().toString()))
                .andExpect(jsonPath("$.start").value(at(4, "14:00").toString()))
                .andExpect(jsonPath("$.status").value("CONFIRME"));

        MvcResult history = mvc.perform(authed(get("/api/v1/appointments/" + id + "/history"), bearer(secretary)))
                .andExpect(status().isOk()).andReturn();
        List<Map<String, Object>> entries = read(history, "$");
        assertThat(entries).hasSize(2);
        Map<String, Object> moved = entries.get(1);
        assertThat(moved.get("changeType")).isEqualTo("RESCHEDULED");
        assertThat(moved.get("changedBy")).isEqualTo(secretary.getId().toString());
        @SuppressWarnings("unchecked") Map<String, Object> previous = (Map<String, Object>) moved.get("previous");
        @SuppressWarnings("unchecked") Map<String, Object> next = (Map<String, Object>) moved.get("next");
        assertThat(previous.get("doctorId")).isEqualTo(doctor.getId().toString());
        assertThat(previous.get("start")).isEqualTo(at(3, "09:00").toString());
        assertThat(next.get("doctorId")).isEqualTo(newDoctor.getId().toString());
        assertThat(next.get("start")).isEqualTo(at(4, "14:00").toString());

        assertThat(mail.awaitNth(patient.getEmail(), 2).subject()).isEqualTo("Modification de votre rendez-vous");
        // The former doctor no longer sees the patient through this appointment.
        mvc.perform(authed(get("/api/v1/patients/" + profileOf(patient).getId()), bearer(doctor)))
                .andExpect(status().isNotFound());
    }

    @Test
    void doctorsMoveOnlyTheTimeOfTheirOwnAppointments() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount other = workingDoctor();
        String id = bookAsSecretary(doctor, patientProfile(), at(5, "09:00"));

        reschedule(bearer(doctor), id, at(5, "16:00"), other.getId()).andExpect(status().isForbidden());
        reschedule(bearer(doctor), id, at(5, "16:00"), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.start").value(at(5, "16:00").toString()));
        reschedule(bearer(linkedPatient()), id, at(5, "17:00"), null).andExpect(status().isForbidden());
        reschedule(bearer(activeUser(Role.ADMIN)), id, at(5, "17:00"), null).andExpect(status().isForbidden());
    }

    @Test
    void theNewDoctorsHoursAndAvailabilityApply() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount noHours = doctor();   // no working hours at all
        String id = bookAsSecretary(doctor, patientProfile(), at(6, "09:00"));
        String secretary = bearer(activeUser(Role.SECRETARY));

        reschedule(secretary, id, at(6, "09:00"), noHours.getId())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SLOT_UNAVAILABLE"));
        UserAccount disabled = workingDoctor();
        disabled.setEnabled(false);
        users.saveAndFlush(disabled);
        reschedule(secretary, id, at(6, "09:00"), disabled.getId())
                .andExpect(jsonPath("$.code").value("NOT_A_DOCTOR"));
        assertThat(row(id).get("doctor_id")).isEqualTo(doctor.getId());
    }

    @Test
    void aTakenTargetSlotFailsAndTheAppointmentKeepsItsOldSlot() throws Exception {
        UserAccount doctor = workingDoctor();
        Patient patient = patientProfile();
        String id = bookAsSecretary(doctor, patient, at(7, "09:00"));
        bookAsSecretary(doctor, patientProfile(), at(7, "10:00"));
        String secretary = bearer(activeUser(Role.SECRETARY));

        reschedule(secretary, id, at(7, "10:00"), null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SLOT_CONFLICT"));
        assertThat(((Timestamp) row(id).get("start_at")).toInstant()).isEqualTo(at(7, "09:00"));
        assertThat(jdbc.queryForObject("select count(*) from appointment_change where appointment_id = ?::uuid",
                Integer.class, id)).as("no history row for a failed reschedule").isEqualTo(1);

        reschedule(secretary, id, at(7, "09:15"), null).andExpect(jsonPath("$.code").value("SLOT_UNAVAILABLE"));
        // Overlapping its own current range is fine (the old slot is released in the same update).
        reschedule(secretary, id, at(7, "08:30"), null).andExpect(status().isOk());
    }

    @Test
    void onlyConfirmedFutureAppointmentsCanBeRescheduled() throws Exception {
        UserAccount doctor = workingDoctor();
        String id = bookAsSecretary(doctor, patientProfile(), at(8, "09:00"));
        String secretary = bearer(activeUser(Role.SECRETARY));
        setStatus(secretary, id, "ANNULE").andExpect(status().isOk());
        reschedule(secretary, id, at(8, "10:00"), null)
                .andExpect(jsonPath("$.code").value("INVALID_STATUS_TRANSITION"));
    }

    @Test
    void concurrentReschedulesIntoTheSameSlotLetOnlyOneWin() throws Exception {
        UserAccount doctor = workingDoctor();
        int threads = 4;
        List<String> ids = new ArrayList<>();
        List<String> secretaries = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            ids.add(bookAsSecretary(doctor, patientProfile(), at(9, String.format("%02d:00", 8 + i))));
            secretaries.add(bearer(activeUser(Role.SECRETARY)));
        }
        Instant target = at(9, "15:00");
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            int index = i;
            futures.add(pool.submit(() -> {
                start.await();
                return reschedule(secretaries.get(index), ids.get(index), target, null)
                        .andReturn().getResponse().getStatus();
            }));
        }
        start.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> f : futures) {
            statuses.add(f.get());
        }
        pool.shutdown();

        assertThat(statuses).filteredOn(s -> s == 200).hasSize(1);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(threads - 1);
        assertThat(jdbc.queryForObject("select count(*) from appointment where doctor_id = ? and start_at = ?",
                Integer.class, doctor.getId(), Timestamp.from(target))).isEqualTo(1);
        // The losers kept their original slots.
        assertThat(jdbc.queryForObject("select count(distinct start_at) from appointment where doctor_id = ?",
                Integer.class, doctor.getId())).isEqualTo(threads);
    }

    @Test
    void concurrentChangesOfOneAppointmentAreSerialisedAndRevalidated() throws Exception {
        UserAccount doctor = workingDoctor();
        String id = bookAsSecretary(doctor, patientProfile(), at(10, "09:00"));
        String a = bearer(activeUser(Role.SECRETARY));
        String b = bearer(activeUser(Role.SECRETARY));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        Future<Integer> cancel = pool.submit(() -> {
            start.await();
            return setStatus(a, id, "ANNULE").andReturn().getResponse().getStatus();
        });
        Future<Integer> move = pool.submit(() -> {
            start.await();
            return reschedule(b, id, at(10, "11:00"), null).andReturn().getResponse().getStatus();
        });
        start.countDown();
        int cancelStatus = cancel.get();
        int moveStatus = move.get();
        pool.shutdown();

        assertThat(cancelStatus).isEqualTo(200);   // cancelling is valid in either order
        assertThat(appointmentStatus(id)).isEqualTo("ANNULE");
        int changes = jdbc.queryForObject("select count(*) from appointment_change where appointment_id = ?::uuid",
                Integer.class, id);
        // Either the move happened first (then cancelled) or it was refused after the cancellation.
        assertThat(moveStatus == 200 ? changes == 3 : moveStatus == 409 && changes == 2).isTrue();
        assertThat(UUID.fromString(id)).isNotNull();
    }
}
