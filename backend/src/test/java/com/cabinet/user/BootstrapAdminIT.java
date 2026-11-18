package com.cabinet.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.security.Role;
import com.cabinet.support.IntegrationTest;
import com.cabinet.support.Json;
import com.cabinet.user.domain.UserAccount;
import com.cabinet.user.service.BootstrapAdminService;
import com.cabinet.user.service.BootstrapAdminService.Outcome;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

/**
 * Bootstrap rules. The shared test database already contains admins created by other tests, so the
 * "empty database" cases run in a rolled-back test transaction where every admin is temporarily demoted.
 */
class BootstrapAdminIT extends IntegrationTest {

    private static final String BOOT_PASSWORD = "Bootstrap-pass-1";

    @Autowired
    private BootstrapAdminService bootstrap;

    private void withoutAnyAdmin() {
        jdbc.update("update users set role = 'DOCTOR' where role = 'ADMIN'");
    }

    @Test
    @Transactional
    void createsTheFirstAdminOnADatabaseWithoutAdmin() {
        withoutAnyAdmin();
        String email = uniqueEmail("Boot");

        assertThat(bootstrap.bootstrap(email, BOOT_PASSWORD)).isEqualTo(Outcome.CREATED);

        UserAccount admin = users.findByEmail(email.toLowerCase()).orElseThrow();
        assertThat(admin.getRole()).isEqualTo(Role.ADMIN);
        assertThat(admin.getFirstName()).isEqualTo("Administrateur");
        assertThat(admin.getLastName()).isEqualTo("Initial");
        assertThat(admin.isEmailVerified()).isTrue();
        assertThat(admin.isMustChangePassword()).isTrue();
        assertThat(admin.getTokenVersion()).isZero();
        assertThat(encoder.matches(BOOT_PASSWORD, admin.getPasswordHash())).isTrue();

        // Running again (configuration left in place) does nothing.
        assertThat(bootstrap.bootstrap(uniqueEmail("again"), BOOT_PASSWORD)).isEqualTo(Outcome.ADMIN_EXISTS);
    }

    @Test
    @Transactional
    void aDisabledAdminStillCounts() {
        withoutAnyAdmin();
        UserAccount disabled = activeUser(Role.ADMIN);
        disabled.setEnabled(false);
        users.saveAndFlush(disabled);

        assertThat(bootstrap.bootstrap(uniqueEmail("boot"), BOOT_PASSWORD)).isEqualTo(Outcome.ADMIN_EXISTS);
    }

    @Test
    @Transactional
    void anExistingNonAdminAccountIsNeverPromotedOrChanged() {
        withoutAnyAdmin();
        UserAccount patient = activeUser(Role.PATIENT);
        String hashBefore = patient.getPasswordHash();

        assertThat(bootstrap.bootstrap(patient.getEmail().toUpperCase(), BOOT_PASSWORD)).isEqualTo(Outcome.EMAIL_TAKEN);

        UserAccount after = reload(patient);
        assertThat(after.getRole()).isEqualTo(Role.PATIENT);
        assertThat(after.getPasswordHash()).isEqualTo(hashBefore);
        assertThat(users.existsByRole(Role.ADMIN)).isFalse();
    }

    @Test
    void notConfiguredDoesNothing() {
        assertThat(bootstrap.bootstrap(null, null)).isEqualTo(Outcome.NOT_CONFIGURED);
        assertThat(bootstrap.bootstrap("", "")).isEqualTo(Outcome.NOT_CONFIGURED);
    }

    /** Server-side enforcement of the forced change, on every endpoint except the two allowed ones. */
    @Test
    void forcedPasswordChangeBlocksEverythingUntilThePasswordIsChanged() throws Exception {
        UserAccount admin = users.saveAndFlush(
                UserAccount.bootstrapAdmin(uniqueEmail("forced"), encoder.encode(BOOT_PASSWORD)));
        MvcResult login = login(admin.getEmail(), BOOT_PASSWORD);
        assertThat((Boolean) read(login, "$.user.mustChangePassword")).isTrue();
        String session = "Bearer " + read(login, "$.accessToken");

        for (String path : new String[] {"/api/v1/users", "/api/v1/settings", "/api/v1/users/" + admin.getId()}) {
            mvc.perform(authed(get(path), session))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("PASSWORD_CHANGE_REQUIRED"));
        }
        mvc.perform(json(authed(put("/api/v1/users/me"), session), Json.of("firstName", "A", "lastName", "B")))
                .andExpect(jsonPath("$.code").value("PASSWORD_CHANGE_REQUIRED"));
        mvc.perform(authed(get("/api/v1/users/me"), session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mustChangePassword").value(true));

        MvcResult changed = mvc.perform(json(authed(put("/api/v1/users/me/password"), session),
                        Json.of("currentPassword", BOOT_PASSWORD, "newPassword", "Admin-chosen-77")))
                .andExpect(status().isOk())
                .andReturn();
        String fresh = "Bearer " + read(changed, "$.accessToken");

        mvc.perform(authed(get("/api/v1/users"), fresh)).andExpect(status().isOk());
        mvc.perform(authed(get("/api/v1/users/me"), fresh)).andExpect(jsonPath("$.mustChangePassword").value(false));
        mvc.perform(authed(get("/api/v1/users/me"), session)).andExpect(status().isUnauthorized());
    }
}
