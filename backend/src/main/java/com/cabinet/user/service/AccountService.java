package com.cabinet.user.service;

import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import com.cabinet.common.security.CurrentUser;
import com.cabinet.common.security.JwtTokenService;
import com.cabinet.user.domain.UserAccount;
import com.cabinet.user.domain.UserAccountRepository;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** The logged-in user's own account: read, edit names/phone, change password. */
@Service
public class AccountService {

    private final UserAccountRepository users;
    private final PasswordEncoder encoder;
    private final JwtTokenService tokens;
    private final TransactionTemplate tx;

    public AccountService(UserAccountRepository users, PasswordEncoder encoder, JwtTokenService tokens,
                          TransactionTemplate tx) {
        this.users = users;
        this.encoder = encoder;
        this.tokens = tokens;
        this.tx = tx;
    }

    @Transactional(readOnly = true)
    public UserAccount me() {
        return users.findById(CurrentUser.require().id()).orElseThrow(() -> ApiException.notFound("User"));
    }

    /** Names and phone. A changed or cleared phone loses its verified status (entity rule). */
    @Transactional
    public UserAccount updateProfile(String firstName, String lastName, String phone) {
        UserAccount user = users.findByIdForUpdate(CurrentUser.require().id())
                .orElseThrow(() -> ApiException.notFound("User"));
        user.rename(firstName, lastName);
        user.changePhone(phone);
        users.flush();
        return user;
    }

    public record PasswordChanged(JwtTokenService.IssuedToken token) {
    }

    /**
     * Ends every other session (version bump) and returns a new token for the current one. Clears the forced
     * change flag. A wrong current password is 400 INVALID_CURRENT_PASSWORD (not 401, so the frontend does not
     * log the user out); it does not count toward the login lockout (documented accepted risk).
     */
    public PasswordChanged changePassword(String currentPassword, String newPassword) {
        UUID userId = CurrentUser.require().id();
        String newHash = encoder.encode(newPassword);
        return tx.execute(status -> {
            UserAccount user = users.findByIdForUpdate(userId).orElseThrow(() -> ApiException.notFound("User"));
            if (!user.isPasswordSet() || !encoder.matches(currentPassword, user.getPasswordHash())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.INVALID_CURRENT_PASSWORD,
                        "The current password is incorrect.");
            }
            if (encoder.matches(newPassword, user.getPasswordHash())) {
                throw ApiException.fieldError("newPassword", "must be different from the current password");
            }
            user.changePassword(newHash);
            users.flush();
            return new PasswordChanged(tokens.issue(user.getId(), user.getRole(), user.getTokenVersion()));
        });
    }
}
