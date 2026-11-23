package com.cabinet.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.security.Role;
import com.cabinet.patient.domain.Patient;
import com.cabinet.support.SchedulingTestSupport;
import com.cabinet.user.domain.UserAccount;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Status lifecycle (approved plan §6): transitions × roles × before/after the start, history, e-mails. */
class AppointmentLifecycleIT extends SchedulingTestSupport {

    private void moveClockTo(Instant instant) {
        clock.advance(Duration.between(clock.instant(), instant));
    }

    /**
     * Staff cancel before the start. Since 23 nov. 2026 patients may cancel their own appointments 24 hours ahead
     * (PatientCancellationIT); another patient still cannot touch this appointment.
     */
    @Test
    void cancellationOnlyBeforeTheStartByStaffAndNeverByAnotherPatient() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount patient = linkedPatient();
        String id = bookAsSecretary(doctor, profileOf(patient), at(3, "09:00"));

        setStatus(bearer(linkedPatient()), id, "ANNULE").andExpect(status().isNotFound());
        setStatus(bearer(activeUser(Role.ADMIN)), id, "ANNULE").andExpect(status().isForbidden());
        setStatus(bearer(doctor), id, "ANNULE")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ANNULE"));
        setStatus(bearer(activeUser(Role.SECRETARY)), id, "CONFIRME")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATUS_TRANSITION"));

        assertThat(mail.awaitNth(patient.getEmail(), 2).subject()).isEqualTo("Annulation de votre rendez-vous");

        String late = bookAsSecretary(doctor, patientProfile(), at(3, "10:00"));
        moveClockTo(at(3, "10:05"));
        setStatus(bearer(activeUser(Role.SECRETARY)), late, "ANNULE")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATUS_TRANSITION"));
    }

    @Test
    void doneAndAbsentOnlyAfterTheStartAndTerminalStatesNeverChange() throws Exception {
        UserAccount doctor = workingDoctor();
        String done = bookAsSecretary(doctor, patientProfile(), at(4, "09:00"));
        String absent = bookAsSecretary(doctor, patientProfile(), at(4, "09:30"));
        String secretary = bearer(activeUser(Role.SECRETARY));

        setStatus(bearer(doctor), done, "TERMINE").andExpect(jsonPath("$.code").value("INVALID_STATUS_TRANSITION"));
        setStatus(secretary, absent, "ABSENT").andExpect(jsonPath("$.code").value("INVALID_STATUS_TRANSITION"));

        moveClockTo(at(4, "09:35"));
        setStatus(bearer(doctor), done, "TERMINE").andExpect(status().isOk());
        setStatus(secretary, absent, "ABSENT").andExpect(status().isOk());

        for (String target : List.of("CONFIRME", "ANNULE", "ABSENT", "PLANIFIE")) {
            setStatus(secretary, done, target).andExpect(jsonPath("$.code").value("INVALID_STATUS_TRANSITION"));
        }
        setStatus(secretary, absent, "TERMINE").andExpect(jsonPath("$.code").value("INVALID_STATUS_TRANSITION"));
        assertThat(appointmentStatus(done)).isEqualTo("TERMINE");
        assertThat(appointmentStatus(absent)).isEqualTo("ABSENT");
    }

    @Test
    void doctorsManageOnlyTheirOwnAppointments() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount otherDoctor = workingDoctor();
        String id = bookAsSecretary(doctor, patientProfile(), at(5, "09:00"));

        setStatus(bearer(otherDoctor), id, "ANNULE").andExpect(status().isNotFound());
        reschedule(bearer(otherDoctor), id, at(5, "10:00"), null).andExpect(status().isNotFound());
        assertThat(appointmentStatus(id)).isEqualTo("CONFIRME");
    }

    @Test
    void cancellationReleasesTheSlotAndEveryChangeIsInTheHistory() throws Exception {
        UserAccount doctor = workingDoctor();
        Patient first = patientProfile();
        String id = bookAsSecretary(doctor, first, at(6, "11:00"));
        setStatus(bearer(activeUser(Role.SECRETARY)), id, "ANNULE").andExpect(status().isOk());

        bookAsSecretary(doctor, patientProfile(), at(6, "11:00"));   // the slot is free again

        List<String> history = jdbc.queryForList("select change_type || ':' || coalesce(previous_status, '-') || '>' "
                + "|| new_status from appointment_change where appointment_id = ?::uuid order by changed_at, id",
                String.class, id);
        assertThat(history).containsExactly("CREATED:->CONFIRME", "STATUS_CHANGED:CONFIRME>ANNULE");
    }
}
