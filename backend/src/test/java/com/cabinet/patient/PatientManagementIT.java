package com.cabinet.patient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.security.Role;
import com.cabinet.support.IntegrationTest;
import com.cabinet.support.Json;
import com.cabinet.user.domain.UserAccount;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/** Secretary management of administrative patient profiles (approved plan §2, §7, §8). */
class PatientManagementIT extends IntegrationTest {

    private static final String PATIENTS = "/api/v1/patients";

    private String secretary;
    private UserAccount secretaryUser;

    @BeforeEach
    void secretary() {
        secretaryUser = activeUser(Role.SECRETARY);
        secretary = bearer(secretaryUser);
    }

    private static String uniqueLastName() {
        return uniqueName("Nom");
    }

    private ResultActions create(String firstName, String lastName, String birthDate, Object... extra) throws Exception {
        Object[] base = {"firstName", firstName, "lastName", lastName, "birthDate", birthDate, "consentRecorded", true};
        Object[] all = new Object[base.length + extra.length];
        System.arraycopy(base, 0, all, 0, base.length);
        System.arraycopy(extra, 0, all, base.length, extra.length);
        return mvc.perform(json(authed(post(PATIENTS), secretary), Json.of(all)));
    }

    @Test
    void createAssignsAFileNumberAndRecordsTheSecretarysConsent() throws Exception {
        MvcResult result = create("Amira", uniqueLastName(), "1990-05-17", "phone", "+21612345678",
                "email", "Amira@Example.TN", "addressLine", "1 rue de Tunis", "city", "Tunis", "postalCode", "1000")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fileNumber").value(org.hamcrest.Matchers.matchesPattern("P-\\d{6,}")))
                .andExpect(jsonPath("$.email").value("amira@example.tn"))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.linked").value(false))
                .andReturn();
        String id = read(result, "$.id");
        assertThat(result.getResponse().getHeader("Location")).isEqualTo(PATIENTS + "/" + id);

        Map<String, Object> consent = jdbc.queryForMap(
                "select type, policy_version, recorded_by, user_id from consent where patient_id = ?::uuid", id);
        assertThat(consent.get("type")).isEqualTo("DATA_PROCESSING");
        assertThat(consent.get("policy_version")).isEqualTo("1.0");
        assertThat(consent.get("recorded_by")).isEqualTo(secretaryUser.getId());
        assertThat(consent.get("user_id")).isNull();
    }

    @Test
    void fileNumbersAreUniqueAndCannotBeChanged() throws Exception {
        String a = read(create("Un", uniqueLastName(), "1970-01-01").andReturn(), "$.fileNumber");
        String b = read(create("Deux", uniqueLastName(), "1970-01-01").andReturn(), "$.fileNumber");
        assertThat(a).isNotEqualTo(b);

        assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> jdbc.update(
                "update patient set file_number = 'P-999999' where file_number = ?", a)))
                .hasMessageContaining("cannot be changed");
    }

    @Test
    void consentAndRequiredFieldsAreValidated() throws Exception {
        String last = uniqueLastName();
        Object[][] invalid = {
                {"consentRecorded", false}, {"birthDate", null}, {"birthDate", "1899-12-31"}, {"birthDate", "2999-01-01"},
                {"firstName", ""}, {"lastName", "123"}, {"phone", "21612345678"}, {"email", "not-an-email"},
                {"postalCode", "10<00"}};
        for (Object[] field : invalid) {
            Map<String, Object> body = new java.util.LinkedHashMap<>(Map.of("firstName", "Amira", "lastName", last,
                    "birthDate", "1990-05-17", "consentRecorded", true));
            body.put((String) field[0], field[1]);
            mvc.perform(json(authed(post(PATIENTS), secretary), Json.of(body)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        mvc.perform(json(authed(post(PATIENTS), secretary),
                        Json.of("firstName", "Amira", "lastName", last, "birthDate", "1990-05-17")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].field", hasItem("consentRecorded")));
        assertThat(jdbc.queryForObject("select count(*) from patient where last_name = ?", Integer.class, last)).isZero();
    }

    @Test
    void duplicatesNeedAnExplicitConfirmation() throws Exception {
        String last = uniqueLastName();
        String first = read(create("Sami", last, "1980-02-02").andReturn(), "$.fileNumber");

        create("SAMI", " " + last.toUpperCase() + " ", "1980-02-02")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_PATIENT"))
                .andExpect(jsonPath("$.duplicateFileNumbers[0]").value(first));
        create("Sami", last, "1980-02-03").andExpect(status().isCreated());   // other birth date: no duplicate
        create("Sami", last, "1980-02-02", "confirmDuplicate", true).andExpect(status().isCreated());
    }

    @Test
    void updateKeepsTheBirthDateRequiredAndChecksDuplicates() throws Exception {
        String last = uniqueLastName();
        create("Leila", last, "1975-07-07").andExpect(status().isCreated());
        String id = read(create("Leila", last, "1975-07-08").andReturn(), "$.id");

        mvc.perform(json(authed(put(PATIENTS + "/" + id), secretary),
                        Json.of("firstName", "Leila", "lastName", last, "birthDate", null)))
                .andExpect(status().isBadRequest());
        mvc.perform(json(authed(put(PATIENTS + "/" + id), secretary),
                        Json.of("firstName", "Leïla", "lastName", last, "birthDate", "1975-07-07")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_PATIENT"));
        mvc.perform(json(authed(put(PATIENTS + "/" + id), secretary),
                        Json.of("firstName", "Leila", "lastName", last, "birthDate", "1975-07-08",
                                "phone", "+21698765432", "city", "Sfax")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.city").value("Sfax"))
                .andExpect(jsonPath("$.phone").value("+21698765432"));
    }

    @Test
    void searchArchiveAndRestoreButNeverDelete() throws Exception {
        String last = uniqueLastName();
        MvcResult created = create("Karim", last, "1960-10-10", "phone", "+21655512345", "email",
                last.toLowerCase() + "@example.tn").andReturn();
        String id = read(created, "$.id");
        String fileNumber = read(created, "$.fileNumber");

        for (String q : new String[] {last.toLowerCase(), "karim", fileNumber.toLowerCase(), "+2165551",
                last.toLowerCase() + "@example"}) {
            mvc.perform(authed(get(PATIENTS).param("q", q), secretary))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content[*].id", hasItem(id)));
        }

        mvc.perform(json(authed(patch(PATIENTS + "/" + id + "/active"), secretary), Json.of("active", false)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false));
        mvc.perform(authed(get(PATIENTS).param("q", last), secretary))
                .andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(authed(get(PATIENTS).param("q", last).param("active", "false"), secretary))
                .andExpect(jsonPath("$.content[0].id").value(id));
        mvc.perform(json(authed(patch(PATIENTS + "/" + id + "/active"), secretary), Json.of("active", true)))
                .andExpect(jsonPath("$.active").value(true));

        mvc.perform(authed(delete(PATIENTS + "/" + id), secretary)).andExpect(status().isMethodNotAllowed());
        assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> {
            try (var c = connectAs(APP); var st = c.createStatement()) {
                st.execute("delete from patient where id = '" + id + "'");
            }
        })).hasMessageContaining("permission denied");
    }

    @Test
    void secretaryViewHasExactlyTheAdministrativeFields() throws Exception {
        String id = read(create("Nadia", uniqueLastName(), "1999-09-09").andReturn(), "$.id");
        MvcResult result = mvc.perform(authed(get(PATIENTS + "/" + id), secretary)).andReturn();

        Map<String, Object> body = read(result, "$");
        assertThat(body.keySet()).containsExactlyInAnyOrder("id", "fileNumber", "firstName", "lastName", "birthDate",
                "phone", "email", "addressLine", "city", "postalCode", "active", "linked", "createdAt", "updatedAt");
    }
}
