package com.cabinet.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.mail.EmailMessage;
import com.cabinet.common.security.Role;
import com.cabinet.support.IntegrationTest;
import com.cabinet.support.Json;
import com.cabinet.support.RecordingEmailSender;
import com.cabinet.user.domain.UserAccount;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

class RegistrationIT extends IntegrationTest {

    private static final String REGISTER = "/api/v1/auth/register";

    private static String body(String email, String password, Object firstName, Object lastName, Object birthDate,
                               Object phone, Object consent) {
        return Json.of("email", email, "password", password, "firstName", firstName, "lastName", lastName,
                "birthDate", birthDate, "phone", phone, "consent", consent);
    }

    private ResultActions register(String body) throws Exception {
        return mvc.perform(json(post(REGISTER), body));
    }

    private String registerValid(String email) throws Exception {
        register(body(email, PASSWORD, "Amira", "Ben Salah", "1990-05-17", "+21612345678", true))
                .andExpect(status().isAccepted());
        return RecordingEmailSender.tokenOf(mail.awaitFirst(email));
    }

    @Test
    void registrationCreatesAnUnverifiedPatientWithConsentAndAHashedLink() throws Exception {
        String email = uniqueEmail("Reg");
        String token = registerValid(email);

        UserAccount user = users.findByEmail(email.toLowerCase()).orElseThrow();
        assertThat(user.getRole()).isEqualTo(Role.PATIENT);
        assertThat(user.isEmailVerified()).isFalse();
        assertThat(user.getPasswordHash()).startsWith("$argon2id$");
        assertThat(user.getRegistrationBirthDate()).isEqualTo(LocalDate.of(1990, 5, 17));
        assertThat(user.getPhone()).isEqualTo("+21612345678");
        assertThat(user.isPhoneVerified()).isFalse();

        Map<String, Object> consent = jdbc.queryForMap(
                "select type, policy_version, recorded_by, granted_at from consent where user_id = ?", user.getId());
        assertThat(consent.get("type")).isEqualTo("DATA_PROCESSING");
        assertThat(consent.get("policy_version")).isEqualTo("1.0");
        assertThat(consent.get("recorded_by")).isEqualTo(user.getId());

        // Only the SHA-256 hash of the link token is stored.
        String storedHash = jdbc.queryForObject(
                "select token_hash from verification_token where user_id = ? and type = 'EMAIL_VERIFY'",
                String.class, user.getId());
        assertThat(storedHash).hasSize(64).isNotEqualTo(token).doesNotContain(token);
        assertThat(jdbc.queryForObject("select count(*) from verification_token where token_hash = ?",
                Integer.class, token)).isZero();
    }

    @Test
    void verificationLinkWorksOnceAndUnlocksLogin() throws Exception {
        String email = uniqueEmail("verify");
        String token = registerValid(email);

        mvc.perform(json(post("/api/v1/auth/login"), Json.of("email", email, "password", PASSWORD)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("EMAIL_NOT_VERIFIED"));

        mvc.perform(json(post("/api/v1/auth/verify-email"), Json.of("token", token)))
                .andExpect(status().isNoContent());
        mvc.perform(json(post("/api/v1/auth/verify-email"), Json.of("token", token)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));

        mvc.perform(json(post("/api/v1/auth/login"), Json.of("email", email.toUpperCase(), "password", PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.user.role").value("PATIENT"))
                .andExpect(jsonPath("$.user.emailVerified").value(true))
                .andExpect(jsonPath("$.user.mustChangePassword").value(false));
    }

    @Test
    void expiredOrUnknownVerificationLinkIsRejected() throws Exception {
        String email = uniqueEmail("expired");
        String token = registerValid(email);
        clock.advance(Duration.ofHours(24).plusMinutes(1));

        mvc.perform(json(post("/api/v1/auth/verify-email"), Json.of("token", token)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
        mvc.perform(json(post("/api/v1/auth/verify-email"), Json.of("token", "unknown-token")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
    }

    @Test
    void existingEmailGetsTheSameAnswerAndNothingHappens() throws Exception {
        String email = uniqueEmail("dup");
        registerValid(email);
        long before = users.count();

        register(body(email.toUpperCase(), "Other-password-7", "Autre", "Personne", "1980-01-01", null, true))
                .andExpect(status().isAccepted());

        assertThat(users.count()).isEqualTo(before);
        assertThat(mail.countAfterSettling(email)).isEqualTo(1);
    }

    @Test
    void consentPasswordNamesBirthDateAndPhoneAreValidated() throws Exception {
        String email = uniqueEmail("invalid");
        Object[][] cases = {
                {PASSWORD, "Amira", "Ben", "1990-05-17", null, false, "consent"},
                {PASSWORD, "Amira", "Ben", "1990-05-17", null, null, "consent"},
                {"short1", "Amira", "Ben", "1990-05-17", null, true, "password"},
                {"onlyletters-long", "Amira", "Ben", "1990-05-17", null, true, "password"},
                {PASSWORD, null, "Ben", "1990-05-17", null, true, "firstName"},
                {PASSWORD, "", "Ben", "1990-05-17", null, true, "firstName"},
                {PASSWORD, "   ", "Ben", "1990-05-17", null, true, "firstName"},
                {PASSWORD, "x".repeat(101), "Ben", "1990-05-17", null, true, "firstName"},
                {PASSWORD, "Amira", "12345", "1990-05-17", null, true, "lastName"},
                {PASSWORD, "Amira", "Ben", null, null, true, "birthDate"},
                {PASSWORD, "Amira", "Ben", "2999-01-01", null, true, "birthDate"},
                {PASSWORD, "Amira", "Ben", "1990-05-17", "21612345678", true, "phone"},
                {PASSWORD, "Amira", "Ben", "1990-05-17", "+216 12 345 678", true, "phone"},
        };
        for (Object[] c : cases) {
            register(body(email, (String) c[0], c[1], c[2], c[3], c[4], c[5]))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.errors[*].field", hasItem((String) c[6])));
        }
        assertThat(users.findByEmail(email.toLowerCase())).isEmpty();
    }

    @Test
    void resendRespectsTheCooldownAndRevealsNothing() throws Exception {
        String email = uniqueEmail("resend");
        String first = registerValid(email);

        mvc.perform(json(post("/api/v1/auth/resend-verification"), Json.of("email", email)))
                .andExpect(status().isAccepted());
        assertThat(mail.countAfterSettling(email)).as("within the 60 s cooldown").isEqualTo(1);

        clock.advance(Duration.ofSeconds(61));
        mvc.perform(json(post("/api/v1/auth/resend-verification"), Json.of("email", email)))
                .andExpect(status().isAccepted());
        EmailMessage second = mail.awaitNth(email, 2);
        assertThat(RecordingEmailSender.tokenOf(second)).isNotEqualTo(first);

        String nobody = uniqueEmail("nobody");
        mvc.perform(json(post("/api/v1/auth/resend-verification"), Json.of("email", nobody)))
                .andExpect(status().isAccepted());
        assertThat(mail.countAfterSettling(nobody)).isZero();
    }
}
