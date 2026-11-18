package com.cabinet.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.cabinet.common.security.Role;
import com.cabinet.support.IntegrationTest;
import com.cabinet.user.domain.UserAccount;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MvcResult;

class LoginIT extends IntegrationTest {

    private static String bodyOf(MvcResult r) throws Exception {
        return r.getResponse().getContentAsString();
    }

    private void fail(String email, int times) throws Exception {
        for (int i = 0; i < times; i++) {
            assertThat(login(email, "Wrong-password-1").getResponse().getStatus()).isEqualTo(401);
        }
    }

    @Test
    void wrongPasswordUnknownEmailAndLockedAccountGiveIdenticalResponses() throws Exception {
        UserAccount user = activeUser(Role.PATIENT);
        UserAccount locked = activeUser(Role.PATIENT);
        fail(locked.getEmail(), 5);

        MvcResult wrong = login(user.getEmail(), "Wrong-password-1");
        MvcResult unknown = login(uniqueEmail("ghost"), PASSWORD);
        MvcResult lockedCorrect = login(locked.getEmail(), PASSWORD);

        for (MvcResult r : new MvcResult[] {wrong, unknown, lockedCorrect}) {
            MockHttpServletResponse response = r.getResponse();
            assertThat(response.getStatus()).isEqualTo(401);
            assertThat(response.getHeader("Retry-After")).isNull();
            assertThat(bodyOf(r)).isEqualTo(bodyOf(wrong)).contains("\"code\":\"INVALID_CREDENTIALS\"");
        }
    }

    @Test
    void fiveConsecutiveFailuresLockForFifteenMinutes() throws Exception {
        UserAccount user = activeUser(Role.DOCTOR);
        fail(user.getEmail(), 4);
        assertThat(login(user.getEmail(), PASSWORD).getResponse().getStatus()).as("4 failures: not locked")
                .isEqualTo(200);

        fail(user.getEmail(), 4);   // the success reset the counter
        assertThat(login(user.getEmail(), PASSWORD).getResponse().getStatus()).isEqualTo(200);

        fail(user.getEmail(), 5);
        assertThat(reload(user).getLockedUntil()).isNotNull();
        assertThat(login(user.getEmail(), PASSWORD).getResponse().getStatus()).as("locked").isEqualTo(401);

        clock.advance(Duration.ofMinutes(14));
        assertThat(login(user.getEmail(), PASSWORD).getResponse().getStatus()).as("still locked").isEqualTo(401);

        clock.advance(Duration.ofMinutes(1).plusSeconds(1));
        assertThat(login(user.getEmail(), PASSWORD).getResponse().getStatus()).as("lock expired").isEqualTo(200);
        assertThat(reload(user).getFailedLoginCount()).isZero();
        assertThat(reload(user).getLockedUntil()).isNull();
    }

    @Test
    void afterAnExpiredLockTheCountStartsAgain() throws Exception {
        UserAccount user = activeUser(Role.SECRETARY);
        fail(user.getEmail(), 5);
        clock.advance(Duration.ofMinutes(16));
        fail(user.getEmail(), 1);

        assertThat(reload(user).getFailedLoginCount()).isEqualTo(1);
        assertThat(reload(user).getLockedUntil()).isNull();
        assertThat(login(user.getEmail(), PASSWORD).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void lockoutDoesNotEndExistingSessions() throws Exception {
        UserAccount user = activeUser(Role.PATIENT);
        String session = loginBearer(user.getEmail(), PASSWORD);
        fail(user.getEmail(), 5);

        assertThat(mvc.perform(authed(get("/api/v1/users/me"), session)).andReturn().getResponse().getStatus())
                .isEqualTo(200);
    }

    @Test
    void disabledAccountWithCorrectPasswordGets403() throws Exception {
        UserAccount user = activeUser(Role.DOCTOR);
        user.setEnabled(false);
        users.saveAndFlush(user);

        MvcResult result = login(user.getEmail(), PASSWORD);
        assertThat(result.getResponse().getStatus()).isEqualTo(403);
        assertThat(bodyOf(result)).contains("\"code\":\"ACCOUNT_DISABLED\"");

        MvcResult wrong = login(user.getEmail(), "Wrong-password-1");
        assertThat(bodyOf(wrong)).contains("\"code\":\"INVALID_CREDENTIALS\"");
    }

    @Test
    void loginResponseCarriesTheUser() throws Exception {
        UserAccount user = activeUser(Role.SECRETARY);
        MvcResult result = login(user.getEmail(), PASSWORD);

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat((String) read(result, "$.accessToken")).isNotBlank();
        assertThat((String) read(result, "$.user.id")).isEqualTo(user.getId().toString());
        assertThat((String) read(result, "$.user.role")).isEqualTo("SECRETARY");
        assertThat((Boolean) read(result, "$.user.passwordSet")).isTrue();
        assertThat((String) read(result, "$.expiresAt")).isNotBlank();
    }
}
