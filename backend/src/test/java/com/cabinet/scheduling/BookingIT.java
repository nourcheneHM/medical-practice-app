package com.cabinet.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.mail.EmailMessage;
import com.cabinet.common.security.Role;
import com.cabinet.patient.domain.Patient;
import com.cabinet.support.SchedulingTestSupport;
import com.cabinet.user.domain.UserAccount;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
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

/** Booking (approved plan §5): roles, windows, slot grid, AC-05 concurrency, patient overlap, e-mails, access. */
class BookingIT extends SchedulingTestSupport {

    // ---------------------------------------------------------------- permissions

    @Test
    void patientBooksForThemselfOnly() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount patient = linkedPatient();
        Patient other = patientProfile();

        MvcResult result = book(bearer(patient), doctor.getId(), other.getId(), at(3, "09:00"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("CONFIRME"))
                .andReturn();
        Map<String, Object> body = read(result, "$");
        assertThat(body.keySet()).containsExactlyInAnyOrder("id", "start", "end", "status", "doctor");
        String id = read(result, "$.id");
        assertThat(jdbc.queryForObject("select patient_id from appointment where id = ?::uuid", UUID.class, id))
                .as("patientId in the body is ignored for patients").isEqualTo(profileOf(patient).getId());
        assertThat(Duration.between(Instant.parse(read(result, "$.start")), Instant.parse(read(result, "$.end"))))
                .isEqualTo(Duration.ofMinutes(30));
    }

    @Test
    void secretaryBooksForAnyActivePatientIncludingWithoutAccount() throws Exception {
        UserAccount doctor = workingDoctor();
        Patient walkIn = patientProfile();   // no online account
        book(bearer(activeUser(Role.SECRETARY)), doctor.getId(), walkIn.getId(), at(2, "10:00"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.patient.fileNumber").value(walkIn.getFileNumber()));

        Patient archived = patientProfile();
        archived.setActive(false);
        patientRepository.saveAndFlush(archived);
        book(bearer(activeUser(Role.SECRETARY)), doctor.getId(), archived.getId(), at(2, "11:00"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));
    }

    @Test
    void doctorBooksOnlyInTheirOwnAgendaForAuthorizedPatients() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount otherDoctor = workingDoctor();
        Patient patient = patientProfile();
        String session = bearer(doctor);

        book(session, null, patient.getId(), at(4, "09:00"))
                .andExpect(status().isNotFound());   // not authorized yet: existence not revealed
        assign(doctor, patient);
        book(session, otherDoctor.getId(), patient.getId(), at(4, "09:00"))
                .andExpect(status().isForbidden());
        book(session, null, patient.getId(), at(4, "09:00"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.doctor.id").value(doctor.getId().toString()))
                .andExpect(jsonPath("$.patient.fileNumber").value(patient.getFileNumber()));
        book(session, doctor.getId(), patient.getId(), at(4, "10:00")).andExpect(status().isCreated());
    }

    @Test
    void adminsCannotBook() throws Exception {
        UserAccount doctor = workingDoctor();
        book(bearer(activeUser(Role.ADMIN)), doctor.getId(), patientProfile().getId(), at(2, "09:00"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    void pendingPatientsCannotBookAndDisabledDoctorsCannotBeBooked() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount pending = activeUser(Role.PATIENT);   // no profile, no birth date: goes to the admin queue
        book(bearer(pending), doctor.getId(), null, at(2, "09:00"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PATIENT_PROFILE_PENDING"));

        UserAccount disabled = workingDoctor();
        disabled.setEnabled(false);
        users.saveAndFlush(disabled);
        book(bearer(activeUser(Role.SECRETARY)), disabled.getId(), patientProfile().getId(), at(2, "09:00"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NOT_A_DOCTOR"));
    }

    // ---------------------------------------------------------------- slots and windows

    @Test
    void onlyFreeGridSlotsInsideHoursAndWindowsCanBeBooked() throws Exception {
        UserAccount doctor = workingDoctor();
        String secretary = bearer(activeUser(Role.SECRETARY));
        String patient = bearer(linkedPatient());
        Instant[] invalid = {at(3, "09:10"), at(3, "12:00"), at(3, "07:30"), at(3, "17:45"), at(-1, "09:00")};
        for (Instant start : invalid) {
            book(secretary, doctor.getId(), patientProfile().getId(), start)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("SLOT_UNAVAILABLE"));
        }
        // Windows: patients 2 h to 90 days, staff up to 365 days.
        book(patient, doctor.getId(), null, at(95, "09:00")).andExpect(jsonPath("$.code").value("SLOT_UNAVAILABLE"));
        book(secretary, doctor.getId(), patientProfile().getId(), at(300, "09:00")).andExpect(status().isCreated());
        book(secretary, doctor.getId(), patientProfile().getId(), at(370, "09:00"))
                .andExpect(jsonPath("$.code").value("SLOT_UNAVAILABLE"));

        clock.advance(Duration.between(Instant.now(), at(3, "08:00")));   // "now" = day 3, 08:00 local
        book(patient, doctor.getId(), null, at(3, "09:30"))
                .andExpect(jsonPath("$.code").value("SLOT_UNAVAILABLE"));   // less than 2 h ahead
        book(patient, doctor.getId(), null, at(3, "10:30")).andExpect(status().isCreated());
        book(secretary, doctor.getId(), patientProfile().getId(), at(3, "08:30")).andExpect(status().isCreated());
    }

    @Test
    void slotsListTheFreeGridAndHideBookedTimes() throws Exception {
        UserAccount doctor = workingDoctor();
        bookAsSecretary(doctor, patientProfile(), at(5, "09:00"));
        MvcResult result = mvc.perform(authed(get("/api/v1/doctors/" + doctor.getId() + "/slots")
                        .param("from", at(5, "00:00").toString()).param("to", at(6, "00:00").toString()),
                bearer(linkedPatient()))).andExpect(status().isOk()).andReturn();
        List<String> starts = read(result, "$[*].start");

        assertThat(starts).hasSize(17)   // 8 + 10 half-hour slots, minus the booked one
                .contains(at(5, "08:00").toString(), at(5, "11:30").toString(), at(5, "13:00").toString(),
                        at(5, "17:30").toString())
                .doesNotContain(at(5, "09:00").toString(), at(5, "12:00").toString(), at(5, "12:30").toString());
        // Working hours are local (Africa/Tunis = UTC+1): 08:00 local is 07:00Z.
        assertThat(at(5, "08:00").toString()).endsWith("T07:00:00Z");
    }

    @Test
    void changingTheDurationDoesNotChangeExistingAppointments() throws Exception {
        UserAccount doctor = workingDoctor();
        String id = bookAsSecretary(doctor, patientProfile(), at(6, "09:00"));
        jdbc.update("update doctor set appointment_duration_minutes = 60 where user_id = ?", doctor.getId());

        assertThat(jdbc.queryForObject("select extract(epoch from end_at - start_at) from appointment where id = ?::uuid",
                Double.class, id)).isEqualTo(1800.0);
    }

    // ---------------------------------------------------------------- AC-05 and overlaps

    @Test
    void simultaneousBookingsOfTheSameSlotYieldExactlyOneAppointment() throws Exception {
        UserAccount doctor = workingDoctor();
        Instant slot = at(7, "10:00");
        int threads = 6;
        List<String> secretaries = new ArrayList<>();
        List<UUID> patients = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            secretaries.add(bearer(activeUser(Role.SECRETARY)));
            patients.add(patientProfile().getId());
        }
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<MvcResult>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            int index = i;
            futures.add(pool.submit(() -> {
                start.await();
                return book(secretaries.get(index), doctor.getId(), patients.get(index), slot).andReturn();
            }));
        }
        start.countDown();
        int created = 0;
        int conflicts = 0;
        for (Future<MvcResult> f : futures) {
            MvcResult r = f.get();
            if (r.getResponse().getStatus() == 201) {
                created++;
            } else if (r.getResponse().getContentAsString().contains("\"SLOT_CONFLICT\"")) {
                conflicts++;
            }
        }
        pool.shutdown();

        assertThat(created).isEqualTo(1);
        assertThat(conflicts).isEqualTo(threads - 1);
        assertThat(jdbc.queryForObject("select count(*) from appointment where doctor_id = ? and start_at = ?",
                Integer.class, doctor.getId(), java.sql.Timestamp.from(slot))).isEqualTo(1);
    }

    @Test
    void aPatientCannotHaveOverlappingAppointmentsWithDifferentDoctors() throws Exception {
        UserAccount doctorA = workingDoctor();
        UserAccount doctorB = workingDoctor();
        Patient patient = patientProfile();
        bookAsSecretary(doctorA, patient, at(8, "10:00"));

        book(bearer(activeUser(Role.SECRETARY)), doctorB.getId(), patient.getId(), at(8, "10:00"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PATIENT_OVERLAP"));
        book(bearer(activeUser(Role.SECRETARY)), doctorB.getId(), patient.getId(), at(8, "10:30"))
                .andExpect(status().isCreated());
    }

    @Test
    void theDatabaseItselfRefusesOverlapsAndDeletion() throws Exception {
        UserAccount doctor = workingDoctor();
        Patient p1 = patientProfile();
        Patient p2 = patientProfile();
        String id = bookAsSecretary(doctor, p1, at(9, "10:00"));
        try (Connection c = connectAs(APP); Statement st = c.createStatement()) {
            assertThatThrownBy(() -> st.execute("insert into appointment (doctor_id, patient_id, start_at, end_at, status, "
                    + "created_at, updated_at) values ('" + doctor.getId() + "', '" + p2.getId() + "', '"
                    + at(9, "10:15") + "', '" + at(9, "10:45") + "', 'CONFIRME', now(), now())"))
                    .isInstanceOfSatisfying(SQLException.class, e -> {
                        assertThat(e.getSQLState()).isEqualTo("23P01");
                        assertThat(e.getMessage()).contains("appointment_doctor_no_overlap");
                    });
            assertThatThrownBy(() -> st.execute("delete from appointment where id = '" + id + "'"))
                    .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("42501"));
            assertThatThrownBy(() -> st.execute("update appointment_change set new_status = 'ANNULE'"))
                    .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("42501"));
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
    }

    // ---------------------------------------------------------------- history, e-mail, access

    @Test
    void bookingRecordsHistoryAndSendsAConfirmationEmail() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount patient = linkedPatient();
        String id = read(book(bearer(patient), doctor.getId(), null, at(10, "15:00")).andReturn(), "$.id");

        assertThat(jdbc.queryForObject("select change_type || '/' || new_status from appointment_change "
                + "where appointment_id = ?::uuid", String.class, id)).isEqualTo("CREATED/CONFIRME");
        EmailMessage email = mail.awaitFirst(patient.getEmail());
        assertThat(email.subject()).isEqualTo("Confirmation de votre rendez-vous");
        assertThat(email.body()).contains("Dr " + doctor.getFirstName(), "à 15h00", "Heure de Tunis");
    }

    @Test
    void anEmailFailureNeverAffectsTheBooking() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount patient = linkedPatient();
        mail.setFailing(true);

        String id = read(book(bearer(patient), doctor.getId(), null, at(11, "09:00"))
                .andExpect(status().isCreated()).andReturn(), "$.id");

        assertThat(mail.countAfterSettling(patient.getEmail())).isZero();
        assertThat(appointmentStatus(id)).isEqualTo("CONFIRME");
    }

    @Test
    void anAppointmentGrantsTheDoctorAccessUntilItIsCancelled() throws Exception {
        UserAccount doctor = workingDoctor();
        Patient patient = patientProfile();
        String patientUrl = "/api/v1/patients/" + patient.getId();
        mvc.perform(authed(get(patientUrl), bearer(doctor))).andExpect(status().isNotFound());

        String id = bookAsSecretary(doctor, patient, at(12, "09:00"));
        mvc.perform(authed(get(patientUrl), bearer(doctor))).andExpect(status().isOk());
        mvc.perform(authed(get("/api/v1/doctors/me/patients"), bearer(doctor)))
                .andExpect(jsonPath("$.content[0].id").value(patient.getId().toString()));

        setStatus(bearer(activeUser(Role.SECRETARY)), id, "ANNULE").andExpect(status().isOk());
        mvc.perform(authed(get(patientUrl), bearer(doctor))).andExpect(status().isNotFound());
    }
}
