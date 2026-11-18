package com.cabinet.auth.service;

import com.cabinet.auth.domain.TokenType;
import com.cabinet.user.domain.UserAccount;
import com.cabinet.user.domain.UserAccountRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** E-mail verification links: redeem, and resend (always 202, with a per-account cooldown). */
@Service
public class EmailVerificationService {

    private final UserAccountRepository users;
    private final VerificationTokenService tokens;
    private final ApplicationEventPublisher events;

    public EmailVerificationService(UserAccountRepository users, VerificationTokenService tokens,
                                    ApplicationEventPublisher events) {
        this.users = users;
        this.tokens = tokens;
        this.events = events;
    }

    @Transactional
    public void verify(String rawToken) {
        var userId = tokens.redeem(rawToken, TokenType.EMAIL_VERIFY);
        UserAccount user = users.findByIdForUpdate(userId).orElseThrow();
        user.markEmailVerified();
        tokens.consumeAllOutstanding(userId, TokenType.EMAIL_VERIFY);
        events.publishEvent(new EmailVerifiedEvent(userId));
    }

    /**
     * Sends a new link only to an enabled, unverified account that has a password (pending staff accounts use
     * their setup link or "forgot password"). Nothing is revealed to the caller.
     */
    @Transactional
    public void resend(String email) {
        users.findByEmail(UserAccount.normalizeEmail(email))
                .filter(u -> !u.isEmailVerified() && u.isEnabled() && u.isPasswordSet())
                .flatMap(u -> users.findByIdForUpdate(u.getId()))   // serialises concurrent resends (cooldown)
                .filter(u -> !tokens.inCooldown(u.getId(), TokenType.EMAIL_VERIFY))
                .ifPresent(u -> {
                    String raw = tokens.issue(u.getId(), TokenType.EMAIL_VERIFY, tokens.verificationLifetime());
                    events.publishEvent(new AccountEmailEvent(AccountEmailEvent.Kind.EMAIL_VERIFICATION,
                            u.getId(), u.getEmail(), u.getFirstName(), raw));
                });
    }
}
