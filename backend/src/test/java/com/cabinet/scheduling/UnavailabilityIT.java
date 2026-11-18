package com.cabinet.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.security.Role;
import com.cabinet.support.Json;
import com.cabinet.support.SchedulingTestSupport;
import com.cabinet.user.domain.UserAccount;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/** Unavailability workflow (approved plan §8): detect, display, resolve explicitly, save; database guard. */
class UnavailabilityIT extends SchedulingTestSupport {

    private ResultActions request(String bearer, String doctor, String path, Instant start, Instant end)
            throws Exception {
        return mvc.perform(json(authed(post("/api/v1/doctors/" + doctor + "/unavailabilities" + path), bearer),
                Json.of("startAt", start.toString(), "endAt", end.toString())));
    }

    private int unavailabilityCount(UUID doctorId) {
        return jdbc.queryForObject("select count(*) from doctor_unavailability where doctor_id = ?", Integer.class,
                doctorId);
    }

    @Test
    void withoutOverlapTheUnavailabilityIsSavedAndBlocksBooking() throws Exception {
        UserAccount doctor = workingDoctor();
        request(bearer(doctor), "me", "", at(3, "08:00"), at(3, "12:00"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.doctorId").value(doctor.getId().toString()));

        book(bearer(activeUser(Role.SECRETARY)), doctor.getId(), patientProfile().getId(), at(3, "09:00"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SLOT_UNAVAILABLE"));
        MvcResult slots = mvc.perform(authed(get("/api/v1/doctors/" + doctor.getId() + "/slots")
                .param("from", at(3, "00:00").toString()).param("to", at(4, "00:00").toString()),
                bearer(linkedPatient()))).andReturn();
        List<String> starts = read(slots, "$[*].start");
        assertThat(starts).hasSize(10).allMatch(s -> Instant.parse(s).isAfter(at(3, "12:30")));
    }

    @Test
    void overlappingAppointmentsMustBeResolvedExplicitlyBeforeSaving() throws Exception {
        UserAccount doctor = workingDoctor();
        String secretary = bearer(activeUser(Role.SECRETARY));
        String first = bookAsSecretary(doctor, patientProfile(), at(4, "09:00"));
        String second = bookAsSecretary(doctor, patientProfile(), at(4, "10:00"));
        String outside = bookAsSecretary(doctor, patientProfile(), at(4, "15:00"));
        String cancelled = bookAsSecretary(doctor, patientProfile(), at(4, "11:00"));
        setStatus(secretary, cancelled, "ANNULE").andExpect(status().isOk());
        Instant start = at(4, "08:00");
        Instant end = at(4, "12:00");

        // Preview and refusal both list exactly the scheduled overlapping appointments; nothing is saved.
        MvcResult preview = request(secretary, doctor.getId().toString(), "/preview", start, end)
                .andExpect(status().isOk()).andReturn();
        assertThat((List<String>) read(preview, "$.conflictingAppointments[*].id")).containsExactly(first, second);
        MvcResult refused = request(secretary, doctor.getId().toString(), "", start, end)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("UNAVAILABILITY_CONFLICT"))
                .andReturn();
        assertThat((List<String>) read(refused, "$.conflictingAppointments[*].id")).containsExactly(first, second);
        assertThat(unavailabilityCount(doctor.getId())).isZero();

        // Resolve one: still refused, nothing changed automatically.
        setStatus(secretary, first, "ANNULE").andExpect(status().isOk());
        MvcResult stillRefused = request(secretary, doctor.getId().toString(), "", start, end)
                .andExpect(status().isConflict()).andReturn();
        assertThat((List<String>) read(stillRefused, "$.conflictingAppointments[*].id")).containsExactly(second);
        assertThat(appointmentStatus(second)).isEqualTo("CONFIRME");

        // Resolve the other by rescheduling it out of the period: now it is saved.
        reschedule(secretary, second, at(4, "16:00"), null).andExpect(status().isOk());
        request(secretary, doctor.getId().toString(), "", start, end).andExpect(status().isCreated());
        assertThat(unavailabilityCount(doctor.getId())).isEqualTo(1);
        assertThat(appointmentStatus(outside)).isEqualTo("CONFIRME");
    }

    @Test
    void permissionsAndValidation() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount other = workingDoctor();
        Instant start = at(5, "08:00");
        Instant end = at(5, "09:00");

        request(bearer(other), doctor.getId().toString(), "", start, end).andExpect(status().isNotFound());
        request(bearer(activeUser(Role.ADMIN)), doctor.getId().toString(), "", start, end)
                .andExpect(status().isForbidden());
        request(bearer(linkedPatient()), doctor.getId().toString(), "", start, end).andExpect(status().isForbidden());
        request(bearer(doctor), "me", "", at(-1, "08:00"), at(-1, "09:00"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        request(bearer(doctor), "me", "", end, start).andExpect(status().isBadRequest());

        MvcResult created = request(bearer(activeUser(Role.SECRETARY)), doctor.getId().toString(), "", start, end)
                .andExpect(status().isCreated()).andReturn();
        String uid = read(created, "$.id");
        mvc.perform(authed(delete("/api/v1/doctors/me/unavailabilities/" + uid), bearer(other)))
                .andExpect(status().isNotFound());
        mvc.perform(authed(delete("/api/v1/doctors/me/unavailabilities/" + uid), bearer(doctor)))
                .andExpect(status().isNoContent());
        assertThat(unavailabilityCount(doctor.getId())).isZero();
    }

    @Test
    void aBookingAndAnUnavailabilityRacingForTheSameTimeAreNeverBothSaved() throws Exception {
        UserAccount doctor = workingDoctor();
        String doctorSession = bearer(doctor);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        for (int r = 0; r < 6; r++) {
            final int round = r;
            Instant slot = at(20 + round, "10:00");
            String secretary = bearer(activeUser(Role.SECRETARY));
            UUID patientId = patientProfile().getId();
            CountDownLatch start = new CountDownLatch(1);
            Future<Integer> booking = pool.submit(() -> {
                start.await();
                return book(secretary, doctor.getId(), patientId, slot).andReturn().getResponse().getStatus();
            });
            Future<Integer> blocking = pool.submit(() -> {
                start.await();
                return request(doctorSession, "me", "", at(20 + round, "08:00"), at(20 + round, "12:00"))
                        .andReturn().getResponse().getStatus();
            });
            start.countDown();
            int bookingStatus = booking.get();
            int blockingStatus = blocking.get();

            int appointmentsSaved = jdbc.queryForObject("select count(*) from appointment where doctor_id = ? "
                    + "and start_at = ? and status = 'CONFIRME'", Integer.class, doctor.getId(),
                    java.sql.Timestamp.from(slot));
            int unavailabilitiesSaved = jdbc.queryForObject("select count(*) from doctor_unavailability where "
                    + "doctor_id = ? and start_at = ?", Integer.class, doctor.getId(),
                    java.sql.Timestamp.from(at(20 + round, "08:00")));
            assertThat(appointmentsSaved + unavailabilitiesSaved).as("round %d", round).isEqualTo(1);
            assertThat(bookingStatus == 201).isEqualTo(appointmentsSaved == 1);
            assertThat(blockingStatus == 201).isEqualTo(unavailabilitiesSaved == 1);
        }
        pool.shutdown();
    }

    @Test
    void theDatabaseGuardRefusesBothDirectionsEvenOutsideTheApplication() throws Exception {
        UserAccount doctor = workingDoctor();
        String id = bookAsSecretary(doctor, patientProfile(), at(6, "09:00"));
        request(bearer(doctor), "me", "", at(6, "13:00"), at(6, "14:00")).andExpect(status().isCreated());

        try (Connection c = connectAs(APP); Statement st = c.createStatement()) {
            assertThatThrownBy(() -> st.execute("insert into doctor_unavailability (doctor_id, start_at, end_at) values ('"
                    + doctor.getId() + "', '" + at(6, "08:30") + "', '" + at(6, "09:30") + "')"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("overlap");
            assertThatThrownBy(() -> st.execute("update appointment set start_at = '" + at(6, "13:00")
                    + "', end_at = '" + at(6, "13:30") + "' where id = '" + id + "'"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("unavailability");
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
    }
}
