package com.cabinet.auth.service;

import com.cabinet.common.config.AppProperties;
import com.cabinet.common.mail.EmailMessage;
import jakarta.annotation.PostConstruct;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Plain-text French account e-mails. Links point to the frontend routes {@code /verify-email} and
 * {@code /reset-password} (Member 2); {@code &setup=1} is cosmetic and ignored by the backend.
 */
@Component
public class AccountEmailComposer {

    private static final String SIGNATURE = "\n\nCordialement,\nLe cabinet médical\n\n"
            + "Ce message a été envoyé automatiquement, merci de ne pas y répondre.";

    @Autowired
    private AppProperties props;

    private String baseUrl;
    private AppProperties.Tokens tokens;

    @PostConstruct
    void init() {
        String base = props.frontendBaseUrl();
        this.baseUrl = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        this.tokens = props.tokens();
    }

    public EmailMessage compose(AccountEmailEvent event) {
        String token = URLEncoder.encode(event.rawToken(), StandardCharsets.UTF_8);
        String greeting = "Bonjour " + event.firstName() + ",\n\n";
        return switch (event.kind()) {
            case EMAIL_VERIFICATION -> new EmailMessage(event.to(),
                    "Confirmez votre adresse e-mail",
                    greeting
                            + "Merci pour votre inscription. Pour confirmer votre adresse e-mail, ouvrez le lien "
                            + "ci-dessous (valable " + tokens.verificationHours() + " heures) :\n\n"
                            + baseUrl + "/verify-email?token=" + token + "\n\n"
                            + "Si vous n'êtes pas à l'origine de cette inscription, ignorez ce message."
                            + SIGNATURE);
            case PASSWORD_RESET -> new EmailMessage(event.to(),
                    "Réinitialisation de votre mot de passe",
                    greeting
                            + "Une réinitialisation du mot de passe de votre compte a été demandée. Pour choisir un "
                            + "nouveau mot de passe, ouvrez le lien ci-dessous (valable "
                            + tokens.passwordResetMinutes() + " minutes) :\n\n"
                            + baseUrl + "/reset-password?token=" + token + "\n\n"
                            + "Si vous n'êtes pas à l'origine de cette demande, ignorez ce message : votre mot de "
                            + "passe actuel reste inchangé."
                            + SIGNATURE);
            case STAFF_SETUP -> new EmailMessage(event.to(),
                    "Définissez votre mot de passe",
                    greeting
                            + "Un compte a été créé pour vous sur l'application du cabinet médical. Pour définir "
                            + "votre mot de passe, ouvrez le lien ci-dessous (valable "
                            + tokens.verificationHours() + " heures) :\n\n"
                            + baseUrl + "/reset-password?token=" + token + "&setup=1\n\n"
                            + "Si le lien a expiré, utilisez « Mot de passe oublié » sur la page de connexion."
                            + SIGNATURE);
        };
    }
}
