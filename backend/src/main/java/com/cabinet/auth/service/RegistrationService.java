package com.cabinet.auth.service;

import com.cabinet.auth.domain.TokenType;
import com.cabinet.consent.domain.ConsentType;
import com.cabinet.consent.service.ConsentService;
import com.cabinet.user.domain.UserAccount;
import com.cabinet.user.domain.UserAccountRepository;
import java.time.LocalDate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Patient self-registration. The outcome is never revealed to the caller (always 202): an existing e-mail,
 * including one registered concurrently, is silently ignored. The password is hashed in every case so the
 * response time does not reveal it either.
 */
@Service
public class RegistrationService {

    private static final Logger log = LoggerFactory.getLogger(RegistrationService.class);

    private final UserAccountRepository users;
    private final ConsentService consents;
    private final VerificationTokenService tokens;
    private final PasswordEncoder encoder;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate tx;

    public RegistrationService(UserAccountRepository users, ConsentService consents, VerificationTokenService tokens,
                               PasswordEncoder encoder, ApplicationEventPublisher events, TransactionTemplate tx) {
        this.users = users;
        this.consents = consents;
        this.tokens = tokens;
        this.encoder = encoder;
        this.events = events;
        this.tx = tx;
    }

    public record Registration(String email, String password, String firstName, String lastName,
                               LocalDate birthDate, String phone) {
        @Override
        public String toString() {
            return "Registration[...]";   // never log personal data or the password
        }
    }

    public void register(Registration request) {
        String hash = encoder.encode(request.password());
        String email = UserAccount.normalizeEmail(request.email());
        try {
            tx.executeWithoutResult(status -> {
                if (users.existsByEmail(email)) {
                    log.debug("Registration ignored: e-mail already registered");
                    return;
                }
                UserAccount user = users.saveAndFlush(UserAccount.registerPatient(email, hash,
                        request.firstName(), request.lastName(), request.birthDate(), request.phone()));
                consents.recordForUser(user.getId(), ConsentType.DATA_PROCESSING, user.getId());
                String raw = tokens.issue(user.getId(), TokenType.EMAIL_VERIFY, tokens.verificationLifetime());
                events.publishEvent(new AccountEmailEvent(AccountEmailEvent.Kind.EMAIL_VERIFICATION,
                        user.getId(), user.getEmail(), user.getFirstName(), raw));
            });
        } catch (DataIntegrityViolationException e) {
            // A concurrent registration with the same e-mail won the race: same answer as an existing account.
            log.debug("Registration ignored: concurrent duplicate");
        }
    }
}
