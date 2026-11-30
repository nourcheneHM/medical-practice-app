package com.cabinet.auth.api;

import com.cabinet.auth.api.AuthDtos.EmailRequest;
import com.cabinet.auth.api.AuthDtos.LoginRequest;
import com.cabinet.auth.api.AuthDtos.LoginResponse;
import com.cabinet.auth.api.AuthDtos.PhoneVerifyRequest;
import com.cabinet.auth.api.AuthDtos.PhoneVerifyResponse;
import com.cabinet.auth.api.AuthDtos.RegisterRequest;
import com.cabinet.auth.api.AuthDtos.ResetPasswordRequest;
import com.cabinet.auth.api.AuthDtos.TokenRequest;
import com.cabinet.auth.service.EmailVerificationService;
import com.cabinet.auth.service.LoginService;
import com.cabinet.auth.service.PasswordResetService;
import com.cabinet.auth.service.PhoneVerificationService;
import com.cabinet.auth.service.RegistrationService;
import com.cabinet.user.api.UserResponse;
import com.cabinet.user.domain.UserAccount;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Authentication", description = "Registration, login, e-mail links and phone verification")
public class AuthController {

    @Autowired
    private RegistrationService registration;
    @Autowired
    private EmailVerificationService emailVerification;
    @Autowired
    private LoginService login;
    @Autowired
    private PasswordResetService passwordReset;
    @Autowired
    private PhoneVerificationService phoneVerification;

    @PostMapping("/register")
    @SecurityRequirements
    @Operation(summary = "Register a patient account",
            description = "Always 202 (an existing e-mail is not revealed). A verification e-mail is sent.")
    public ResponseEntity<Void> register(@Valid @RequestBody RegisterRequest request) {
        registration.register(new RegistrationService.Registration(request.email(), request.password(),
                request.firstName(), request.lastName(), request.birthDate(), request.phone()));
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/verify-email")
    @SecurityRequirements
    @Operation(summary = "Confirm an e-mail address with the token from the e-mailed link")
    public ResponseEntity<Void> verifyEmail(@Valid @RequestBody TokenRequest request) {
        emailVerification.verify(request.token());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/resend-verification")
    @SecurityRequirements
    @Operation(summary = "Send a new verification e-mail", description = "Always 202.")
    public ResponseEntity<Void> resendVerification(@Valid @RequestBody EmailRequest request) {
        emailVerification.resend(request.email());
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/login")
    @SecurityRequirements
    @Operation(summary = "Log in", description = "Unknown e-mail, wrong password and locked account all give "
            + "401 INVALID_CREDENTIALS.")
    public LoginResponse login(@Valid @RequestBody LoginRequest request) {
        LoginService.LoginResult result = login.login(request.email(), request.password());
        return new LoginResponse(result.token().value(), "Bearer", result.token().expiresAt(),
                UserResponse.from(result.user()));
    }

    @PostMapping("/forgot-password")
    @SecurityRequirements
    @Operation(summary = "Send a password-reset e-mail", description = "Always 202.")
    public ResponseEntity<Void> forgotPassword(@Valid @RequestBody EmailRequest request) {
        passwordReset.requestReset(request.email());
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/reset-password")
    @SecurityRequirements
    @Operation(summary = "Set a new password with the token from a reset or staff-setup link",
            description = "Ends all sessions. Does not log the user in.")
    public ResponseEntity<Void> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        passwordReset.resetPassword(request.token(), request.newPassword());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/reset-password/check")
    @SecurityRequirements
    @Operation(summary = "Check a reset or staff-setup link without using it",
            description = "204 when the link would be accepted now; 400 INVALID_TOKEN otherwise (unknown, expired or "
                    + "already used: one answer for all). The link is not consumed and nothing about the account is "
                    + "returned. Submitting with POST /reset-password checks it again.")
    public ResponseEntity<Void> checkResetLink(@Valid @RequestBody TokenRequest request) {
        passwordReset.checkLink(request.token());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/phone/verify")
    @Operation(summary = "Store the phone number proven by a Firebase phone sign-in")
    public PhoneVerifyResponse verifyPhone(@Valid @RequestBody PhoneVerifyRequest request) {
        UserAccount user = phoneVerification.verify(request.idToken());
        return new PhoneVerifyResponse(user.getPhone(), user.isPhoneVerified());
    }
}
