package com.cabinet.common.security;

import java.util.List;
import java.util.UUID;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

/**
 * Turns a validated JWT (signature, expiry, issuer already checked) into an authentication. On every request:
 * <ol>
 *   <li>the token must carry a valid user id and a {@code tv} (token version) claim;</li>
 *   <li>the account is reloaded by primary key, without caching (a cache would delay invalidation);</li>
 *   <li>it must exist and be enabled;</li>
 *   <li>the token's {@code tv} must equal the stored {@code token_version};</li>
 *   <li>the principal gets the role and the forced-change flag from the database.</li>
 * </ol>
 * Every failure gives the same 401, so the response never reveals which check failed.
 * Lock behaviour (approved Option B): a login lockout does not affect existing sessions.
 */
@Component
public class AccountJwtAuthenticationConverter implements Converter<Jwt, UsernamePasswordAuthenticationToken> {

    private final AccountDirectory accounts;

    public AccountJwtAuthenticationConverter(AccountDirectory accounts) {
        this.accounts = accounts;
    }

    @Override
    public UsernamePasswordAuthenticationToken convert(Jwt jwt) {
        UUID userId;
        try {
            userId = UUID.fromString(jwt.getSubject());
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new BadCredentialsException("Invalid token subject");
        }
        Integer tokenVersion = tokenVersion(jwt);

        AccountSnapshot account = accounts.findById(userId)
                .orElseThrow(() -> new BadCredentialsException("Unknown account"));
        if (!account.enabled()) {
            throw new DisabledException("Account disabled");
        }
        if (tokenVersion != account.tokenVersion()) {
            throw new BadCredentialsException("Token revoked");
        }

        AuthenticatedUser principal =
                new AuthenticatedUser(account.id(), account.role(), account.mustChangePassword());
        return UsernamePasswordAuthenticationToken.authenticated(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + account.role().name())));
    }

    /** Tokens issued before Phase 1 have no {@code tv} claim and are rejected (approved). */
    private static Integer tokenVersion(Jwt jwt) {
        Object claim = jwt.getClaims().get(JwtTokenService.TOKEN_VERSION_CLAIM);
        if (claim instanceof Number number && number.longValue() >= 0 && number.longValue() <= Integer.MAX_VALUE
                && number.doubleValue() == Math.rint(number.doubleValue())) {
            return number.intValue();
        }
        throw new BadCredentialsException("Missing or invalid token version");
    }
}
