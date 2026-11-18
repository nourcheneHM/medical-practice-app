package com.cabinet.auth.service;

import com.cabinet.common.config.AppProperties;
import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import com.cabinet.common.security.JwtTokenService;
import com.cabinet.user.domain.UserAccount;
import com.cabinet.user.domain.UserAccountRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Login with lockout.
 * <ul>
 *   <li>Unknown e-mail, pending account (no password), locked account and wrong password all give the same
 *       401 INVALID_CREDENTIALS, and every non-matching case runs a dummy Argon2 check so timing is similar.</li>
 *   <li>Failures are counted atomically in the database; {@code max} consecutive failures lock new logins for
 *       {@code lockout} minutes. A locked account rejects even the correct password. Success resets the count.
 *       Existing sessions are not affected (Option B).</li>
 *   <li>Only after a correct password on an unlocked account: 403 EMAIL_NOT_VERIFIED or 403 ACCOUNT_DISABLED.</li>
 * </ul>
 */
@Service
public class LoginService {

    private final UserAccountRepository users;
    private final PasswordEncoder encoder;
    private final JwtTokenService tokens;
    private final Clock clock;
    private final int maxFailures;
    private final Duration lockout;
    private final String dummyHash;

    public LoginService(UserAccountRepository users, PasswordEncoder encoder, JwtTokenService tokens, Clock clock,
                        AppProperties props) {
        this.users = users;
        this.encoder = encoder;
        this.tokens = tokens;
        this.clock = clock;
        this.maxFailures = props.security().maxFailedLogins();
        this.lockout = Duration.ofMinutes(props.security().lockoutMinutes());
        this.dummyHash = encoder.encode(TokenCodec.newToken());
    }

    public record LoginResult(JwtTokenService.IssuedToken token, UserAccount user) {
    }

    public LoginResult login(String email, String password) {
        Instant now = clock.instant();
        Optional<UserAccount> found = users.findByEmail(UserAccount.normalizeEmail(email));
        if (found.isEmpty() || !found.get().isPasswordSet() || found.get().isLockedAt(now)) {
            encoder.matches(password, dummyHash);
            throw invalidCredentials();
        }
        UserAccount user = found.get();
        if (!encoder.matches(password, user.getPasswordHash())) {
            users.registerFailedLogin(user.getId(), now, maxFailures, now.plus(lockout));
            throw invalidCredentials();
        }
        users.resetFailedLogins(user.getId(), now);

        if (!user.isEmailVerified()) {
            throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.EMAIL_NOT_VERIFIED,
                    "Please verify your email address before logging in.");
        }
        if (!user.isEnabled()) {
            throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.ACCOUNT_DISABLED, "This account is disabled.");
        }
        return new LoginResult(tokens.issue(user.getId(), user.getRole(), user.getTokenVersion()), user);
    }

    private static ApiException invalidCredentials() {
        return new ApiException(HttpStatus.UNAUTHORIZED, ErrorCode.INVALID_CREDENTIALS, "Invalid email or password.");
    }
}
