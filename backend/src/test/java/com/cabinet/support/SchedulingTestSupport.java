package com.cabinet.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.cabinet.common.security.Role;
import com.cabinet.patient.domain.Patient;
import com.cabinet.scheduling.domain.WorkingHours;
import com.cabinet.scheduling.domain.WorkingHoursRepository;
import com.cabinet.user.domain.UserAccount;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/** Fixtures for the Phase 3 tests: a doctor with a standard week, local-time helpers, booking through the API. */
public abstract class SchedulingTestSupport extends IntegrationTest {

    protected static final ZoneId TUNIS = ZoneId.of("Africa/Tunis");

    @Autowired
    protected WorkingHoursRepository workingHoursRepository;

    /** An active doctor working every day 08:00–12:00 and 13:00–18:00 (12:00–13:00 is the break), 30-minute slots. */
    protected UserAccount workingDoctor() {
        UserAccount doctor = doctor();
        List<WorkingHours> week = new ArrayList<>();
        for (int day = 1; day <= 7; day++) {
            week.add(new WorkingHours(doctor.getId(), day, LocalTime.of(8, 0), LocalTime.of(12, 0), null, Instant.now()));
            week.add(new WorkingHours(doctor.getId(), day, LocalTime.of(13, 0), LocalTime.of(18, 0), null, Instant.now()));
        }
        workingHoursRepository.saveAllAndFlush(week);
        return doctor;
    }

    /** {@code daysAhead} days from today (practice timezone) at the given local time. */
    protected Instant at(int daysAhead, String localTime) {
        return LocalDate.now(TUNIS).plusDays(daysAhead).atTime(LocalTime.parse(localTime)).atZone(TUNIS).toInstant();
    }

    /** A patient account linked to an active profile (can use patient features). */
    protected UserAccount linkedPatient() {
        UserAccount account = activeUser(Role.PATIENT);
        Patient profile = patientProfile();
        profile.linkTo(account.getId());
        profile.setEmail(account.getEmail());
        patientRepository.saveAndFlush(profile);
        return account;
    }

    protected Patient profileOf(UserAccount patientAccount) {
        return patientRepository.findByUserId(patientAccount.getId()).orElseThrow();
    }

    protected ResultActions book(String bearer, UUID doctorId, UUID patientId, Instant start) throws Exception {
        return mvc.perform(json(authed(post("/api/v1/appointments"), bearer), Json.of(
                "doctorId", doctorId == null ? null : doctorId.toString(),
                "patientId", patientId == null ? null : patientId.toString(),
                "startAt", start.toString())));
    }

    /** Books as a fresh secretary and returns the appointment id (fails if not 201). */
    protected String bookAsSecretary(UserAccount doctor, Patient patient, Instant start) throws Exception {
        MvcResult result = book(bearer(activeUser(Role.SECRETARY)), doctor.getId(), patient.getId(), start).andReturn();
        if (result.getResponse().getStatus() != 201) {
            throw new AssertionError("Booking failed: " + result.getResponse().getContentAsString());
        }
        return read(result, "$.id");
    }

    protected ResultActions setStatus(String bearer, String appointmentId, String status) throws Exception {
        return mvc.perform(json(authed(patch("/api/v1/appointments/" + appointmentId + "/status"), bearer),
                Json.of("status", status)));
    }

    protected ResultActions reschedule(String bearer, String appointmentId, Instant start, UUID doctorId)
            throws Exception {
        return mvc.perform(json(authed(patch("/api/v1/appointments/" + appointmentId + "/reschedule"), bearer),
                Json.of("startAt", start.toString(), "doctorId", doctorId == null ? null : doctorId.toString())));
    }

    protected String appointmentStatus(String appointmentId) {
        return jdbc.queryForObject("select status from appointment where id = ?::uuid", String.class, appointmentId);
    }
}
