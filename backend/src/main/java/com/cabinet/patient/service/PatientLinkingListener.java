package com.cabinet.patient.service;

import com.cabinet.auth.service.EmailVerifiedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Tries to link a patient account once its e-mail verification has committed. Runs synchronously (the response of
 * the verification request already reflects the result) but can never make the verification fail: errors are
 * logged and the link is retried lazily on the patient's first access to their file.
 */
@Component
public class PatientLinkingListener {

    private static final Logger log = LoggerFactory.getLogger(PatientLinkingListener.class);

    private final PatientLinkingService linking;

    public PatientLinkingListener(PatientLinkingService linking) {
        this.linking = linking;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onEmailVerified(EmailVerifiedEvent event) {
        try {
            linking.attemptLink(event.userId());
        } catch (RuntimeException e) {
            log.warn("Automatic patient linking for account {} failed ({}); it will be retried on first access",
                    event.userId(), e.getClass().getSimpleName());
        }
    }
}
