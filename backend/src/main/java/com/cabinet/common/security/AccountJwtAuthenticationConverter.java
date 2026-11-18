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
 * Turns a validated JWT into an authentication by reloading the account on every request:
 * unknown or disabled accounts are rejected immediately, and the role comes from the database.
 *
 * <p>Lock behaviour (approved Option B): a login lockout only blocks NEW logins. A locked account's
 * existing tokens stay valid until normal expiry, so {@code lockedUntil} is deliberately not checked here.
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

        AccountSnapshot account = accounts.findById(userId)
                .orElseThrow(() -> new BadCredentialsException("Unknown account"));
        if (!account.enabled()) {
            throw new DisabledException("Account disabled");
        }

        AuthenticatedUser principal = new AuthenticatedUser(account.id(), account.role());
        return UsernamePasswordAuthenticationToken.authenticated(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + account.role().name())));
    }
}
