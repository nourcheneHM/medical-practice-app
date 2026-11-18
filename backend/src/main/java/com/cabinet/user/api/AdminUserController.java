package com.cabinet.user.api;

import com.cabinet.common.security.Role;
import com.cabinet.user.api.UserDtos.AdminUpdateUserRequest;
import com.cabinet.user.api.UserDtos.ChangeEnabledRequest;
import com.cabinet.user.api.UserDtos.ChangeRoleRequest;
import com.cabinet.user.api.UserDtos.CreateUserRequest;
import com.cabinet.user.api.UserDtos.PageResponse;
import com.cabinet.user.service.UserAdminService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** User and role management. ADMIN only; administrators do not gain access to medical content. */
@RestController
@RequestMapping("/api/v1/users")
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Users (admin)")
public class AdminUserController {

    private final UserAdminService admin;

    public AdminUserController(UserAdminService admin) {
        this.admin = admin;
    }

    @GetMapping
    @Operation(summary = "List users, newest first", description = "q searches e-mail, first and last name.")
    public PageResponse<UserResponse> list(
            @RequestParam(required = false) Role role,
            @RequestParam(required = false) Boolean enabled,
            @RequestParam(required = false) @Size(max = 100) String q,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(UserAdminService.MAX_PAGE_SIZE) int size) {
        return PageResponse.from(admin.search(role, enabled, q, page, size).map(UserResponse::from));
    }

    @PostMapping
    @Operation(summary = "Create a staff account (DOCTOR, SECRETARY or ADMIN)",
            description = "The account has no password until the user opens the e-mailed setup link (24 h).")
    public ResponseEntity<UserResponse> create(@Valid @RequestBody CreateUserRequest request) {
        UserResponse created = UserResponse.from(
                admin.createStaff(request.email(), request.firstName(), request.lastName(), request.role()));
        return ResponseEntity.created(URI.create("/api/v1/users/" + created.id())).body(created);
    }

    @GetMapping("/{id}")
    public UserResponse get(@PathVariable UUID id) {
        return UserResponse.from(admin.get(id));
    }

    @PatchMapping("/{id}")
    @Operation(summary = "Edit names and/or phone", description = "Absent fields are unchanged; \"phone\": null clears.")
    public UserResponse update(@PathVariable UUID id, @Valid @RequestBody AdminUpdateUserRequest request) {
        return UserResponse.from(admin.update(id, request.getFirstName(), request.getLastName(),
                request.phoneProvided(), request.getPhone()));
    }

    @PatchMapping("/{id}/role")
    @Operation(summary = "Change a staff member's role (not your own; patients excluded)")
    public UserResponse changeRole(@PathVariable UUID id, @Valid @RequestBody ChangeRoleRequest request) {
        return UserResponse.from(admin.changeRole(id, request.role()));
    }

    @PatchMapping("/{id}/enabled")
    @Operation(summary = "Enable or disable an account (not your own)",
            description = "Disabling ends the user's sessions immediately.")
    public UserResponse setEnabled(@PathVariable UUID id, @Valid @RequestBody ChangeEnabledRequest request) {
        return UserResponse.from(admin.setEnabled(id, request.enabled()));
    }
}
