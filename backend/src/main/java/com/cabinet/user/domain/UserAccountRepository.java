package com.cabinet.user.domain;

import com.cabinet.common.security.Role;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface UserAccountRepository extends JpaRepository<UserAccount, UUID> {

    /** Emails are stored normalised (trimmed, lowercased); callers pass a normalised value. */
    Optional<UserAccount> findByEmail(String email);

    boolean existsByEmail(String email);

    boolean existsByRole(Role role);

    /** Row lock for security-relevant changes (password, status, version), so concurrent changes serialise. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from UserAccount u where u.id = :id")
    Optional<UserAccount> findByIdForUpdate(@Param("id") UUID id);

    /** Another account already holding this number as verified (the partial unique index is the authority). */
    @Query("select count(u) > 0 from UserAccount u where u.phone = :phone and u.phoneVerified = true and u.id <> :id")
    boolean existsOtherWithVerifiedPhone(@Param("phone") String phone, @Param("id") UUID id);

    @Query("""
            select u from UserAccount u
             where (:role is null or u.role = :role)
               and (:enabled is null or u.enabled = :enabled)
               and (:pattern is null
                    or lower(u.email) like :pattern escape '\\'
                    or lower(u.firstName) like :pattern escape '\\'
                    or lower(u.lastName) like :pattern escape '\\')
            """)
    Page<UserAccount> search(@Param("role") Role role, @Param("enabled") Boolean enabled,
                             @Param("pattern") String pattern, Pageable pageable);

    /**
     * Records a failed login atomically (one UPDATE, row-locked by PostgreSQL), so concurrent attempts are all
     * counted. An expired lock restarts the count at 1. Reaching {@code max} sets {@code locked_until}.
     * Does nothing while the account is locked (a locked account's attempts are neither counted nor extend the lock).
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE users SET
                failed_login_count = CASE WHEN locked_until IS NOT NULL AND locked_until <= :now
                                          THEN 1 ELSE failed_login_count + 1 END,
                locked_until = CASE
                    WHEN (CASE WHEN locked_until IS NOT NULL AND locked_until <= :now
                               THEN 1 ELSE failed_login_count + 1 END) >= :max THEN :lockUntil
                    WHEN locked_until IS NOT NULL AND locked_until <= :now THEN NULL
                    ELSE locked_until END,
                updated_at = :now
            WHERE id = :id AND (locked_until IS NULL OR locked_until <= :now)
            """, nativeQuery = true)
    int registerFailedLogin(@Param("id") UUID id, @Param("now") Instant now, @Param("max") int max,
                            @Param("lockUntil") Instant lockUntil);

    /** Successful login: clears the counter and any expired lock. */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE users SET failed_login_count = 0, locked_until = NULL, updated_at = :now
            WHERE id = :id AND (failed_login_count <> 0 OR locked_until IS NOT NULL)
            """, nativeQuery = true)
    int resetFailedLogins(@Param("id") UUID id, @Param("now") Instant now);
}
