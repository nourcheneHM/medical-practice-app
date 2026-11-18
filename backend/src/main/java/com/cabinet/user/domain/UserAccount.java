package com.cabinet.user.domain;

import com.cabinet.common.security.Role;
import com.cabinet.common.validation.PersonNames;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * Login identity (table {@code users}). Security-relevant state changes go through the methods below so the
 * rules hold everywhere: password and status changes bump {@code tokenVersion} (ending older sessions), any
 * change of phone number resets its verification, and the forced-change flag is cleared by a new password.
 * There are deliberately no public setters.
 */
@Entity
@Table(name = "users")
public class UserAccount {

    public static final String BOOTSTRAP_FIRST_NAME = "Administrateur";
    public static final String BOOTSTRAP_LAST_NAME = "Initial";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, length = 254)
    private String email;

    /** NULL only for a pending staff account whose password was never set (database CHECK). */
    @Column(name = "password_hash")
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Role role;

    @Column(name = "first_name", nullable = false, length = 100)
    private String firstName;

    @Column(name = "last_name", nullable = false, length = 100)
    private String lastName;

    @Column(name = "reg_birth_date")
    private LocalDate registrationBirthDate;

    @Column(name = "email_verified", nullable = false)
    private boolean emailVerified;

    @Column(length = 30)
    private String phone;

    @Column(name = "phone_verified", nullable = false)
    private boolean phoneVerified;

    @Column(nullable = false)
    private boolean enabled = true;

    @Column(name = "failed_login_count", nullable = false)
    private int failedLoginCount;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "token_version", nullable = false)
    private int tokenVersion;

    @Column(name = "must_change_password", nullable = false)
    private boolean mustChangePassword;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected UserAccount() {
        // for JPA
    }

    /** Emails are stored trimmed and lowercased; the database also enforces case-insensitive uniqueness. */
    public static String normalizeEmail(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }

    /** Generic factory (used directly by tests and the bootstrap); names are required. */
    public static UserAccount create(String email, String passwordHash, Role role, String firstName, String lastName) {
        UserAccount account = new UserAccount();
        account.email = normalizeEmail(email);
        account.passwordHash = passwordHash;
        account.role = role;
        account.firstName = PersonNames.normalize(firstName);
        account.lastName = PersonNames.normalize(lastName);
        return account;
    }

    /** Self-registered patient: has a password, e-mail not yet verified, phone (optional) not verified. */
    public static UserAccount registerPatient(String email, String passwordHash, String firstName, String lastName,
                                             LocalDate birthDate, String phone) {
        UserAccount account = create(email, Objects.requireNonNull(passwordHash), Role.PATIENT, firstName, lastName);
        account.registrationBirthDate = birthDate;
        account.phone = phone;
        return account;
    }

    /** Staff account created by an admin: no password until the setup link is redeemed. */
    public static UserAccount pendingStaff(String email, Role role, String firstName, String lastName) {
        if (role == Role.PATIENT) {
            throw new IllegalArgumentException("Patients cannot be created as pending staff accounts");
        }
        return create(email, null, role, firstName, lastName);
    }

    /** First administrator: e-mail considered verified, password must be changed at first login. */
    public static UserAccount bootstrapAdmin(String email, String passwordHash) {
        UserAccount account = create(email, Objects.requireNonNull(passwordHash), Role.ADMIN,
                BOOTSTRAP_FIRST_NAME, BOOTSTRAP_LAST_NAME);
        account.emailVerified = true;
        account.mustChangePassword = true;
        return account;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    // ------------------------------------------------------------------ state changes

    public void rename(String newFirstName, String newLastName) {
        this.firstName = PersonNames.normalize(newFirstName);
        this.lastName = PersonNames.normalize(newLastName);
    }

    /** The only way to change the number: an actual change (or clearing) always resets the verification. */
    public void changePhone(String newPhone) {
        if (!Objects.equals(phone, newPhone)) {
            this.phone = newPhone;
            this.phoneVerified = false;
        }
    }

    /** Stores a number proven through Firebase. */
    public void verifyPhone(String verifiedPhone) {
        this.phone = Objects.requireNonNull(verifiedPhone);
        this.phoneVerified = true;
    }

    public void markEmailVerified() {
        this.emailVerified = true;
    }

    /**
     * Password set through an e-mailed link (reset or staff setup): ends every session, clears the lockout and
     * the forced-change flag, and proves ownership of the mailbox. Never re-enables a disabled account.
     */
    public void resetPassword(String newHash) {
        this.passwordHash = Objects.requireNonNull(newHash);
        this.emailVerified = true;
        this.failedLoginCount = 0;
        this.lockedUntil = null;
        this.mustChangePassword = false;
        this.tokenVersion++;
    }

    /** Password changed by the logged-in user: other sessions end; the caller receives a new token. */
    public void changePassword(String newHash) {
        this.passwordHash = Objects.requireNonNull(newHash);
        this.mustChangePassword = false;
        this.tokenVersion++;
    }

    /** Disabling ends every session at once; re-enabling does not revive old tokens (no version change). */
    public void setEnabled(boolean newEnabled) {
        if (this.enabled && !newEnabled) {
            this.tokenVersion++;
        }
        this.enabled = newEnabled;
    }

    /** Takes effect on the next request (the role is read from the database), so no version change. */
    public void changeRole(Role newRole) {
        this.role = Objects.requireNonNull(newRole);
    }

    // ------------------------------------------------------------------ reads

    public boolean isPasswordSet() {
        return passwordHash != null;
    }

    public boolean isLockedAt(Instant now) {
        return lockedUntil != null && lockedUntil.isAfter(now);
    }

    public UUID getId() {
        return id;
    }

    public String getEmail() {
        return email;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public Role getRole() {
        return role;
    }

    public String getFirstName() {
        return firstName;
    }

    public String getLastName() {
        return lastName;
    }

    public LocalDate getRegistrationBirthDate() {
        return registrationBirthDate;
    }

    public boolean isEmailVerified() {
        return emailVerified;
    }

    public String getPhone() {
        return phone;
    }

    public boolean isPhoneVerified() {
        return phoneVerified;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public int getFailedLoginCount() {
        return failedLoginCount;
    }

    public Instant getLockedUntil() {
        return lockedUntil;
    }

    public int getTokenVersion() {
        return tokenVersion;
    }

    public boolean isMustChangePassword() {
        return mustChangePassword;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
