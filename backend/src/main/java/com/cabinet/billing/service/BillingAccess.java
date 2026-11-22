package com.cabinet.billing.service;

import com.cabinet.common.security.AuthenticatedUser;
import com.cabinet.common.security.CurrentUser;
import com.cabinet.common.security.Role;
import java.util.Arrays;
import org.springframework.security.access.AccessDeniedException;

/**
 * Service-level role checks (approved plan §4), in addition to {@code @PreAuthorize} on the controllers. Invoice access
 * is for secretaries (and each patient for their own invoices); admins only get metadata-only billing administration;
 * doctors get nothing.
 */
final class BillingAccess {

    private BillingAccess() {
    }

    static AuthenticatedUser require(Role... allowed) {
        AuthenticatedUser user = CurrentUser.require();
        if (Arrays.stream(allowed).noneMatch(r -> r == user.role())) {
            throw new AccessDeniedException("Billing: role not allowed");
        }
        return user;
    }
}
