package com.cabinet.auth.api;

import com.cabinet.common.validation.E164Phone;
import com.cabinet.common.validation.PersonName;
import com.cabinet.common.validation.StrongPassword;
import com.cabinet.user.api.UserResponse;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;

/** Request/response bodies of the authentication endpoints. */
public final class AuthDtos {

    private AuthDtos() {
    }

    private static final LocalDate EARLIEST_BIRTH_DATE = LocalDate.of(1900, 1, 1);

    public record RegisterRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @StrongPassword String password,
            @NotNull @PersonName String firstName,
            @NotNull @PersonName String lastName,
            @NotNull @Past @Schema(description = "ISO date, e.g. 1990-05-17") LocalDate birthDate,
            @E164Phone @Schema(description = "Optional, E.164, e.g. +21612345678. Stored unverified") String phone,
            @NotNull @AssertTrue(message = "must be accepted") Boolean consent) {

        @Schema(hidden = true)
        @AssertTrue(message = "birthDate must be on or after 1900-01-01")
        public boolean isBirthDatePlausible() {
            return birthDate == null || !birthDate.isBefore(EARLIEST_BIRTH_DATE);
        }

        @Override
        public String toString() {
            return "RegisterRequest[...]";
        }
    }

    public record LoginRequest(
            @NotBlank @Size(max = 254) String email,
            @NotBlank @Size(max = 1024) String password) {
        @Override
        public String toString() {
            return "LoginRequest[...]";
        }
    }

    public record LoginResponse(
            String accessToken,
            @Schema(example = "Bearer") String tokenType,
            Instant expiresAt,
            UserResponse user) {
    }

    public record EmailRequest(@NotBlank @Email @Size(max = 254) String email) {
    }

    public record TokenRequest(@NotBlank @Size(max = 128) String token) {
    }

    public record ResetPasswordRequest(
            @NotBlank @Size(max = 128) String token,
            @StrongPassword String newPassword) {
        @Override
        public String toString() {
            return "ResetPasswordRequest[...]";
        }
    }

    public record PhoneVerifyRequest(
            @NotBlank @Size(max = 8192) @Schema(description = "Firebase ID token obtained after the SMS code")
            String idToken) {
    }

    public record PhoneVerifyResponse(String phone, boolean phoneVerified) {
    }
}
