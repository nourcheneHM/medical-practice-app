package com.cabinet.auth.service;

import com.cabinet.auth.phone.PhoneTokenClaims;
import com.cabinet.auth.phone.PhoneVerificationException;
import com.cabinet.auth.phone.PhoneVerificationProvider;
import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import com.cabinet.common.security.CurrentUser;
import com.cabinet.common.validation.PhoneNumbers;
import com.cabinet.user.domain.UserAccount;
import com.cabinet.user.domain.UserAccountRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Stores the phone number proven through Firebase. The backend never trusts a "verified" flag from the client:
 * the number comes from the verified ID token's {@code phone_number} claim. The token must come from a phone
 * sign-in that happened within the last 5 minutes (not an old token being replayed).
 * A verified number belongs to at most one account; the partial unique index decides races (409).
 */
@Service
public class PhoneVerificationService {

    static final Duration MAX_SIGN_IN_AGE = Duration.ofMinutes(5);
    private static final Duration CLOCK_SKEW = Duration.ofMinutes(1);

    private final PhoneVerificationProvider provider;
    private final UserAccountRepository users;
    private final Clock clock;
    private final TransactionTemplate tx;

    public PhoneVerificationService(PhoneVerificationProvider provider, UserAccountRepository users, Clock clock,
                                    TransactionTemplate tx) {
        this.provider = provider;
        this.users = users;
        this.clock = clock;
        this.tx = tx;
    }

    public UserAccount verify(String idToken) {
        UUID userId = CurrentUser.require().id();
        String phone = verifiedPhone(idToken);   // network call to Google: outside the transaction
        return tx.execute(status -> {
            UserAccount user = users.findByIdForUpdate(userId).orElseThrow();
            if (user.isPhoneVerified() && phone.equals(user.getPhone())) {
                return user;   // idempotent
            }
            if (users.existsOtherWithVerifiedPhone(phone, userId)) {
                throw alreadyVerified();
            }
            user.verifyPhone(phone);
            users.flush();     // a unique-index violation surfaces here, inside the service (→ 409)
            return user;
        });
    }

    private String verifiedPhone(String idToken) {
        PhoneTokenClaims claims;
        try {
            claims = provider.verify(idToken);
        } catch (PhoneVerificationException.Unavailable e) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, ErrorCode.PHONE_VERIFICATION_UNAVAILABLE,
                    "Phone verification is currently unavailable.");
        } catch (PhoneVerificationException.Failed e) {
            throw failed();
        }
        Instant now = clock.instant();
        if (claims.phoneNumber() == null || !PhoneNumbers.isE164Syntax(claims.phoneNumber())
                || !"phone".equals(claims.signInProvider())
                || claims.authTime() == null
                || claims.authTime().isBefore(now.minus(MAX_SIGN_IN_AGE))
                || claims.authTime().isAfter(now.plus(CLOCK_SKEW))) {
            throw failed();
        }
        return claims.phoneNumber();
    }

    private static ApiException failed() {
        return new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.PHONE_VERIFICATION_FAILED,
                "The phone verification could not be confirmed. Please verify the number again.");
    }

    private static ApiException alreadyVerified() {
        return new ApiException(HttpStatus.CONFLICT, ErrorCode.PHONE_ALREADY_VERIFIED,
                "This phone number is already verified on another account.");
    }
}
