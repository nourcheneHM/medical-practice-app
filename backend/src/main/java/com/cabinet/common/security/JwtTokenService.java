package com.cabinet.common.security;

import com.cabinet.common.config.AppProperties;
import jakarta.annotation.PostConstruct;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

/**
 * Issues access tokens. The {@code tv} claim carries the account's current {@code token_version}; any later
 * bump (password reset/change, account disabled) makes this token fail on its next use. The {@code role}
 * claim is informational for the frontend only: the backend always reloads the role from the database.
 */
@Service
public class JwtTokenService {

    public static final String TOKEN_VERSION_CLAIM = "tv";
    public static final String ROLE_CLAIM = "role";

    @Autowired
    private JwtEncoder encoder;
    @Autowired
    private Clock clock;
    @Autowired
    private AppProperties props;

    private String issuer;
    private Duration lifetime;

    @PostConstruct
    void init() {
        this.issuer = props.jwt().issuer();
        this.lifetime = Duration.ofMinutes(props.jwt().expirationMinutes());
    }

    public IssuedToken issue(UUID userId, Role role, int tokenVersion) {
        Instant now = clock.instant();
        Instant expiresAt = now.plus(lifetime);
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(issuer)
                .subject(userId.toString())
                .issuedAt(now)
                .expiresAt(expiresAt)
                .claim(ROLE_CLAIM, role.name())
                .claim(TOKEN_VERSION_CLAIM, tokenVersion)
                .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        String value = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new IssuedToken(value, expiresAt);
    }

    public record IssuedToken(String value, Instant expiresAt) {
    }
}
