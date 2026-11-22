package com.cabinet.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.security.Role;
import com.cabinet.support.IntegrationTest;
import com.cabinet.support.Json;
import com.cabinet.user.domain.UserAccount;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/** token_version: which events end which sessions (plan §2). */
class SessionInvalidationIT extends IntegrationTest {

    private static final String ME = "/api/v1/users/me";

    private int statusOf(String bearer) throws Exception {
        return mvc.perform(authed(get(ME), bearer)).andReturn().getResponse().getStatus();
    }

    @Test
    void passwordChangeEndsOtherSessionsAndReturnsAWorkingToken() throws Exception {
        UserAccount user = activeUser(Role.PATIENT);
        String laptop = loginBearer(user.getEmail(), PASSWORD);
        String phone = loginBearer(user.getEmail(), PASSWORD);

        MvcResult changed = mvc.perform(json(authed(put(ME + "/password"), laptop),
                        Json.of("currentPassword", PASSWORD, "newPassword", "Changed-pass-55")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andReturn();
        String fresh = "Bearer " + read(changed, "$.accessToken");

        assertThat(statusOf(phone)).as("other session").isEqualTo(401);
        assertThat(statusOf(laptop)).as("the old token of the current session").isEqualTo(401);
        assertThat(statusOf(fresh)).as("new token").isEqualTo(200);
        assertThat(login(user.getEmail(), "Changed-pass-55").getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void passwordChangeRulesGive400WithoutLoggingOut() throws Exception {
        UserAccount user = activeUser(Role.DOCTOR);
        String session = loginBearer(user.getEmail(), PASSWORD);

        mvc.perform(json(authed(put(ME + "/password"), session),
                        Json.of("currentPassword", "Wrong-password-1", "newPassword", "Changed-pass-55")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_CURRENT_PASSWORD"));
        mvc.perform(json(authed(put(ME + "/password"), session),
                        Json.of("currentPassword", PASSWORD, "newPassword", PASSWORD)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("newPassword"));
        mvc.perform(json(authed(put(ME + "/password"), session),
                        Json.of("currentPassword", PASSWORD, "newPassword", "weak")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        assertThat(statusOf(session)).isEqualTo(200);
        assertThat(reload(user).getFailedLoginCount()).as("does not count toward the login lockout").isZero();
    }

    @Test
    void disablingEndsSessionsAndReEnablingDoesNotReviveThem() throws Exception {
        UserAccount admin = activeUser(Role.ADMIN);
        UserAccount user = activeUser(Role.SECRETARY);
        String session = loginBearer(user.getEmail(), PASSWORD);
        String adminBearer = bearer(admin);

        mvc.perform(json(authed(patch("/api/v1/users/" + user.getId() + "/enabled"), adminBearer),
                Json.of("enabled", false))).andExpect(status().isOk());
        assertThat(statusOf(session)).isEqualTo(401);

        mvc.perform(json(authed(patch("/api/v1/users/" + user.getId() + "/enabled"), adminBearer),
                Json.of("enabled", true))).andExpect(status().isOk());
        assertThat(statusOf(session)).as("old token stays dead").isEqualTo(401);
        assertThat(statusOf(loginBearer(user.getEmail(), PASSWORD))).isEqualTo(200);
    }

    @Test
    void roleChangeTakesEffectImmediatelyWithoutEndingTheSession() throws Exception {
        UserAccount admin = activeUser(Role.ADMIN);
        UserAccount user = activeUser(Role.DOCTOR);
        String session = loginBearer(user.getEmail(), PASSWORD);

        mvc.perform(authed(get("/api/v1/users"), session)).andExpect(status().isForbidden());
        mvc.perform(json(authed(patch("/api/v1/users/" + user.getId() + "/role"), bearer(admin)),
                Json.of("role", "ADMIN"))).andExpect(status().isOk());

        mvc.perform(authed(get("/api/v1/users"), session)).andExpect(status().isOk());
        mvc.perform(authed(get(ME), session)).andExpect(jsonPath("$.role").value("ADMIN"));
    }
}
