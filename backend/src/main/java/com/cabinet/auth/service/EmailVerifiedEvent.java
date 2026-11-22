package com.cabinet.auth.service;

import java.util.UUID;

/**
 * Published when an account's e-mail is proven (verification link, or a reset/setup link). The patient module
 * reacts after commit by trying to link the account to a patient profile.
 */
public record EmailVerifiedEvent(UUID userId) {
}
