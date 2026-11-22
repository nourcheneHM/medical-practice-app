package com.cabinet.auth.domain;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface VerificationTokenRepository extends JpaRepository<VerificationToken, UUID> {

    Optional<VerificationToken> findByTokenHashAndType(String tokenHash, TokenType type);

    boolean existsByUserIdAndTypeAndCreatedAtAfter(UUID userId, TokenType type, Instant after);

    /**
     * Conditional consumption: succeeds (returns 1) for exactly one caller, even with simultaneous requests,
     * because PostgreSQL re-checks {@code used_at IS NULL} after waiting for the competing row lock.
     */
    @Modifying(flushAutomatically = true)
    @Query("""
            update VerificationToken t set t.usedAt = :now
             where t.id = :id and t.usedAt is null and t.expiresAt > :now
            """)
    int consume(@Param("id") UUID id, @Param("now") Instant now);

    /** Consumes every other outstanding link of this account and type (e.g. after a successful reset). */
    @Modifying(flushAutomatically = true)
    @Query("""
            update VerificationToken t set t.usedAt = :now
             where t.userId = :userId and t.type = :type and t.usedAt is null
            """)
    int consumeAllOutstanding(@Param("userId") UUID userId, @Param("type") TokenType type, @Param("now") Instant now);
}
