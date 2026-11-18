package com.cabinet.user.api;

import com.cabinet.common.security.Role;
import com.cabinet.user.domain.UserAccount;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** The User object of the API (never the JPA entity). */
public record UserResponse(
        UUID id,
        String email,
        String firstName,
        String lastName,
        Role role,
        @Schema(description = "E.164, e.g. +21612345678") String phone,
        boolean phoneVerified,
        boolean emailVerified,
        boolean enabled,
        @Schema(description = "True: the frontend must send the user to the change-password screen")
        boolean mustChangePassword,
        @Schema(description = "False for a staff account whose setup link has not been used yet")
        boolean passwordSet,
        Instant createdAt) {

    public static UserResponse from(UserAccount u) {
        return new UserResponse(u.getId(), u.getEmail(), u.getFirstName(), u.getLastName(), u.getRole(), u.getPhone(),
                u.isPhoneVerified(), u.isEmailVerified(), u.isEnabled(), u.isMustChangePassword(), u.isPasswordSet(),
                u.getCreatedAt());
    }
}
