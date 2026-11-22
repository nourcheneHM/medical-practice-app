package com.cabinet.auth.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.cabinet.common.config.AppProperties;
import com.cabinet.common.mail.EmailMessage;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class AccountEmailComposerTest {

    private final AccountEmailComposer composer = composer(new AppProperties("Africa/Tunis",
            "http://frontend.test/", new AppProperties.Jwt("x".repeat(32), 60, "http://localhost:8080"),
            new AppProperties.Cors(List.of("http://frontend.test")), new AppProperties.Security(5, 15),
            new AppProperties.Mail("no-reply@cabinet.test"), new AppProperties.Tokens(24, 60, 60),
            new AppProperties.Consent("1.0")));

    /** Field injection: set the dependency and run the @PostConstruct, as Spring does. */
    private static AccountEmailComposer composer(AppProperties props) {
        AccountEmailComposer composer = new AccountEmailComposer();
        ReflectionTestUtils.setField(composer, "props", props);
        ReflectionTestUtils.invokeMethod(composer, "init");
        return composer;
    }

    private EmailMessage compose(AccountEmailEvent.Kind kind) {
        return composer.compose(new AccountEmailEvent(kind, UUID.randomUUID(), "amira@test.local", "Amira", "tok_EN-1"));
    }

    @Test
    void verificationEmailIsFrenchWithA24HourLink() {
        EmailMessage m = compose(AccountEmailEvent.Kind.EMAIL_VERIFICATION);
        assertThat(m.to()).isEqualTo("amira@test.local");
        assertThat(m.subject()).isEqualTo("Confirmez votre adresse e-mail");
        assertThat(m.body()).contains("Bonjour Amira", "http://frontend.test/verify-email?token=tok_EN-1", "24 heures");
    }

    @Test
    void resetEmailHasA60MinuteLink() {
        EmailMessage m = compose(AccountEmailEvent.Kind.PASSWORD_RESET);
        assertThat(m.body()).contains("http://frontend.test/reset-password?token=tok_EN-1", "60 minutes");
        assertThat(m.body()).doesNotContain("setup=1");
    }

    @Test
    void staffSetupEmailHasA24HourSetupLink() {
        EmailMessage m = compose(AccountEmailEvent.Kind.STAFF_SETUP);
        assertThat(m.subject()).isEqualTo("Définissez votre mot de passe");
        assertThat(m.body()).contains("http://frontend.test/reset-password?token=tok_EN-1&setup=1", "24 heures");
    }

    @Test
    void eventNeverPrintsTheToken() {
        assertThat(new AccountEmailEvent(AccountEmailEvent.Kind.PASSWORD_RESET, UUID.randomUUID(), "a@b.c", "A",
                "secret-token").toString()).doesNotContain("secret-token").doesNotContain("a@b.c");
    }
}
