package com.cabinet.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** Invalid bootstrap configuration stops startup (the runner rethrows); messages never contain the password. */
class BootstrapAdminValidationTest {

    private static void assertRejected(String email, String password, String messagePart) {
        boolean hasEmail = email != null && !email.isBlank();
        boolean hasPassword = password != null && !password.isEmpty();
        assertThatThrownBy(() -> BootstrapAdminService.validate(email, password, hasEmail, hasPassword))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(messagePart)
                .satisfies(e -> {
                    if (password != null && !password.isEmpty()) {
                        assertThat(e.getMessage()).doesNotContain(password);
                    }
                });
    }

    @Test
    void weakPasswordStopsStartup() {
        assertRejected("admin@cabinet.test", "short1", "APP_BOOTSTRAP_ADMIN_PASSWORD");
        assertRejected("admin@cabinet.test", "onlyletterslong", "APP_BOOTSTRAP_ADMIN_PASSWORD");
        assertRejected("admin@cabinet.test", "1234567890123", "APP_BOOTSTRAP_ADMIN_PASSWORD");
    }

    @Test
    void bothSettingsAreRequiredTogether() {
        assertRejected("admin@cabinet.test", null, "both");
        assertRejected(null, "Strong-password-42", "both");
    }

    @Test
    void invalidEmailStopsStartup() {
        assertRejected("not-an-email", "Strong-password-42", "APP_BOOTSTRAP_ADMIN_EMAIL");
    }

    @Test
    void validConfigurationPasses() {
        assertThatCode(() -> BootstrapAdminService.validate("admin@cabinet.test", "Strong-password-42", true, true))
                .doesNotThrowAnyException();
    }
}
