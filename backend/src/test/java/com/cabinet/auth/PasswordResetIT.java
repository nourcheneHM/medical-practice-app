package com.cabinet.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.security.Role;
import com.cabinet.support.IntegrationTest;
import com.cabinet.support.Json;
import com.cabinet.support.RecordingEmailSender;
import com.cabinet.user.domain.UserAccount;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

class PasswordResetIT extends IntegrationTest {

    private static final String NEW_PASSWORD = "Brand-new-pass-9";

    private String requestResetLink(String email) throws Exception {
        int before = mail.sentTo(email).size();
        mvc.perform(json(post("/api/v1/auth/forgot-password"), Json.of("email", email)))
                .andExpect(status().isAccepted());
        return RecordingEmailSender.tokenOf(mail.awaitNth(email, before + 1));
    }

    private ResultActions reset(String token, String password) throws Exception {
        return mvc.perform(json(post("/api/v1/auth/reset-password"),
                Json.of("token", token, "newPassword", password)));
    }

    @Test
    void resetSetsTheNewPasswordAndEndsEverySession() throws Exception {
        UserAccount user = activeUser(Role.PATIENT);
        String session = loginBearer(user.getEmail(), PASSWORD);
        String token = requestResetLink(user.getEmail());
        assertThat(mail.sentTo(user.getEmail()).getFirst().body()).contains("60 minutes");

        reset(token, NEW_PASSWORD).andExpect(status().isNoContent());

        mvc.perform(authed(get("/api/v1/users/me"), session)).andExpect(status().isUnauthorized());
        assertThat(login(user.getEmail(), PASSWORD).getResponse().getStatus()).isEqualTo(401);
        assertThat(login(user.getEmail(), NEW_PASSWORD).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void linkIsSingleUseExpiresAndRequiresAStrongPassword() throws Exception {
        UserAccount user = activeUser(Role.DOCTOR);
        String token = requestResetLink(user.getEmail());

        reset(token, "weak").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        reset(token, NEW_PASSWORD).andExpect(status().isNoContent());
        reset(token, "Another-pass-77").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));

        clock.advance(Duration.ofSeconds(61));   // past the cooldown
        String second = requestResetLink(user.getEmail());
        clock.advance(Duration.ofMinutes(61));
        reset(second, "Another-pass-77").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
    }

    @Test
    void resetUnlocksVerifiesEmailAndConsumesOtherLinks() throws Exception {
        UserAccount user = UserAccount.create(uniqueEmail("unverified"), encoder.encode(PASSWORD), Role.PATIENT,
                "Sami", "Trabelsi");
        user = users.saveAndFlush(user);
        for (int i = 0; i < 5; i++) {
            login(user.getEmail(), "Wrong-password-1");
        }
        assertThat(reload(user).getLockedUntil()).isNotNull();

        String first = requestResetLink(user.getEmail());
        clock.advance(Duration.ofSeconds(61));
        String second = requestResetLink(user.getEmail());

        reset(second, NEW_PASSWORD).andExpect(status().isNoContent());
        UserAccount after = reload(user);
        assertThat(after.isEmailVerified()).isTrue();
        assertThat(after.getLockedUntil()).isNull();
        assertThat(after.getFailedLoginCount()).isZero();
        reset(first, "Another-pass-77").andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
        assertThat(login(user.getEmail(), NEW_PASSWORD).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void resetNeverReEnablesADisabledAccount() throws Exception {
        UserAccount user = activeUser(Role.SECRETARY);
        user.setEnabled(false);
        users.saveAndFlush(user);

        reset(requestResetLink(user.getEmail()), NEW_PASSWORD).andExpect(status().isNoContent());

        assertThat(reload(user).isEnabled()).isFalse();
        mvc.perform(json(post("/api/v1/auth/login"), Json.of("email", user.getEmail(), "password", NEW_PASSWORD)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_DISABLED"));
    }

    @Test
    void unknownEmailAndCooldownRevealNothing() throws Exception {
        String nobody = uniqueEmail("nobody");
        mvc.perform(json(post("/api/v1/auth/forgot-password"), Json.of("email", nobody)))
                .andExpect(status().isAccepted());
        assertThat(mail.countAfterSettling(nobody)).isZero();

        UserAccount user = activeUser(Role.PATIENT);
        requestResetLink(user.getEmail());
        mvc.perform(json(post("/api/v1/auth/forgot-password"), Json.of("email", user.getEmail())))
                .andExpect(status().isAccepted());
        assertThat(mail.countAfterSettling(user.getEmail())).isEqualTo(1);
    }

    @Test
    void twoSimultaneousRedemptionsSucceedOnlyOnce() throws Exception {
        UserAccount user = activeUser(Role.PATIENT);
        String token = requestResetLink(user.getEmail());

        int threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            String password = "Concurrent-pass-" + i;
            results.add(pool.submit(() -> {
                start.await();
                return reset(token, password).andReturn().getResponse().getStatus();
            }));
        }
        start.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> f : results) {
            statuses.add(f.get());
        }
        pool.shutdown();

        assertThat(statuses).filteredOn(s -> s == 204).hasSize(1);
        assertThat(statuses).filteredOn(s -> s == 400).hasSize(threads - 1);
        assertThat(reload(user).getTokenVersion()).isEqualTo(1);
    }
}
