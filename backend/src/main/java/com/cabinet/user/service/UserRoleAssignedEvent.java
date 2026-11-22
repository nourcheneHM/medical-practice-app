package com.cabinet.user.service;

import com.cabinet.common.security.Role;
import java.util.UUID;

/**
 * Published inside the transaction that creates a staff account or changes its role, so other modules can react in
 * the same transaction (e.g. the doctor module creates the doctor profile).
 */
public record UserRoleAssignedEvent(UUID userId, Role role) {
}
