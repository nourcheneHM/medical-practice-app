package com.cabinet.patient;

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
import com.cabinet.doctor.domain.DoctorPatientAssignment;
import com.cabinet.patient.domain.Patient;
import com.cabinet.support.IntegrationTest;
import com.cabinet.support.Json;
import com.cabinet.user.domain.UserAccount;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Who may see what (approved plan §5, §6): role matrix, exact field sets, doctor access through assignments. */
class PatientAccessIT extends IntegrationTest {

    private static final String PATIENTS = "/api/v1/patients";

    private Map<String, Object> body(MvcResult result) throws Exception {
        return read(result, "$");
    }

    @Test
    void doctorSeesOnlyAuthorizedPatientsAndOnlyTheirIdentity() throws Exception {
        UserAccount doctor = doctor();
        Patient patient = patientProfile();
        String url = PATIENTS + "/" + patient.getId();

        mvc.perform(authed(get(url), bearer(doctor)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        mvc.perform(authed(get(PATIENTS + "/" + UUID.randomUUID()), bearer(doctor)))
                .andExpect(status().isNotFound());   // same answer as for an existing, unauthorized patient

        DoctorPatientAssignment assignment = assign(doctor, patient);
        MvcResult ok = mvc.perform(authed(get(url), bearer(doctor))).andExpect(status().isOk()).andReturn();
        assertThat(body(ok).keySet()).containsExactlyInAnyOrder("id", "fileNumber", "firstName", "lastName",
                "birthDate");

        assignment.revoke(doctor.getId(), clock.instant());
        assignmentRepository.saveAndFlush(assignment);
        mvc.perform(authed(get(url), bearer(doctor))).andExpect(status().isNotFound());
    }

    @Test
    void archivedPatientsAreHiddenFromDoctors() throws Exception {
        UserAccount doctor = doctor();
        Patient patient = patientProfile();
        assign(doctor, patient);
        patient.setActive(false);
        patientRepository.saveAndFlush(patient);

        mvc.perform(authed(get(PATIENTS + "/" + patient.getId()), bearer(doctor))).andExpect(status().isNotFound());
        mvc.perform(authed(get("/api/v1/doctors/me/patients"), bearer(doctor)))
                .andExpect(jsonPath("$.content[*].id", not(hasItem(patient.getId().toString()))));
    }

    @Test
    void doctorListsOnlyTheirOwnPatients() throws Exception {
        UserAccount doctor = doctor();
        UserAccount otherDoctor = doctor();
        Patient mine = patientProfile();
        Patient theirs = patientProfile();
        assign(doctor, mine);
        assign(otherDoctor, theirs);

        MvcResult result = mvc.perform(authed(get("/api/v1/doctors/me/patients"), bearer(doctor)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(mine.getId().toString()))
                .andReturn();
        Map<String, Object> first = read(result, "$.content[0]");
        assertThat(first.keySet()).containsExactlyInAnyOrder("id", "fileNumber", "firstName", "lastName", "birthDate");
    }

    @Test
    void adminNeverReceivesAFullProfile() throws Exception {
        String admin = bearer(activeUser(Role.ADMIN));
        Patient patient = patientProfile("Hedi", uniqueName("Mansour"),
                LocalDate.of(1970, 1, 1), "hedi.mansour@example.tn");

        mvc.perform(authed(get(PATIENTS + "/" + patient.getId()), admin)).andExpect(status().isForbidden());
        mvc.perform(authed(get(PATIENTS), admin)).andExpect(status().isForbidden());

        MvcResult minimal = mvc.perform(authed(get("/api/v1/admin/patients").param("q", patient.getLastName()), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].maskedEmail").value("h***@example.tn"))
                .andReturn();
        Map<String, Object> view = read(minimal, "$.content[0]");
        assertThat(view.keySet()).containsExactlyInAnyOrder("id", "fileNumber", "firstName", "lastName", "birthDate",
                "maskedEmail", "active", "linked");
    }

    @Test
    void writeEndpointsAreForSecretariesOnly() throws Exception {
        Patient patient = patientProfile();
        String id = patient.getId().toString();
        List<Supplier<MockHttpServletRequestBuilder>> secretaryOnly = List.of(
                () -> get(PATIENTS),
                () -> json(post(PATIENTS), Json.of("firstName", "A", "lastName", "B", "birthDate", "1990-01-01",
                        "consentRecorded", true)),
                () -> json(put(PATIENTS + "/" + id), Json.of("firstName", "A", "lastName", "B",
                        "birthDate", "1990-01-01")),
                () -> json(patch(PATIENTS + "/" + id + "/active"), Json.of("active", false)));

        UserAccount doctor = doctor();
        assign(doctor, patient);
        for (UserAccount user : new UserAccount[] {activeUser(Role.PATIENT), doctor, activeUser(Role.ADMIN)}) {
            for (Supplier<MockHttpServletRequestBuilder> request : secretaryOnly) {
                mvc.perform(authed(request.get(), bearer(user)))
                        .andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
            }
        }
        for (Supplier<MockHttpServletRequestBuilder> request : secretaryOnly) {
            mvc.perform(request.get()).andExpect(status().isUnauthorized());
        }
    }

    @Test
    void aPatientSeesOnlyTheirOwnProfile() throws Exception {
        UserAccount account = activeUser(Role.PATIENT);
        Patient own = patientProfile();
        own.linkTo(account.getId());
        patientRepository.saveAndFlush(own);
        Patient other = patientProfile();

        MvcResult result = mvc.perform(authed(get(PATIENTS + "/" + own.getId()), bearer(account)))
                .andExpect(status().isOk()).andReturn();
        assertThat(body(result).keySet()).containsExactlyInAnyOrder("id", "fileNumber", "firstName", "lastName",
                "birthDate", "phone", "email", "addressLine", "city", "postalCode", "active");
        mvc.perform(authed(get(PATIENTS + "/" + other.getId()), bearer(account))).andExpect(status().isNotFound());

        mvc.perform(json(authed(put(PATIENTS + "/me"), bearer(account)),
                        Json.of("phone", "+21622233344", "addressLine", "5 avenue Habib Bourguiba", "city", "Sousse",
                                "postalCode", "4000", "firstName", "Ignored")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.city").value("Sousse"))
                .andExpect(jsonPath("$.firstName").value(own.getFirstName()));
        mvc.perform(json(authed(put(PATIENTS + "/me"), bearer(account)), Json.of("phone", "0612345678")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void staffCannotUseThePatientSelfEndpoints() throws Exception {
        for (Role role : new Role[] {Role.SECRETARY, Role.DOCTOR, Role.ADMIN}) {
            mvc.perform(authed(get(PATIENTS + "/me"), bearer(activeUser(role)))).andExpect(status().isForbidden());
        }
    }
}
