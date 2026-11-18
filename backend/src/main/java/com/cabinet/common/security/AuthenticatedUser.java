package com.cabinet.common.security;

import java.util.UUID;

/**
 * Principal of an authenticated request. The role and the forced-change flag are the ones stored in the
 * database, never the token's claims.
 */
public record AuthenticatedUser(UUID id, Role role, boolean mustChangePassword) {

    public AuthenticatedUser(UUID id, Role role) {
        this(id, role, false);
    }
}
