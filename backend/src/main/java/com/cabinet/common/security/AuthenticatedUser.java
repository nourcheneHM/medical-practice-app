package com.cabinet.common.security;

import java.util.UUID;

/** Principal of an authenticated request. The role is the one stored in the database, never the token's claim. */
public record AuthenticatedUser(UUID id, Role role) {
}
