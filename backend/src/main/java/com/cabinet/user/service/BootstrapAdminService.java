package com.cabinet.user.service;

import com.cabinet.common.security.Role;
import com.cabinet.common.validation.PasswordPolicy;
import com.cabinet.user.domain.UserAccount;
import com.cabinet.user.domain.UserAccountRepository;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Creates the first administrator from configuration, only when ALL of these hold: both settings are set, the
 * password satisfies the policy (otherwise startup fails), and no ADMIN exists at all (a disabled one counts).
 * It never modifies an existing account (an e-mail already used by anyone: warning, nothing created), so it can
 * neither promote a user nor reset an admin's password. A transaction-scoped advisory lock prevents two instances
 * from creating two admins. The account has fixed names, a verified e-mail and must change its password.
 */
@Service
public class BootstrapAdminService {

    public enum Outcome { NOT_CONFIGURED, CREATED, ADMIN_EXISTS, EMAIL_TAKEN }

    private static final Logger log = LoggerFactory.getLogger(BootstrapAdminService.class);
    private static final long ADVISORY_LOCK_KEY = 0x0CAB_1BEEL;
    private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");

    private final UserAccountRepository users;
    private final PasswordEncoder encoder;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public BootstrapAdminService(UserAccountRepository users, PasswordEncoder encoder, JdbcTemplate jdbc,
                                 TransactionTemplate tx) {
        this.users = users;
        this.encoder = encoder;
        this.jdbc = jdbc;
        this.tx = tx;
    }

    public Outcome bootstrap(String email, String password) {
        boolean hasEmail = email != null && !email.isBlank();
        boolean hasPassword = password != null && !password.isEmpty();
        if (!hasEmail && !hasPassword) {
            return Outcome.NOT_CONFIGURED;
        }
        validate(email, password, hasEmail, hasPassword);
        String normalized = UserAccount.normalizeEmail(email);
        String hash = encoder.encode(password);

        return tx.execute(status -> {
            jdbc.execute("SELECT pg_advisory_xact_lock(" + ADVISORY_LOCK_KEY + ")");
            if (users.existsByRole(Role.ADMIN)) {
                log.info("Bootstrap administrator not created: an administrator already exists. "
                        + "Remove APP_BOOTSTRAP_ADMIN_EMAIL and APP_BOOTSTRAP_ADMIN_PASSWORD from the configuration.");
                return Outcome.ADMIN_EXISTS;
            }
            if (users.existsByEmail(normalized)) {
                log.warn("Bootstrap administrator not created: the configured e-mail already belongs to an "
                        + "existing account, which is never modified or promoted.");
                return Outcome.EMAIL_TAKEN;
            }
            users.saveAndFlush(UserAccount.bootstrapAdmin(normalized, hash));
            log.info("Bootstrap administrator created (password change required at first login). "
                    + "Remove APP_BOOTSTRAP_ADMIN_EMAIL and APP_BOOTSTRAP_ADMIN_PASSWORD from the configuration.");
            return Outcome.CREATED;
        });
    }

    /** Configuration errors stop the application (messages never contain the password). */
    static void validate(String email, String password, boolean hasEmail, boolean hasPassword) {
        if (!hasEmail || !hasPassword) {
            throw new IllegalStateException("Bootstrap administrator: set both APP_BOOTSTRAP_ADMIN_EMAIL and "
                    + "APP_BOOTSTRAP_ADMIN_PASSWORD, or neither");
        }
        if (email.strip().length() > 254 || !EMAIL.matcher(email.strip()).matches()) {
            throw new IllegalStateException("Bootstrap administrator: APP_BOOTSTRAP_ADMIN_EMAIL is not a valid e-mail");
        }
        if (!PasswordPolicy.isValid(password)) {
            throw new IllegalStateException("Bootstrap administrator: APP_BOOTSTRAP_ADMIN_PASSWORD "
                    + PasswordPolicy.MESSAGE);
        }
    }
}
