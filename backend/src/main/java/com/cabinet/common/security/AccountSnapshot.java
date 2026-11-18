package com.cabinet.common.security;

import java.time.Instant;
import java.util.UUID;

/**
 * The security-relevant state of an account, read from the database on every authenticated request.
 * Keeps {@code common.security} independent of the {@code user} module's JPA entity.
 */
public record AccountSnapshot(UUID id, Role role, boolean enabled, Instant lockedUntil) {

    /** True while a login lockout is in force. Used by login (Phase 1); NOT by the per-request token check (Option B). */
    public boolean isLockedAt(Instant now) {
        return lockedUntil != null && lockedUntil.isAfter(now);
    }
}
