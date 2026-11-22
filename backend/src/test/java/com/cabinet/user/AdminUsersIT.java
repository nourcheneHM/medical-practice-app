package com.cabinet.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.mail.EmailMessage;
import com.cabinet.common.security.Role;
import com.cabinet.support.IntegrationTest;
import com.cabinet.support.Json;
import com.cabinet.support.RecordingEmailSender;
import com.cabinet.user.domain.UserAccount;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

class AdminUsersIT extends IntegrationTest {

    private static final String USERS = "/api/v1/users";

    private MvcResult createStaff(UserAccount admin, String email, String role) throws Exception {
        return mvc.perform(json(authed(post(USERS), bearer(admin)),
                Json.of("email", email, "firstName", "Karim", "lastName", "Haddad", "role", role))).andReturn();
    }

    // ---------------------------------------------------------------- authorization matrix

    @Test
    void onlyAdminsReachUserManagementAndSettings() throws Exception {
        UserAccount target = activeUser(Role.DOCTOR);
        String id = target.getId().toString();
        // Fresh builders for every request (a builder accumulates headers).
        List<Supplier<MockHttpServletRequestBuilder>> adminOnly = List.of(
                () -> get(USERS),
                () -> get(USERS + "/" + id),
                () -> json(post(USERS),
                        Json.of("email", uniqueEmail("m"), "firstName", "A", "lastName", "B", "role", "DOCTOR")),
                () -> json(patch(USERS + "/" + id), Json.of("firstName", "Nouveau")),
                () -> json(patch(USERS + "/" + id + "/role"), Json.of("role", "SECRETARY")),
                () -> json(patch(USERS + "/" + id + "/enabled"), Json.of("enabled", true)),
                () -> get("/api/v1/settings"),
                () -> json(put("/api/v1/settings"), Json.of("practiceName", "Cabinet")));

        for (Role role : new Role[] {Role.PATIENT, Role.DOCTOR, Role.SECRETARY}) {
            String bearer = bearer(activeUser(role));
            for (Supplier<MockHttpServletRequestBuilder> request : adminOnly) {
                mvc.perform(authed(request.get(), bearer))
                        .andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
            }
        }
        for (Supplier<MockHttpServletRequestBuilder> request : adminOnly) {
            mvc.perform(request.get()).andExpect(status().isUnauthorized());
        }
        String admin = bearer(activeUser(Role.ADMIN));
        for (int i = 0; i < adminOnly.size(); i++) {
            int status = mvc.perform(authed(adminOnly.get(i).get(), admin)).andReturn().getResponse().getStatus();
            assertThat(status).as("admin request #%d", i).isBetween(200, 201);
        }
    }

    @Test
    void everyRoleCanReadAndEditItsOwnAccount() throws Exception {
        for (Role role : Role.values()) {
            UserAccount user = activeUser(role);
            mvc.perform(authed(get(USERS + "/me"), bearer(user)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(user.getId().toString()))
                    .andExpect(jsonPath("$.passwordSet").value(true));
            mvc.perform(json(authed(put(USERS + "/me"), bearer(user)),
                            Json.of("firstName", "  Léa ", "lastName", "Dupont-Martin", "phone", "+21698765432")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.firstName").value("Léa"))
                    .andExpect(jsonPath("$.email").value(user.getEmail()));
        }
    }

    @Test
    void profileEditsValidateNamesAndPhone() throws Exception {
        String bearer = bearer(activeUser(Role.PATIENT));
        String[][] invalid = {{"", "Nom", "+21698765432"}, {"   ", "Nom", null}, {"x".repeat(101), "Nom", null},
                {"1234", "Nom", null}, {"Prénom", "Nom", "98765432"}};
        for (String[] c : invalid) {
            mvc.perform(json(authed(put(USERS + "/me"), bearer), Json.of("firstName", c[0], "lastName", c[1],
                            "phone", c[2])))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        mvc.perform(json(authed(put(USERS + "/me"), bearer), Json.of("lastName", "Nom")))
                .andExpect(status().isBadRequest());
    }

    // ---------------------------------------------------------------- staff creation and setup link

    @Test
    void createdStaffIsPendingUntilTheSetupLinkIsUsed() throws Exception {
        UserAccount admin = activeUser(Role.ADMIN);
        String email = uniqueEmail("staff");

        MvcResult created = createStaff(admin, email, "DOCTOR");
        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        assertThat(created.getResponse().getHeader("Location")).startsWith("/api/v1/users/");
        assertThat((Boolean) read(created, "$.passwordSet")).isFalse();
        assertThat((Boolean) read(created, "$.emailVerified")).isFalse();
        assertThat((String) read(created, "$.role")).isEqualTo("DOCTOR");

        EmailMessage setup = mail.awaitFirst(email);
        assertThat(setup.body()).contains("&setup=1", "24 heures");
        String token = RecordingEmailSender.tokenOf(setup);

        // A pending account cannot log in with any password, not even the token.
        for (String attempt : new String[] {PASSWORD, token, "x"}) {
            assertThat(login(email, attempt).getResponse().getStatus()).isEqualTo(401);
        }
        mvc.perform(json(post("/api/v1/auth/login"), Json.of("email", email, "password", "")))
                .andExpect(status().isBadRequest());

        mvc.perform(json(post("/api/v1/auth/reset-password"), Json.of("token", token, "newPassword", PASSWORD)))
                .andExpect(status().isNoContent());
        mvc.perform(json(post("/api/v1/auth/reset-password"), Json.of("token", token, "newPassword", PASSWORD)))
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));

        UserAccount activated = users.findByEmail(email.toLowerCase()).orElseThrow();
        assertThat(activated.isEmailVerified()).isTrue();
        assertThat(activated.isPasswordSet()).isTrue();
        assertThat(login(email, PASSWORD).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void creationRules() throws Exception {
        UserAccount admin = activeUser(Role.ADMIN);
        UserAccount existing = activeUser(Role.PATIENT);

        MvcResult duplicate = createStaff(admin, existing.getEmail().toUpperCase(), "SECRETARY");
        assertThat(duplicate.getResponse().getStatus()).isEqualTo(409);
        assertThat((String) read(duplicate, "$.code")).isEqualTo("EMAIL_ALREADY_EXISTS");

        MvcResult patient = createStaff(admin, uniqueEmail("p"), "PATIENT");
        assertThat(patient.getResponse().getStatus()).isEqualTo(400);
        assertThat((String) read(patient, "$.code")).isEqualTo("VALIDATION_FAILED");

        MvcResult badRole = createStaff(admin, uniqueEmail("p"), "SUPERUSER");
        assertThat(badRole.getResponse().getStatus()).isEqualTo(400);

        mvc.perform(json(authed(post(USERS), bearer(admin)),
                        Json.of("email", uniqueEmail("n"), "firstName", "1234", "lastName", "", "role", "DOCTOR")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].field", hasItem("firstName")))
                .andExpect(jsonPath("$.errors[*].field", hasItem("lastName")));
    }

    // ---------------------------------------------------------------- role, enable, self-protection

    @Test
    void adminsCannotDisableOrDemoteThemselves() throws Exception {
        UserAccount admin = activeUser(Role.ADMIN);
        String self = USERS + "/" + admin.getId();

        mvc.perform(json(authed(patch(self + "/enabled"), bearer(admin)), Json.of("enabled", false)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CANNOT_MODIFY_SELF"));
        mvc.perform(json(authed(patch(self + "/role"), bearer(admin)), Json.of("role", "DOCTOR")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CANNOT_MODIFY_SELF"));
        assertThat(reload(admin).isEnabled()).isTrue();
        assertThat(reload(admin).getRole()).isEqualTo(Role.ADMIN);
    }

    @Test
    void rolesChangeOnlyAmongStaff() throws Exception {
        UserAccount admin = activeUser(Role.ADMIN);
        UserAccount patient = activeUser(Role.PATIENT);
        UserAccount doctor = activeUser(Role.DOCTOR);

        mvc.perform(json(authed(patch(USERS + "/" + patient.getId() + "/role"), bearer(admin)),
                        Json.of("role", "DOCTOR")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ROLE_CHANGE_NOT_ALLOWED"));
        mvc.perform(json(authed(patch(USERS + "/" + doctor.getId() + "/role"), bearer(admin)),
                        Json.of("role", "PATIENT")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ROLE_CHANGE_NOT_ALLOWED"));
        mvc.perform(json(authed(patch(USERS + "/" + doctor.getId() + "/role"), bearer(admin)),
                        Json.of("role", "SECRETARY")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("SECRETARY"));
    }

    @Test
    void unknownUserIs404() throws Exception {
        mvc.perform(authed(get(USERS + "/" + UUID.randomUUID()), bearer(activeUser(Role.ADMIN))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    // ---------------------------------------------------------------- listing

    @Test
    void listingFiltersSearchesAndPages() throws Exception {
        UserAccount admin = activeUser(Role.ADMIN);
        String marker = "Zz" + UUID.randomUUID().toString().substring(0, 6).replaceAll("[0-9-]", "q");
        UserAccount first = users.saveAndFlush(UserAccount.create(uniqueEmail("list"), "h", Role.SECRETARY, marker, "Un"));
        UserAccount second = users.saveAndFlush(UserAccount.create(uniqueEmail("list"), "h", Role.SECRETARY, marker, "Deux"));

        mvc.perform(authed(get(USERS).param("q", marker.toLowerCase()).param("size", "1"), bearer(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.size").value(1))
                .andExpect(jsonPath("$.content[0].id").value(second.getId().toString()));   // newest first
        mvc.perform(authed(get(USERS).param("q", marker).param("page", "1").param("size", "1"), bearer(admin)))
                .andExpect(jsonPath("$.content[0].id").value(first.getId().toString()));

        mvc.perform(authed(get(USERS).param("role", "SECRETARY").param("enabled", "true"), bearer(admin)))
                .andExpect(jsonPath("$.content[*].role", everyItem(is("SECRETARY"))));
        mvc.perform(authed(get(USERS).param("q", "%"), bearer(admin)))
                .andExpect(status().isOk());   // LIKE wildcards are escaped
        mvc.perform(authed(get(USERS).param("size", "101"), bearer(admin)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(authed(get(USERS).param("role", "KING"), bearer(admin)))
                .andExpect(status().isBadRequest());
    }

    // ---------------------------------------------------------------- settings

    @Test
    void settingsCanBeReadAndReplacedByAnAdmin() throws Exception {
        UserAccount admin = activeUser(Role.ADMIN);
        mvc.perform(json(authed(put("/api/v1/settings"), bearer(admin)), Json.of("practiceName", " Cabinet Test ",
                        "practiceAddress", "1 rue de Tunis", "practicePhone", "+216 71 123 456")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.practiceName").value("Cabinet Test"));
        mvc.perform(authed(get("/api/v1/settings"), bearer(admin)))
                .andExpect(jsonPath("$.practiceAddress").value("1 rue de Tunis"))
                .andExpect(jsonPath("$.practicePhone").value("+216 71 123 456"));
        assertThat(jdbc.queryForObject("select updated_by from system_setting where key = 'practice_name'",
                UUID.class)).isEqualTo(admin.getId());

        mvc.perform(json(authed(put("/api/v1/settings"), bearer(admin)), Json.of("practicePhone", "call me")))
                .andExpect(status().isBadRequest());
        mvc.perform(json(authed(put("/api/v1/settings"), bearer(admin)), Json.of("practiceName", "")))
                .andExpect(jsonPath("$.practiceName").doesNotExist());
    }
}
