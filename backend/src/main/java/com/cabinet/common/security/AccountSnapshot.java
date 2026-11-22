package com.cabinet.common.security;

import java.util.UUID;

/**
 * The security-relevant state of an account, read from the database on every authenticated request.
 * Keeps {@code common.security} independent of the {@code user} module's JPA entity.
 * The login lockout is deliberately absent: it never affects existing sessions (approved Option B).
 */
public record AccountSnapshot(UUID id, Role role, boolean enabled, int tokenVersion, boolean mustChangePassword) {
}
