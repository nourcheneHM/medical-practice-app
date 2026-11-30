package com.cabinet.doctor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.security.Role;
import com.cabinet.patient.domain.Patient;
import com.cabinet.support.IntegrationTest;
import com.cabinet.support.Json;
import com.cabinet.user.domain.UserAccount;
import com.jayway.jsonpath.JsonPath;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * OBS-19 (approved C5): the assignment workflow receives AssignmentPatientView (no e-mail, not even masked, no
 * account-link flag); the linking workflow and /admin/patients keep PatientAdminView unchanged.
 */
class AssignmentPatientViewIT extends IntegrationTest {

    private static final List<String> FIELDS = List.of("id", "fileNumber", "firstName", "lastName", "birthDate", "active");

    private Patient patientWithEmail(String lastName) {
        return patientProfile("Lina", lastName, LocalDate.of(1991, 5, 6), uniqueEmail("lina"));
    }

    @Test
    void assignmentResponsesCarryNoEmail() throws Exception {
        String admin = bearer(activeUser(Role.ADMIN));
        UserAccount doctor = doctor();
        Patient patient = patientWithEmail(uniqueName("Assign"));

        String created = mvc.perform(json(authed(post("/api/v1/assignments"), admin), Json.of(
                        "doctorId", doctor.getId().toString(), "patientId", patient.getId().toString())))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        Map<String, Object> view = JsonPath.read(created, "$.patient");
        assertThat(view.keySet()).containsExactlyInAnyOrderElementsOf(FIELDS);
        assertThat(created).doesNotContain("maskedEmail").doesNotContain("@");
        String id = JsonPath.read(created, "$.id");

        String list = mvc.perform(authed(get("/api/v1/assignments").param("patientId", patient.getId().toString()), admin))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat((Map<String, Object>) JsonPath.read(list, "$.content[0].patient")).containsOnlyKeys(FIELDS);

        String revoked = mvc.perform(authed(patch("/api/v1/assignments/" + id + "/revoke"), admin))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat((Map<String, Object>) JsonPath.read(revoked, "$.patient")).containsOnlyKeys(FIELDS);
    }

    @Test
    void theAssignmentPatientSearchReturnsTheSmallerViewToAdminsOnly() throws Exception {
        String admin = bearer(activeUser(Role.ADMIN));
        String lastName = uniqueName("Search");
        Patient patient = patientWithEmail(lastName);

        String page = mvc.perform(authed(get("/api/v1/assignments/patients").param("q", lastName), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].fileNumber").value(patient.getFileNumber()))
                .andExpect(jsonPath("$.content[0].birthDate").value("1991-05-06"))
                .andReturn().getResponse().getContentAsString();
        assertThat((Map<String, Object>) JsonPath.read(page, "$.content[0]")).containsOnlyKeys(FIELDS);
        assertThat(page).doesNotContain("maskedEmail");

        for (Role role : List.of(Role.DOCTOR, Role.SECRETARY, Role.PATIENT)) {
            UserAccount user = role == Role.DOCTOR ? doctor() : activeUser(role);
            mvc.perform(authed(get("/api/v1/assignments/patients").param("q", lastName), bearer(user))).andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/v1/assignments/patients").param("q", lastName)).andExpect(status().isUnauthorized());
    }

    @Test
    void theLinkingSearchIsUnchanged() throws Exception {
        String admin = bearer(activeUser(Role.ADMIN));
        String lastName = uniqueName("Linking");
        patientWithEmail(lastName);
        String page = mvc.perform(authed(get("/api/v1/admin/patients").param("q", lastName), admin))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat((Map<String, Object>) JsonPath.read(page, "$.content[0]")).containsOnlyKeys(
                "id", "fileNumber", "firstName", "lastName", "birthDate", "maskedEmail", "active", "linked");
        assertThat((String) JsonPath.read(page, "$.content[0].maskedEmail")).matches("l\\*\\*\\*@test\\.local");
    }
}
