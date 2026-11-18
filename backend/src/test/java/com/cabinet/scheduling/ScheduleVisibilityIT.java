package com.cabinet.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.security.Role;
import com.cabinet.patient.domain.Patient;
import com.cabinet.support.SchedulingTestSupport;
import com.cabinet.user.domain.UserAccount;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Who sees which appointments and fields (plan §9), and working-hours management (plan §4). */
class ScheduleVisibilityIT extends SchedulingTestSupport {

    private MockHttpServletRequestBuilder calendar(int fromDay, int toDay) {
        return get("/api/v1/appointments").param("from", at(fromDay, "00:00").toString())
                .param("to", at(toDay, "00:00").toString());
    }

    @Test
    void eachRoleSeesItsOwnScopeWithItsOwnFields() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount otherDoctor = workingDoctor();
        UserAccount patient = linkedPatient();
        String mine = bookAsSecretary(doctor, profileOf(patient), at(3, "09:00"));
        String otherPatients = bookAsSecretary(doctor, patientProfile(), at(3, "10:00"));
        String otherDoctors = bookAsSecretary(otherDoctor, patientProfile(), at(3, "09:00"));

        MvcResult asPatient = mvc.perform(authed(calendar(2, 5), bearer(patient))).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", hasItem(mine)))
                .andExpect(jsonPath("$[*].id", not(hasItem(otherPatients))))
                .andReturn();
        assertThat(((Map<String, Object>) read(asPatient, "$[0]")).keySet())
                .containsExactlyInAnyOrder("id", "start", "end", "status", "doctor");

        MvcResult asDoctor = mvc.perform(authed(calendar(2, 5), bearer(doctor)))
                .andExpect(jsonPath("$[*].id", hasItem(mine)))
                .andExpect(jsonPath("$[*].id", hasItem(otherPatients)))
                .andExpect(jsonPath("$[*].id", not(hasItem(otherDoctors))))
                .andReturn();
        assertThat(((Map<String, Object>) read(asDoctor, "$[0].patient")).keySet())
                .containsExactlyInAnyOrder("id", "fileNumber", "firstName", "lastName", "birthDate");

        MvcResult asSecretary = mvc.perform(authed(calendar(2, 5).param("doctorId", otherDoctor.getId().toString()),
                        bearer(activeUser(Role.SECRETARY))))
                .andExpect(jsonPath("$[*].id", hasItem(otherDoctors)))
                .andExpect(jsonPath("$[*].id", not(hasItem(mine))))
                .andReturn();
        assertThat(((Map<String, Object>) read(asSecretary, "$[0].patient")).keySet())
                .containsExactlyInAnyOrder("id", "fileNumber", "firstName", "lastName");

        mvc.perform(authed(get("/api/v1/appointments/" + otherDoctors), bearer(doctor))).andExpect(status().isNotFound());
        mvc.perform(authed(get("/api/v1/appointments/" + otherPatients), bearer(patient)))
                .andExpect(status().isNotFound());
        mvc.perform(authed(get("/api/v1/appointments/" + mine + "/history"), bearer(patient)))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminsHaveNoAccessToAppointmentsOrSchedules() throws Exception {
        UserAccount doctor = workingDoctor();
        String id = bookAsSecretary(doctor, patientProfile(), at(4, "09:00"));
        String admin = bearer(activeUser(Role.ADMIN));
        String base = "/api/v1/doctors/" + doctor.getId();
        for (MockHttpServletRequestBuilder request : List.of(calendar(3, 5), get("/api/v1/appointments/" + id),
                get("/api/v1/appointments/" + id + "/history"), get(base + "/working-hours"),
                get(base + "/slots").param("from", at(3, "00:00").toString()).param("to", at(4, "00:00").toString()),
                get(base + "/unavailabilities").param("from", at(3, "00:00").toString())
                        .param("to", at(4, "00:00").toString()))) {
            mvc.perform(authed(request, admin)).andExpect(status().isForbidden());
        }
    }

    @Test
    void calendarRangeIsLimited() throws Exception {
        mvc.perform(authed(calendar(1, 70), bearer(activeUser(Role.SECRETARY))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void workingHoursAreManagedByTheDoctorAndSecretariesWithoutTouchingAppointments() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount other = workingDoctor();
        Patient patient = patientProfile();
        String existing = bookAsSecretary(doctor, patient, at(5, "09:00"));
        String week = "[{\"dayOfWeek\":1,\"startTime\":\"14:00\",\"endTime\":\"16:00\"},"
                + "{\"dayOfWeek\":1,\"startTime\":\"08:00\",\"endTime\":\"10:00\"}]";

        mvc.perform(json(authed(put("/api/v1/doctors/me/working-hours"), bearer(doctor)), week))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].startTime").value("08:00:00"));
        mvc.perform(json(authed(put("/api/v1/doctors/" + other.getId() + "/working-hours"), bearer(doctor)), week))
                .andExpect(status().isNotFound());
        mvc.perform(json(authed(put("/api/v1/doctors/" + other.getId() + "/working-hours"),
                bearer(activeUser(Role.SECRETARY))), week)).andExpect(status().isOk());
        mvc.perform(json(authed(put("/api/v1/doctors/me/working-hours"), bearer(doctor)),
                        "[{\"dayOfWeek\":2,\"startTime\":\"08:00\",\"endTime\":\"12:00\"},"
                                + "{\"dayOfWeek\":2,\"startTime\":\"11:00\",\"endTime\":\"13:00\"}]"))
                .andExpect(status().isBadRequest());
        mvc.perform(json(authed(put("/api/v1/doctors/me/working-hours"), bearer(doctor)),
                "[{\"dayOfWeek\":8,\"startTime\":\"08:00\",\"endTime\":\"12:00\"}]")).andExpect(status().isBadRequest());
        mvc.perform(json(authed(put("/api/v1/doctors/me/working-hours"), bearer(linkedPatient())), week))
                .andExpect(status().isForbidden());

        assertThat(appointmentStatus(existing)).isEqualTo("CONFIRME");   // never cancelled or moved
        assertThat(jdbc.queryForObject("select start_at from appointment where id = ?::uuid",
                java.sql.Timestamp.class, existing).toInstant()).isEqualTo(at(5, "09:00"));
        Instant monday = at(0, "00:00");
        assertThat(monday).isNotNull();
    }
}
