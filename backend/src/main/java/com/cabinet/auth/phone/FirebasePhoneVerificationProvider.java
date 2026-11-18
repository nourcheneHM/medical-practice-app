package com.cabinet.auth.phone;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthException;
import com.google.firebase.auth.FirebaseToken;
import java.time.Instant;
import java.util.Map;

/** Verifies ID tokens with the Firebase Admin SDK (signature, expiry, issuer and audience = our project). */
public class FirebasePhoneVerificationProvider implements PhoneVerificationProvider {

    private final FirebaseAuth auth;

    public FirebasePhoneVerificationProvider(FirebaseAuth auth) {
        this.auth = auth;
    }

    @Override
    public PhoneTokenClaims verify(String idToken) {
        FirebaseToken token;
        try {
            token = auth.verifyIdToken(idToken);
        } catch (FirebaseAuthException | IllegalArgumentException e) {
            throw new PhoneVerificationException.Failed("Firebase ID token rejected", e);
        }
        Map<String, Object> claims = token.getClaims();
        String phone = claims.get("phone_number") instanceof String s ? s : null;
        String provider = claims.get("firebase") instanceof Map<?, ?> firebase
                && firebase.get("sign_in_provider") instanceof String p ? p : null;
        Instant authTime = claims.get("auth_time") instanceof Number n ? Instant.ofEpochSecond(n.longValue()) : null;
        return new PhoneTokenClaims(phone, provider, authTime);
    }
}
