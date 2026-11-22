package com.cabinet.support;

import com.cabinet.auth.phone.PhoneTokenClaims;
import com.cabinet.auth.phone.PhoneVerificationException;
import com.cabinet.auth.phone.PhoneVerificationProvider;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Test stand-in for Firebase: an ID token is valid only if a test registered claims for it. */
public class StubPhoneVerificationProvider implements PhoneVerificationProvider {

    private final Map<String, PhoneTokenClaims> tokens = new ConcurrentHashMap<>();
    private volatile boolean unavailable;

    public void register(String idToken, PhoneTokenClaims claims) {
        tokens.put(idToken, claims);
    }

    public void setUnavailable(boolean unavailable) {
        this.unavailable = unavailable;
    }

    public void reset() {
        tokens.clear();
        unavailable = false;
    }

    @Override
    public PhoneTokenClaims verify(String idToken) {
        if (unavailable) {
            throw new PhoneVerificationException.Unavailable();
        }
        PhoneTokenClaims claims = tokens.get(idToken);
        if (claims == null) {
            throw new PhoneVerificationException.Failed("unknown test token", null);
        }
        return claims;
    }
}
