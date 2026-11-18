package com.cabinet.auth.service;

import com.cabinet.auth.domain.TokenType;
import com.cabinet.user.domain.UserAccount;
import com.cabinet.user.domain.UserAccountRepository;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * "Forgot password" and redemption of reset links. The same redemption serves staff setup links (type
 * PASSWORD_RESET with a 24-hour expiry). A reset never logs the user in and never re-enables a disabled account.
 */
@Service
public class PasswordResetService {

    private final UserAccountRepository users;
    private final VerificationTokenService tokens;
    private final PasswordEncoder encoder;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate tx;

    public PasswordResetService(UserAccountRepository users, VerificationTokenService tokens, PasswordEncoder encoder,
                                ApplicationEventPublisher events, TransactionTemplate tx) {
        this.users = users;
        this.tokens = tokens;
        this.encoder = encoder;
        this.events = events;
        this.tx = tx;
    }

    /** Always 202 for the caller. Works for pending staff accounts too (expired setup link). */
    @Transactional
    public void requestReset(String email) {
        users.findByEmail(UserAccount.normalizeEmail(email))
                .flatMap(u -> users.findByIdForUpdate(u.getId()))   // serialises concurrent requests (cooldown)
                .filter(u -> !tokens.inCooldown(u.getId(), TokenType.PASSWORD_RESET))
                .ifPresent(u -> {
                    String raw = tokens.issue(u.getId(), TokenType.PASSWORD_RESET, tokens.passwordResetLifetime());
                    events.publishEvent(new AccountEmailEvent(AccountEmailEvent.Kind.PASSWORD_RESET,
                            u.getId(), u.getEmail(), u.getFirstName(), raw));
                });
    }

    /**
     * In one transaction: the link is consumed exactly once (conditional update), the password is stored, every
     * session ends (version bump), the lockout is cleared, the e-mail becomes verified (the link reached that
     * mailbox), and every other outstanding link of the account is consumed.
     */
    public void resetPassword(String rawToken, String newPassword) {
        String hash = encoder.encode(newPassword);   // slow on purpose: outside the transaction and row lock
        tx.executeWithoutResult(status -> {
            UUID userId = tokens.redeem(rawToken, TokenType.PASSWORD_RESET);
            UserAccount user = users.findByIdForUpdate(userId).orElseThrow();
            user.resetPassword(hash);
            users.flush();
            tokens.consumeAllOutstanding(userId, TokenType.PASSWORD_RESET);
            tokens.consumeAllOutstanding(userId, TokenType.EMAIL_VERIFY);
            events.publishEvent(new EmailVerifiedEvent(userId));   // the link reached the mailbox
        });
    }
}
