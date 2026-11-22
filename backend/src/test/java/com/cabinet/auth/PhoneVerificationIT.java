package com.cabinet.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.auth.phone.PhoneTokenClaims;
import com.cabinet.common.security.Role;
import com.cabinet.support.IntegrationTest;
import com.cabinet.support.Json;
import com.cabinet.user.domain.UserAccount;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

class PhoneVerificationIT extends IntegrationTest {

    private static final String VERIFY = "/api/v1/auth/phone/verify";

    private static String newNumber() {
        return "+2165" + String.format("%07d", Math.floorMod(UUID.randomUUID().getLeastSignificantBits(), 10_000_000L));
    }

    /** Registers a valid Firebase-like token for this number and returns it. */
    private String firebaseToken(String phone) {
        String idToken = "id-" + UUID.randomUUID();
        phoneProvider.register(idToken, new PhoneTokenClaims(phone, "phone", clock.instant().minusSeconds(30)));
        return idToken;
    }

    private ResultActions verify(UserAccount user, String idToken) throws Exception {
        return mvc.perform(json(authed(post(VERIFY), bearer(user)), Json.of("idToken", idToken)));
    }

    @Test
    void verifiedNumberIsStoredFromTheTokenNotFromTheClient() throws Exception {
        UserAccount user = activeUser(Role.PATIENT);
        String number = newNumber();

        verify(user, firebaseToken(number))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.phone").value(number))
                .andExpect(jsonPath("$.phoneVerified").value(true));
        assertThat(reload(user).isPhoneVerified()).isTrue();

        verify(user, firebaseToken(number)).andExpect(status().isOk());   // idempotent
    }

    @Test
    void invalidTokensAreRejected() throws Exception {
        UserAccount user = activeUser(Role.PATIENT);
        Instant now = clock.instant();
        String number = newNumber();
        phoneProvider.register("no-phone", new PhoneTokenClaims(null, "phone", now));
        phoneProvider.register("wrong-provider", new PhoneTokenClaims(number, "password", now));
        phoneProvider.register("stale", new PhoneTokenClaims(number, "phone", now.minus(Duration.ofMinutes(6))));
        phoneProvider.register("no-auth-time", new PhoneTokenClaims(number, "phone", null));
        phoneProvider.register("not-e164", new PhoneTokenClaims("0612345678", "phone", now));

        for (String token : new String[] {"no-phone", "wrong-provider", "stale", "no-auth-time", "not-e164",
                "not-a-firebase-token"}) {
            verify(user, token)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("PHONE_VERIFICATION_FAILED"));
        }
        assertThat(reload(user).isPhoneVerified()).isFalse();
    }

    @Test
    void unavailableProviderGives503() throws Exception {
        phoneProvider.setUnavailable(true);
        verify(activeUser(Role.PATIENT), "anything")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("PHONE_VERIFICATION_UNAVAILABLE"));
    }

    @Test
    void requiresAuthentication() throws Exception {
        mvc.perform(json(post(VERIFY), Json.of("idToken", "x"))).andExpect(status().isUnauthorized());
    }

    @Test
    void aVerifiedNumberBelongsToOneAccountUntilItsOwnerChangesNumber() throws Exception {
        UserAccount first = activeUser(Role.PATIENT);
        UserAccount second = activeUser(Role.DOCTOR);
        String number = newNumber();
        verify(first, firebaseToken(number)).andExpect(status().isOk());

        verify(second, firebaseToken(number))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PHONE_ALREADY_VERIFIED"));

        mvc.perform(json(authed(put("/api/v1/users/me"), bearer(first)),
                Json.of("firstName", "Prénom", "lastName", "Nom", "phone", newNumber()))).andExpect(status().isOk());
        verify(second, firebaseToken(number)).andExpect(status().isOk());
    }

    @Test
    void simultaneousVerificationsOfOneNumberYieldExactlyOneWinner() throws Exception {
        String number = newNumber();
        List<UserAccount> accounts = List.of(activeUser(Role.PATIENT), activeUser(Role.PATIENT),
                activeUser(Role.PATIENT), activeUser(Role.PATIENT));
        List<String> bearers = new ArrayList<>();
        List<String> idTokens = new ArrayList<>();
        for (UserAccount a : accounts) {
            bearers.add(bearer(a));
            idTokens.add(firebaseToken(number));
        }

        ExecutorService pool = Executors.newFixedThreadPool(accounts.size());
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < accounts.size(); i++) {
            int index = i;
            futures.add(pool.submit(() -> {
                start.await();
                return mvc.perform(json(authed(post(VERIFY), bearers.get(index)),
                        Json.of("idToken", idTokens.get(index)))).andReturn().getResponse().getStatus();
            }));
        }
        start.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> f : futures) {
            statuses.add(f.get());
        }
        pool.shutdown();

        assertThat(statuses).filteredOn(s -> s == 200).hasSize(1);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(accounts.size() - 1);
        assertThat(jdbc.queryForObject("select count(*) from users where phone = ? and phone_verified",
                Integer.class, number)).isEqualTo(1);
    }

    @Test
    void changingOrClearingTheNumberResetsVerificationButKeepingItDoesNot() throws Exception {
        UserAccount user = activeUser(Role.PATIENT);
        String number = newNumber();
        verify(user, firebaseToken(number)).andExpect(status().isOk());

        mvc.perform(json(authed(put("/api/v1/users/me"), bearer(user)),
                        Json.of("firstName", "Amira", "lastName", "Ben Salah", "phone", number)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.phoneVerified").value(true));

        mvc.perform(json(authed(put("/api/v1/users/me"), bearer(user)),
                        Json.of("firstName", "Amira", "lastName", "Ben Salah", "phone", null)))
                .andExpect(jsonPath("$.phone").doesNotExist())
                .andExpect(jsonPath("$.phoneVerified").value(false));

        verify(user, firebaseToken(number)).andExpect(status().isOk());
        UserAccount admin = activeUser(Role.ADMIN);
        mvc.perform(json(authed(patch("/api/v1/users/" + user.getId()), bearer(admin)),
                        Json.of("phone", newNumber())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.phoneVerified").value(false));
        mvc.perform(json(authed(patch("/api/v1/users/" + user.getId()), bearer(admin)),
                        Json.of("firstName", "Amina")))
                .andExpect(jsonPath("$.firstName").value("Amina"))
                .andExpect(jsonPath("$.phone").exists());   // absent phone field: unchanged
    }
}
