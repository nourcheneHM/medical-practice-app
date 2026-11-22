package com.cabinet.doctor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.security.Role;
import com.cabinet.doctor.domain.DoctorRepository;
import com.cabinet.support.IntegrationTest;
import com.cabinet.support.Json;
import com.cabinet.user.domain.UserAccount;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;

/** Doctor profiles: automatic creation, listing, specialty by the doctor, duration by admins only. */
class DoctorProfileIT extends IntegrationTest {

    @Autowired
    private DoctorRepository doctors;

    @Test
    void aProfileIsCreatedWhenAnAdminCreatesADoctorOrChangesARoleToDoctor() throws Exception {
        String admin = bearer(activeUser(Role.ADMIN));

        MvcResult created = mvc.perform(json(authed(post("/api/v1/users"), admin), Json.of("email",
                        uniqueEmail("dr"), "firstName", "Mehdi", "lastName", "Chaabane", "role", "DOCTOR")))
                .andExpect(status().isCreated()).andReturn();
        UUID newDoctor = UUID.fromString(read(created, "$.id"));
        assertThat(doctors.findById(newDoctor)).isPresent()
                .get().extracting(d -> d.getAppointmentDurationMinutes()).isEqualTo(30);

        UserAccount secretary = activeUser(Role.SECRETARY);
        assertThat(doctors.findById(secretary.getId())).isEmpty();
        mvc.perform(json(authed(patch("/api/v1/users/" + secretary.getId() + "/role"), admin),
                Json.of("role", "DOCTOR"))).andExpect(status().isOk());
        assertThat(doctors.findById(secretary.getId())).isPresent();
    }

    @Test
    void everyAuthenticatedUserSeesOnlyActiveDoctors() throws Exception {
        UserAccount active = doctor();
        UserAccount disabled = doctor();
        disabled.setEnabled(false);
        users.saveAndFlush(disabled);
        UserAccount formerDoctor = doctor();
        formerDoctor.changeRole(Role.SECRETARY);
        users.saveAndFlush(formerDoctor);

        for (Role role : Role.values()) {
            mvc.perform(authed(get("/api/v1/doctors"), bearer(activeUser(role))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[*].id", hasItem(active.getId().toString())))
                    .andExpect(jsonPath("$[*].id", not(hasItem(disabled.getId().toString()))))
                    .andExpect(jsonPath("$[*].id", not(hasItem(formerDoctor.getId().toString()))));
        }
        String patient = bearer(activeUser(Role.PATIENT));
        mvc.perform(authed(get("/api/v1/doctors/" + active.getId()), patient))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.appointmentDurationMinutes").value(30));
        mvc.perform(authed(get("/api/v1/doctors/" + formerDoctor.getId()), patient)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/doctors")).andExpect(status().isUnauthorized());
    }

    @Test
    void doctorsEditTheirSpecialtyButNotTheirDuration() throws Exception {
        UserAccount doctor = doctor();
        String session = bearer(doctor);

        mvc.perform(json(authed(put("/api/v1/doctors/me"), session),
                        Json.of("specialty", "  Médecine générale ", "appointmentDurationMinutes", 15)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.specialty").value("Médecine générale"))
                .andExpect(jsonPath("$.appointmentDurationMinutes").value(30));   // duration ignored

        mvc.perform(json(authed(put("/api/v1/doctors/" + doctor.getId()), session),
                        Json.of("specialty", "Cardiologie", "appointmentDurationMinutes", 15)))
                .andExpect(status().isForbidden());
        assertThat(doctors.findById(doctor.getId()).orElseThrow().getAppointmentDurationMinutes()).isEqualTo(30);

        mvc.perform(authed(get("/api/v1/doctors/me"), session))
                .andExpect(jsonPath("$.id").value(doctor.getId().toString()))
                .andExpect(jsonPath("$.specialty").value("Médecine générale"));
        mvc.perform(authed(get("/api/v1/doctors/me"), bearer(activeUser(Role.SECRETARY))))
                .andExpect(status().isForbidden());
    }

    @Test
    void onlyAdminsSetTheDurationWithinBounds() throws Exception {
        UserAccount doctor = doctor();
        String admin = bearer(activeUser(Role.ADMIN));
        String url = "/api/v1/doctors/" + doctor.getId();

        mvc.perform(json(authed(put(url), admin), Json.of("specialty", "Pédiatrie", "appointmentDurationMinutes", 45)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.appointmentDurationMinutes").value(45))
                .andExpect(jsonPath("$.specialty").value("Pédiatrie"));
        for (Object invalid : new Object[] {5, 125, 33, null}) {
            mvc.perform(json(authed(put(url), admin), Json.of("specialty", "Pédiatrie",
                            "appointmentDurationMinutes", invalid)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        for (Role role : new Role[] {Role.SECRETARY, Role.PATIENT}) {
            mvc.perform(json(authed(put(url), bearer(activeUser(role))),
                    Json.of("appointmentDurationMinutes", 20))).andExpect(status().isForbidden());
        }
        mvc.perform(json(authed(put("/api/v1/doctors/" + activeUser(Role.SECRETARY).getId()), admin),
                        Json.of("appointmentDurationMinutes", 20)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NOT_A_DOCTOR"));
        mvc.perform(json(authed(put("/api/v1/doctors/" + UUID.randomUUID()), admin),
                Json.of("appointmentDurationMinutes", 20))).andExpect(status().isNotFound());
    }
}
