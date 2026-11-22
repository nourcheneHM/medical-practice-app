package com.cabinet.patient.domain;

import com.cabinet.common.validation.PersonNames;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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
import org.hibernate.annotations.Generated;

/**
 * Administrative patient profile (no medical content). It may exist without an online account; {@code userId}
 * links it to the patient's PATIENT account. Profiles are archived, never deleted. The file number is assigned by
 * the database (sequence + trigger) and can never change.
 */
@Entity
@Table(name = "patient")
public class Patient {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Generated
    @Column(name = "file_number", insertable = false, updatable = false, length = 20)
    private String fileNumber;

    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "first_name", nullable = false, length = 100)
    private String firstName;

    @Column(name = "last_name", nullable = false, length = 100)
    private String lastName;

    @Column(name = "birth_date", nullable = false)
    private LocalDate birthDate;

    @Column(length = 30)
    private String phone;

    @Column(length = 254)
    private String email;

    @Column(name = "address_line", length = 200)
    private String addressLine;

    @Column(length = 100)
    private String city;

    @Column(name = "postal_code", length = 20)
    private String postalCode;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", updatable = false)
    private UUID createdBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by")
    private UUID updatedBy;

    protected Patient() {
        // for JPA
    }

    public static Patient create(String firstName, String lastName, LocalDate birthDate, UUID createdBy) {
        Patient patient = new Patient();
        patient.setIdentity(firstName, lastName, birthDate);
        patient.createdBy = createdBy;
        patient.updatedBy = createdBy;
        return patient;
    }

    public static String normalizeEmail(String email) {
        return email == null || email.isBlank() ? null : email.strip().toLowerCase(Locale.ROOT);
    }

    private static String clean(String value) {
        return value == null || value.isBlank() ? null : value.strip().replaceAll("\\s+", " ");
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

    // ------------------------------------------------------------------ changes

    public void setIdentity(String newFirstName, String newLastName, LocalDate newBirthDate) {
        this.firstName = PersonNames.normalize(newFirstName);
        this.lastName = PersonNames.normalize(newLastName);
        this.birthDate = Objects.requireNonNull(newBirthDate, "birth date is required");
    }

    public void setEmail(String newEmail) {
        this.email = normalizeEmail(newEmail);
    }

    /** Contact fields a patient may edit on their own profile. */
    public void setContact(String newPhone, String newAddressLine, String newCity, String newPostalCode) {
        this.phone = clean(newPhone);
        this.addressLine = clean(newAddressLine);
        this.city = clean(newCity);
        this.postalCode = clean(newPostalCode);
    }

    public void linkTo(UUID accountId) {
        if (userId != null && !userId.equals(accountId)) {
            throw new IllegalStateException("Profile already linked to another account");
        }
        this.userId = Objects.requireNonNull(accountId);
    }

    public void setActive(boolean newActive) {
        this.active = newActive;
    }

    public void touchedBy(UUID by) {
        this.updatedBy = by;
    }

    // ------------------------------------------------------------------ reads

    public boolean isLinked() {
        return userId != null;
    }

    public UUID getId() {
        return id;
    }

    public String getFileNumber() {
        return fileNumber;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getFirstName() {
        return firstName;
    }

    public String getLastName() {
        return lastName;
    }

    public LocalDate getBirthDate() {
        return birthDate;
    }

    public String getPhone() {
        return phone;
    }

    public String getEmail() {
        return email;
    }

    public String getAddressLine() {
        return addressLine;
    }

    public String getCity() {
        return city;
    }

    public String getPostalCode() {
        return postalCode;
    }

    public boolean isActive() {
        return active;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public UUID getUpdatedBy() {
        return updatedBy;
    }
}
