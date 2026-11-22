package com.cabinet.security;

import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.config.AppProperties;
import com.cabinet.common.security.AuthenticatedUser;
import com.cabinet.common.security.CurrentUser;
import com.cabinet.common.security.JwtTokenService;
import com.cabinet.common.security.Role;
import com.cabinet.support.PostgresContainerSupport;
import com.cabinet.user.domain.UserAccount;
import com.cabinet.user.domain.UserAccountRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;

/**
 * End-to-end behaviour of the security chain and error format, using test-only endpoints
 * (Phase 0 has no business endpoints). MockMvc is built manually (see decisions.md).
 */
@SpringBootTest
@Import(JwtSecurityIT.TestEndpoints.class)
class JwtSecurityIT extends PostgresContainerSupport {

    private static final String WHOAMI = "/api/v1/test/whoami";
    private static final String ADMIN_ONLY = "/api/v1/test/admin-only";
    private static final String ECHO = "/api/v1/test/echo";
    private static final MediaType PROBLEM_JSON = MediaType.APPLICATION_PROBLEM_JSON;

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private JwtTokenService tokens;
    @Autowired
    private JwtEncoder encoder;
    @Autowired
    private AppProperties props;
    @Autowired
    private UserAccountRepository users;
    @Autowired
    private JdbcTemplate jdbc;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    private UserAccount newUser(Role role) {
        return users.saveAndFlush(UserAccount.create(
                "user-" + UUID.randomUUID() + "@test.local", "not-a-real-hash", role, "Test", "User"));
    }

    private String tokenFor(UserAccount user) {
        return bearer(tokens.issue(user.getId(), user.getRole(), user.getTokenVersion()).value());
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }

    @Test
    void healthEndpointIsPublic() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }

    @Test
    void missingTokenGives401ProblemJson() throws Exception {
        mvc.perform(get(WHOAMI))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void garbageTokenGives401() throws Exception {
        mvc.perform(get(WHOAMI).header(HttpHeaders.AUTHORIZATION, bearer("not-a-jwt")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void tamperedSignatureGives401() throws Exception {
        String token = tokens.issue(newUser(Role.PATIENT).getId(), Role.PATIENT, 0).value();
        // change the first character of the signature: all its 6 bits count (the last character of a 32-byte
        // signature carries 2 padding bits that decoders ignore, so changing it can leave the signature unchanged)
        int signatureStart = token.lastIndexOf('.') + 1;
        char first = token.charAt(signatureStart);
        String tampered = token.substring(0, signatureStart) + (first == 'A' ? 'B' : 'A')
                + token.substring(signatureStart + 1);

        mvc.perform(get(WHOAMI).header(HttpHeaders.AUTHORIZATION, bearer(tampered)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void expiredTokenGives401() throws Exception {
        UserAccount user = newUser(Role.PATIENT);
        Clock twoHoursAgo = Clock.fixed(Instant.now().minus(Duration.ofHours(2)), ZoneOffset.UTC);
        String expired = JwtTokenServiceTest.service(encoder, twoHoursAgo, props).issue(user.getId(), user.getRole(), 0).value();

        mvc.perform(get(WHOAMI).header(HttpHeaders.AUTHORIZATION, bearer(expired)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    /** Phase 0 tokens had no "tv" claim: they are rejected since Phase 1 (approved). */
    @Test
    void tokenWithoutVersionClaimGives401() throws Exception {
        UserAccount user = newUser(Role.PATIENT);
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(props.jwt().issuer()).subject(user.getId().toString())
                .issuedAt(now).expiresAt(now.plusSeconds(600)).claim("role", "PATIENT").build();
        String noVersion = encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();

        mvc.perform(get(WHOAMI).header(HttpHeaders.AUTHORIZATION, bearer(noVersion)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void tokenWithStaleVersionGives401() throws Exception {
        UserAccount user = newUser(Role.PATIENT);
        String stale = tokens.issue(user.getId(), user.getRole(), user.getTokenVersion() + 1).value();

        mvc.perform(get(WHOAMI).header(HttpHeaders.AUTHORIZATION, bearer(stale)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void validTokenForUnknownAccountGives401() throws Exception {
        String token = tokens.issue(UUID.randomUUID(), Role.ADMIN, 0).value();

        mvc.perform(get(WHOAMI).header(HttpHeaders.AUTHORIZATION, bearer(token)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void disabledAccountIsRejectedImmediately() throws Exception {
        UserAccount user = newUser(Role.DOCTOR);
        String token = tokenFor(user);
        mvc.perform(get(WHOAMI).header(HttpHeaders.AUTHORIZATION, token)).andExpect(status().isOk());

        user.setEnabled(false);
        users.saveAndFlush(user);

        mvc.perform(get(WHOAMI).header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    /** Approved Option B: a login lockout does not end sessions that already exist. */
    @Test
    void loginLockoutDoesNotInvalidateExistingSession() throws Exception {
        UserAccount user = newUser(Role.PATIENT);
        String token = tokenFor(user);
        jdbc.update("update users set locked_until = now() + interval '15 minutes', failed_login_count = 5 where id = ?",
                user.getId());

        mvc.perform(get(WHOAMI).header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(user.getId().toString()));
    }

    @Test
    void roleComesFromTheDatabaseNotFromTheToken() throws Exception {
        UserAccount patient = newUser(Role.PATIENT);
        String claimsAdmin = bearer(tokens.issue(patient.getId(), Role.ADMIN, 0).value());

        mvc.perform(get(ADMIN_ONLY).header(HttpHeaders.AUTHORIZATION, claimsAdmin))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(get(WHOAMI).header(HttpHeaders.AUTHORIZATION, claimsAdmin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("PATIENT"));
    }

    @Test
    void adminOnlyEndpointAllowsAdminAndRejectsOtherRoles() throws Exception {
        mvc.perform(get(ADMIN_ONLY).header(HttpHeaders.AUTHORIZATION, tokenFor(newUser(Role.ADMIN))))
                .andExpect(status().isOk());
        for (Role role : new Role[] {Role.PATIENT, Role.DOCTOR, Role.SECRETARY}) {
            mvc.perform(get(ADMIN_ONLY).header(HttpHeaders.AUTHORIZATION, tokenFor(newUser(role))))
                    .andExpect(status().isForbidden())
                    .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
    }

    @Test
    void whoamiExposesTheAuthenticatedUserFromTheDatabase() throws Exception {
        UserAccount secretary = newUser(Role.SECRETARY);

        mvc.perform(get(WHOAMI).header(HttpHeaders.AUTHORIZATION, tokenFor(secretary)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(secretary.getId().toString()))
                .andExpect(jsonPath("$.role").value("SECRETARY"));
    }

    @Test
    void invalidBodyGives400WithFieldErrors() throws Exception {
        mvc.perform(post(ECHO).header(HttpHeaders.AUTHORIZATION, tokenFor(newUser(Role.PATIENT)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\",\"count\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[*].field", hasItem("name")))
                .andExpect(jsonPath("$.errors[*].field", hasItem("count")));
    }

    @Test
    void malformedJsonGives400() throws Exception {
        mvc.perform(post(ECHO).header(HttpHeaders.AUTHORIZATION, tokenFor(newUser(Role.PATIENT)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\": "))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void unknownRouteWithValidTokenGives404ProblemJson() throws Exception {
        mvc.perform(get("/api/v1/does-not-exist").header(HttpHeaders.AUTHORIZATION, tokenFor(newUser(Role.ADMIN))))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void unknownRouteWithoutTokenIs401NotAnInformationLeak404() throws Exception {
        mvc.perform(get("/api/v1/does-not-exist"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    /** Test-only endpoints. Nested in the test class, so component scanning ignores them unless imported. */
    @RestController
    public static class TestEndpoints {

        @GetMapping(WHOAMI)
        public Map<String, String> whoami() {
            AuthenticatedUser user = CurrentUser.require();
            return Map.of("id", user.id().toString(), "role", user.role().name());
        }

        @GetMapping(ADMIN_ONLY)
        @PreAuthorize("hasRole('ADMIN')")
        public Map<String, String> adminOnly() {
            return Map.of("result", "ok");
        }

        @PostMapping(ECHO)
        public EchoRequest echo(@Valid @RequestBody EchoRequest body) {
            return body;
        }
    }

    public record EchoRequest(@NotBlank String name, @Min(1) int count) {
    }
}
