package com.cabinet.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cabinet.common.config.AppProperties;
import com.cabinet.common.security.JwtConfig;
import com.cabinet.common.security.JwtTokenService;
import com.cabinet.common.security.Role;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.test.util.ReflectionTestUtils;

/** Unit tests of token issuing/validation without Spring or a database. */
class JwtTokenServiceTest {

    private static final String SECRET = "unit-test-secret-0123456789-abcdefghijklmnop";
    private static final String ISSUER = "http://localhost:8080";

    private final JwtConfig jwtConfig = new JwtConfig();

    static AppProperties props(String secret, String issuer) {
        return new AppProperties("Africa/Tunis", "http://frontend.test",
                new AppProperties.Jwt(secret, 60, issuer),
                new AppProperties.Cors(List.of("http://localhost:5173")),
                new AppProperties.Security(5, 15),
                new AppProperties.Mail("no-reply@cabinet.test"),
                new AppProperties.Tokens(24, 60, 60),
                new AppProperties.Consent("1.0"));
    }

    private JwtTokenService serviceAt(Clock clock, AppProperties props) {
        SecretKey key = jwtConfig.jwtSecretKey(props);
        return service(jwtConfig.jwtEncoder(key), clock, props);
    }

    /** Field injection: set the dependencies and run the @PostConstruct, as Spring does. */
    static JwtTokenService service(JwtEncoder encoder, Clock clock, AppProperties props) {
        JwtTokenService service = new JwtTokenService();
        ReflectionTestUtils.setField(service, "encoder", encoder);
        ReflectionTestUtils.setField(service, "clock", clock);
        ReflectionTestUtils.setField(service, "props", props);
        ReflectionTestUtils.invokeMethod(service, "init");
        return service;
    }

    private JwtDecoder decoderFor(AppProperties props) {
        return jwtConfig.jwtDecoder(jwtConfig.jwtSecretKey(props), props);
    }

    @Test
    void issuedTokenIsAcceptedAndCarriesExpectedClaims() {
        AppProperties props = props(SECRET, ISSUER);
        UUID userId = UUID.randomUUID();

        JwtTokenService.IssuedToken token = serviceAt(Clock.systemUTC(), props).issue(userId, Role.DOCTOR, 7);
        Jwt jwt = decoderFor(props).decode(token.value());

        assertThat(jwt.getSubject()).isEqualTo(userId.toString());
        assertThat(jwt.getClaimAsString("role")).isEqualTo("DOCTOR");
        assertThat(((Number) jwt.getClaims().get("tv")).intValue()).isEqualTo(7);
        assertThat(jwt.getClaimAsString("iss")).isEqualTo(ISSUER);
        assertThat(jwt.getHeaders()).containsEntry("alg", "HS256");
        assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt())).isEqualTo(Duration.ofMinutes(60));
        // JWT NumericDate has second precision.
        assertThat(token.expiresAt().truncatedTo(ChronoUnit.SECONDS)).isEqualTo(jwt.getExpiresAt());
    }

    @Test
    void tokenFromAnotherIssuerOrKeyIsRejected() {
        AppProperties props = props(SECRET, ISSUER);
        String token = serviceAt(Clock.systemUTC(), props).issue(UUID.randomUUID(), Role.PATIENT, 0).value();

        JwtDecoder otherKey = decoderFor(props("another-secret-0123456789-abcdefghijklmnop", ISSUER));
        JwtDecoder otherIssuer = decoderFor(props(SECRET, "http://evil.example"));

        assertThatThrownBy(() -> otherKey.decode(token)).isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> otherIssuer.decode(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void shortSecretIsRefused() {
        AppProperties weak = props("only-31-bytes-long-secret-value", ISSUER);

        assertThatThrownBy(() -> jwtConfig.jwtSecretKey(weak))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least 32 bytes");
    }

    @Test
    void expiredTokenIsRejected() {
        AppProperties props = props(SECRET, ISSUER);
        Clock twoHoursAgo = Clock.fixed(Instant.now().minus(Duration.ofHours(2)), ZoneOffset.UTC);
        String token = serviceAt(twoHoursAgo, props).issue(UUID.randomUUID(), Role.PATIENT, 0).value();

        assertThatThrownBy(() -> decoderFor(props).decode(token)).isInstanceOf(JwtException.class);
    }
}
