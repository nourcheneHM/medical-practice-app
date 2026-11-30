package com.cabinet.auth.service;

import com.cabinet.auth.domain.TokenType;
import com.cabinet.auth.domain.VerificationToken;
import com.cabinet.auth.domain.VerificationTokenRepository;
import com.cabinet.common.config.AppProperties;
import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import jakarta.annotation.PostConstruct;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Issues and redeems single-use e-mailed links. All methods join the caller's transaction. */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class VerificationTokenService {

    @Autowired
    private VerificationTokenRepository tokens;
    @Autowired
    private Clock clock;
    @Autowired
    private AppProperties props;

    private AppProperties.Tokens config;

    @PostConstruct
    void init() {
        this.config = props.tokens();
    }

    public Duration verificationLifetime() {
        return Duration.ofHours(config.verificationHours());
    }

    public Duration passwordResetLifetime() {
        return Duration.ofMinutes(config.passwordResetMinutes());
    }

    /** Creates a link token and returns the raw value (to put in the e-mail; never stored). */
    public String issue(UUID userId, TokenType type, Duration lifetime) {
        String raw = TokenCodec.newToken();
        Instant now = clock.instant();
        tokens.save(new VerificationToken(userId, type, TokenCodec.hash(raw), now, now.plus(lifetime)));
        return raw;
    }

    /** True if a link of this type was sent to this account less than the cooldown ago (mail-flood protection). */
    public boolean inCooldown(UUID userId, TokenType type) {
        Instant after = clock.instant().minusSeconds(config.resendCooldownSeconds());
        return tokens.existsByUserIdAndTypeAndCreatedAtAfter(userId, type, after);
    }

    /**
     * Redeems a link exactly once and returns the account id. Unknown, expired, already used, or lost race:
     * 400 INVALID_TOKEN (the same answer in every case).
     */
    public UUID redeem(String rawToken, TokenType type) {
        Instant now = clock.instant();
        VerificationToken token = tokens.findByTokenHashAndType(TokenCodec.hash(rawToken), type)
                .filter(t -> t.isUsableAt(now))
                .orElseThrow(VerificationTokenService::invalid);
        if (tokens.consume(token.getId(), now) != 1) {
            throw invalid();
        }
        return token.getUserId();
    }

    /**
     * OBS-09/18: tells whether a link would be accepted now, without consuming it. Same rule and same answer as
     * {@link #redeem}: a usable link returns normally; unknown, expired or used gives 400 INVALID_TOKEN. Nothing about
     * the account is returned or changed.
     */
    public void check(String rawToken, TokenType type) {
        Instant now = clock.instant();
        tokens.findByTokenHashAndType(TokenCodec.hash(rawToken), type)
                .filter(t -> t.isUsableAt(now))
                .orElseThrow(VerificationTokenService::invalid);
    }

    public void consumeAllOutstanding(UUID userId, TokenType type) {
        tokens.consumeAllOutstanding(userId, type, clock.instant());
    }

    private static ApiException invalid() {
        return new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.INVALID_TOKEN,
                "This link is invalid, has expired or has already been used.");
    }
}
