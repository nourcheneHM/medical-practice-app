package com.cabinet.common.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Typed application settings ({@code app.*}). Validation runs at startup, so a missing or weak
 * value (for example a short JWT secret) stops the application instead of being used silently.
 * Encryption, Firebase and the bootstrap administrator have their own property classes.
 */
@Validated
@ConfigurationProperties(prefix = "app")
public record AppProperties(
        @NotBlank String timezone,
        @NotBlank String frontendBaseUrl,
        @Valid @NotNull Jwt jwt,
        @Valid @NotNull Cors cors,
        @Valid @NotNull Security security,
        @Valid @NotNull Mail mail,
        @Valid @NotNull Tokens tokens,
        @Valid @NotNull Consent consent) {

    public record Jwt(
            @NotBlank @Size(min = 32, message = "must be at least 32 characters") String secret,
            @Min(1) int expirationMinutes,
            @NotBlank String issuer) {
    }

    public record Cors(@NotEmpty List<String> allowedOrigins) {
    }

    /** Login lockout: after {@code maxFailedLogins} consecutive failures, new logins are refused for {@code lockoutMinutes}. */
    public record Security(@Min(1) int maxFailedLogins, @Min(1) int lockoutMinutes) {
    }

    /** Sender address of account e-mails (verification, password reset, staff setup). */
    public record Mail(@NotBlank @Email String from) {
    }

    /**
     * Lifetimes of e-mailed links. Staff setup links reuse the PASSWORD_RESET type with the
     * verification lifetime (24 h); self-requested resets use {@code passwordResetMinutes} (60 min).
     */
    public record Tokens(@Min(1) int verificationHours, @Min(1) int passwordResetMinutes,
                         @Min(0) int resendCooldownSeconds) {
    }

    /** Version of the privacy policy the patient accepts at registration. */
    public record Consent(@NotBlank @Size(max = 20) String policyVersion) {
    }
}
