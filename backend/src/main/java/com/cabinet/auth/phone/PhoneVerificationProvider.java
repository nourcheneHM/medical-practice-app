package com.cabinet.auth.phone;

/**
 * Verifies a Firebase ID token (signature, expiry, audience = our project) and returns its claims.
 * Firebase in the application; a stub in the tests (which never contact Firebase).
 *
 * @throws PhoneVerificationException.Unavailable when phone verification is not configured
 * @throws PhoneVerificationException.Failed      when the token is not a valid ID token of our project
 */
public interface PhoneVerificationProvider {

    PhoneTokenClaims verify(String idToken);
}
