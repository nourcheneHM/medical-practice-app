package com.cabinet.user.service;

import com.cabinet.audit.AuditAction;
import com.cabinet.audit.AuditService;
import com.cabinet.auth.domain.TokenType;
import com.cabinet.auth.service.AccountEmailEvent;
import com.cabinet.auth.service.VerificationTokenService;
import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import com.cabinet.common.security.CurrentUser;
import com.cabinet.common.security.Role;
import com.cabinet.user.domain.UserAccount;
import com.cabinet.user.domain.UserAccountRepository;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admin user management (the controller restricts it to ADMIN). Rules: staff accounts only are created here
 * (patients register themselves); patients' roles cannot be changed and nobody can become a patient; an
 * administrator cannot disable or change the role of their own account.
 */
@Service
public class UserAdminService {

    public static final int MAX_PAGE_SIZE = 100;

    @Autowired
    private UserAccountRepository users;
    @Autowired
    private VerificationTokenService tokens;
    @Autowired
    private ApplicationEventPublisher events;
    @Autowired
    private AuditService audit;

    /** Audit target of a role change (OBS-08); the target id is the user whose role changed. */
    static final String ROLE_AUDIT_TARGET = "USER_ROLE";

    @Transactional(readOnly = true)
    public Page<UserAccount> search(Role role, Boolean enabled, String query, int page, int size) {
        String pattern = query == null || query.isBlank() ? null
                : "%" + escapeLike(query.strip().toLowerCase(Locale.ROOT)) + "%";
        PageRequest pageable = PageRequest.of(page, Math.min(size, MAX_PAGE_SIZE),
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("id")));
        return users.search(role, enabled, pattern, pageable);
    }

    @Transactional(readOnly = true)
    public UserAccount get(UUID id) {
        return users.findById(id).orElseThrow(() -> ApiException.notFound("User"));
    }

    /** Pending account (no password) + "set your password" e-mail after commit, link valid 24 hours. */
    @Transactional
    public UserAccount createStaff(String email, String firstName, String lastName, Role role) {
        requireStaffRole(role);
        String normalized = UserAccount.normalizeEmail(email);
        if (users.existsByEmail(normalized)) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.EMAIL_ALREADY_EXISTS,
                    "An account with this email already exists.");
        }
        UserAccount user = users.saveAndFlush(UserAccount.pendingStaff(normalized, role, firstName, lastName));
        events.publishEvent(new UserRoleAssignedEvent(user.getId(), role));
        String raw = tokens.issue(user.getId(), TokenType.PASSWORD_RESET, tokens.verificationLifetime());
        events.publishEvent(new AccountEmailEvent(AccountEmailEvent.Kind.STAFF_SETUP, user.getId(), user.getEmail(),
                user.getFirstName(), raw));
        return user;
    }

    /** Optional fields: null names are left unchanged; the phone changes only when provided. */
    @Transactional
    public UserAccount update(UUID id, String firstName, String lastName, boolean phoneProvided, String phone) {
        UserAccount user = lockedUser(id);
        user.rename(firstName != null ? firstName : user.getFirstName(),
                lastName != null ? lastName : user.getLastName());
        if (phoneProvided) {
            user.changePhone(phone);
        }
        users.flush();
        return user;
    }

    @Transactional
    public UserAccount changeRole(UUID id, Role role) {
        requireNotSelf(id);
        UserAccount user = lockedUser(id);
        if (user.getRole() == Role.PATIENT || role == Role.PATIENT) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.ROLE_CHANGE_NOT_ALLOWED,
                    "Roles can only be changed between DOCTOR, SECRETARY and ADMIN.");
        }
        boolean changed = user.getRole() != role;
        user.changeRole(role);
        users.flush();
        events.publishEvent(new UserRoleAssignedEvent(user.getId(), role));
        if (changed) {
            // OBS-08 (approved C2): who changed whose role, and when; the roles themselves are not stored (the audit log
            // carries no content by design). Same transaction as the change; refused changes are not recorded.
            audit.record(AuditAction.UPDATE, ROLE_AUDIT_TARGET, user.getId());
        }
        return user;
    }

    /** Disabling ends the user's sessions immediately; re-enabling does not revive old tokens. */
    @Transactional
    public UserAccount setEnabled(UUID id, boolean enabled) {
        if (!enabled) {
            requireNotSelf(id);
        }
        UserAccount user = lockedUser(id);
        user.setEnabled(enabled);
        users.flush();
        return user;
    }

    private UserAccount lockedUser(UUID id) {
        return users.findByIdForUpdate(id).orElseThrow(() -> ApiException.notFound("User"));
    }

    private static void requireNotSelf(UUID id) {
        if (CurrentUser.require().id().equals(id)) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.CANNOT_MODIFY_SELF,
                    "You cannot disable your own account or change your own role.");
        }
    }

    private static void requireStaffRole(Role role) {
        if (role == Role.PATIENT) {
            throw ApiException.fieldError("role", "must be DOCTOR, SECRETARY or ADMIN (patients register themselves)");
        }
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
