package com.cabinet.auth.service;

import com.cabinet.common.mail.EmailSender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Sends account e-mails after the transaction that created the link has committed (a rolled-back registration
 * never sends a link), off the request thread. A failure is logged (without address or token) and the user can
 * request a new e-mail; account e-mails have no retry queue (that is the Phase 5 notification table).
 */
@Component
public class AccountEmailListener {

    private static final Logger log = LoggerFactory.getLogger(AccountEmailListener.class);

    private final AccountEmailComposer composer;
    private final EmailSender sender;

    public AccountEmailListener(AccountEmailComposer composer, EmailSender sender) {
        this.composer = composer;
        this.sender = sender;
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onAccountEmail(AccountEmailEvent event) {
        try {
            sender.send(composer.compose(event));
            log.debug("Account e-mail {} sent to user {}", event.kind(), event.userId());
        } catch (RuntimeException e) {
            log.warn("Account e-mail {} to user {} could not be sent: {}", event.kind(), event.userId(),
                    e.getClass().getSimpleName());
        }
    }
}
