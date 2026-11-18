package com.cabinet.user.api;

import com.cabinet.user.api.UserDtos.AccessTokenResponse;
import com.cabinet.user.api.UserDtos.ChangePasswordRequest;
import com.cabinet.user.api.UserDtos.UpdateProfileRequest;
import com.cabinet.user.service.AccountService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The logged-in user's own account. Any authenticated role. */
@RestController
@RequestMapping("/api/v1/users/me")
@Tag(name = "My account")
public class MeController {

    private final AccountService accounts;

    public MeController(AccountService accounts) {
        this.accounts = accounts;
    }

    @GetMapping
    @Operation(summary = "My account (allowed while a password change is required)")
    public UserResponse me() {
        return UserResponse.from(accounts.me());
    }

    @PutMapping
    @Operation(summary = "Edit my names and phone (e-mail cannot be changed). A changed phone loses its verification")
    public UserResponse update(@Valid @RequestBody UpdateProfileRequest request) {
        return UserResponse.from(accounts.updateProfile(request.firstName(), request.lastName(), request.phone()));
    }

    @PutMapping("/password")
    @Operation(summary = "Change my password (allowed while a password change is required)",
            description = "Ends my other sessions. The response contains a new token that replaces the current one.")
    public AccessTokenResponse changePassword(@Valid @RequestBody ChangePasswordRequest request) {
        var token = accounts.changePassword(request.currentPassword(), request.newPassword()).token();
        return new AccessTokenResponse(token.value(), "Bearer", token.expiresAt());
    }
}
