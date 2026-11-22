package com.cabinet.auth.phone;

import java.time.Instant;

/**
 * The claims of a verified Firebase ID token that matter here: {@code phone_number},
 * {@code firebase.sign_in_provider} and {@code auth_time}. Any of them may be null.
 */
public record PhoneTokenClaims(String phoneNumber, String signInProvider, Instant authTime) {
}
