package com.cabinet.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.security.Role;
import com.cabinet.support.IntegrationTest;
import com.cabinet.support.Json;
import com.cabinet.support.RecordingEmailSender;
import com.cabinet.user.domain.UserAccount;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/**
 * OBS-09/18 (approved C3): POST /auth/reset-password/check tells whether a reset or staff set-up link would be accepted,
 * without consuming it, with one generic answer for every unusable link, no login and no account information.
 */
class ResetLinkCheckIT extends IntegrationTest {

    private static final String NEW_PASSWORD = "Brand-new-pass-9";

    private String requestResetLink(String email) throws Exception {
        int before = mail.sentTo(email).size();
        mvc.perform(json(post("/api/v1/auth/forgot-password"), Json.of("email", email))).andExpect(status().isAccepted());
        return RecordingEmailSender.tokenOf(mail.awaitNth(email, before + 1));
    }

    private ResultActions check(String token) throws Exception {
        return mvc.perform(json(post("/api/v1/auth/reset-password/check"), Json.of("token", token)));
    }

    private ResultActions reset(String token) throws Exception {
        return mvc.perform(json(post("/api/v1/auth/reset-password"), Json.of("token", token, "newPassword", NEW_PASSWORD)));
    }

    private Map<String, Object> state(UserAccount user) {
        return jdbc.queryForMap("SELECT token_version, failed_login_count, password_hash, email_verified FROM users WHERE id = ?",
                user.getId());
    }

    @Test
    void aUsableLinkAnswers204AndIsNotConsumed() throws Exception {
        UserAccount user = activeUser(Role.PATIENT);
        String token = requestResetLink(user.getEmail());
        Map<String, Object> before = state(user);

        MvcResult first = check(token).andExpect(status().isNoContent()).andReturn();
        assertThat(first.getResponse().getContentAsString()).isEmpty();
        check(token).andExpect(status().isNoContent());   // checking twice is fine
        assertThat(state(user)).isEqualTo(before);          // nothing about the account changed
        assertThat(count("SELECT count(*) FROM verification_token WHERE user_id = ? AND used_at IS NULL", user)).isEqualTo(1);

        reset(token).andExpect(status().isNoContent());     // still usable after the checks
        check(token).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
    }

    @Test
    void usedExpiredAndUnknownLinksGetTheSameGenericAnswer() throws Exception {
        UserAccount user = activeUser(Role.SECRETARY);
        String used = requestResetLink(user.getEmail());
        reset(used).andExpect(status().isNoContent());
        clock.advance(Duration.ofSeconds(61));   // past the resend cooldown
        String expired = requestResetLink(user.getEmail());
        clock.advance(Duration.ofMinutes(61));

        String usedBody = check(used).andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();
        String expiredBody = check(expired).andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();
        String unknownBody = check("x".repeat(43)).andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();
        for (String body : new String[] {usedBody, expiredBody, unknownBody}) {
            assertThat(body).contains("\"code\":\"INVALID_TOKEN\"")
                    .doesNotContain(user.getEmail()).doesNotContain(user.getId().toString()).doesNotContain(user.getFirstName());
        }
        assertThat(expiredBody).isEqualTo(unknownBody);
        assertThat(usedBody).isEqualTo(unknownBody);
    }

    @Test
    void aStaffSetUpLinkCanBeCheckedWithoutLoggingIn() throws Exception {
        String admin = bearer(activeUser(Role.ADMIN));
        String email = uniqueEmail("setup");
        mvc.perform(json(authed(post("/api/v1/users"), admin), Json.of("email", email, "firstName", "Nadia", "lastName", "Testeur",
                "role", "SECRETARY"))).andExpect(status().isCreated());
        String token = RecordingEmailSender.tokenOf(mail.awaitFirst(email));

        check(token).andExpect(status().isNoContent());   // no Authorization header
        reset(token).andExpect(status().isNoContent());
        assertThat(login(email, NEW_PASSWORD).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void aMissingTokenIsAValidationError() throws Exception {
        mvc.perform(json(post("/api/v1/auth/reset-password/check"), "{}")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        check("x".repeat(129)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    private int count(String sql, UserAccount user) {
        return jdbc.queryForObject(sql, Integer.class, user.getId());
    }
}
