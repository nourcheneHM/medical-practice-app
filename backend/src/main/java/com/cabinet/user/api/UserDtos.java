package com.cabinet.user.api;

import com.cabinet.common.security.Role;
import com.cabinet.common.validation.E164Phone;
import com.cabinet.common.validation.PersonName;
import com.cabinet.common.validation.StrongPassword;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Page;

/** Request/response bodies of the user endpoints. */
public final class UserDtos {

    private UserDtos() {
    }

    /** PUT /users/me: full replacement of the editable fields. A null phone clears it. Email cannot change. */
    public record UpdateProfileRequest(
            @NotNull @PersonName String firstName,
            @NotNull @PersonName String lastName,
            @E164Phone @Schema(description = "E.164 or null (clears the phone). A change resets phoneVerified")
            String phone) {
    }

    public record ChangePasswordRequest(
            @NotBlank @Size(max = 1024) String currentPassword,
            @StrongPassword String newPassword) {
        @Override
        public String toString() {
            return "ChangePasswordRequest[...]";
        }
    }

    /** Returned by a password change: the frontend must replace its stored token with this one. */
    public record AccessTokenResponse(String accessToken, String tokenType, Instant expiresAt) {
    }

    /** POST /users (admin): staff accounts only; the user receives a "set your password" e-mail (24 h). */
    public record CreateUserRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @NotNull @PersonName String firstName,
            @NotNull @PersonName String lastName,
            @NotNull @Schema(description = "DOCTOR, SECRETARY or ADMIN") Role role) {
    }

    public record ChangeRoleRequest(@NotNull @Schema(description = "DOCTOR, SECRETARY or ADMIN") Role role) {
    }

    public record ChangeEnabledRequest(@NotNull Boolean enabled) {
    }

    /**
     * PATCH /users/{id} (admin). Every field is optional. A field that is absent is left unchanged; for
     * {@code phone}, an explicit {@code null} clears the number (presence is tracked by the setter).
     */
    public static class AdminUpdateUserRequest {

        @PersonName
        private String firstName;
        @PersonName
        private String lastName;
        @E164Phone
        private String phone;
        private boolean phoneProvided;

        public String getFirstName() {
            return firstName;
        }

        public void setFirstName(String firstName) {
            this.firstName = firstName;
        }

        public String getLastName() {
            return lastName;
        }

        public void setLastName(String lastName) {
            this.lastName = lastName;
        }

        @Schema(description = "E.164; send null to clear; omit to keep. A change resets phoneVerified")
        public String getPhone() {
            return phone;
        }

        public void setPhone(String phone) {
            this.phone = phone;
            this.phoneProvided = true;
        }

        @Schema(hidden = true)
        public boolean phoneProvided() {
            return phoneProvided;
        }
    }

    public record PageResponse<T>(List<T> content, int page, int size, long totalElements, int totalPages) {
        public static <T> PageResponse<T> from(Page<T> page) {
            return new PageResponse<>(page.getContent(), page.getNumber(), page.getSize(), page.getTotalElements(),
                    page.getTotalPages());
        }
    }
}
