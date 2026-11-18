package com.cabinet.doctor.domain;

import com.cabinet.user.domain.UserAccount;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Doctor profile, one per DOCTOR account (primary key = the user id). */
@Entity
@Table(name = "doctor")
public class Doctor {

    public static final int DEFAULT_DURATION_MINUTES = 30;

    @Id
    @Column(name = "user_id")
    private UUID userId;

    /** Read-only view of the account (names, role, enabled). */
    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", insertable = false, updatable = false)
    private UserAccount user;

    @Column(length = 100)
    private String specialty;

    @Column(name = "appointment_duration_minutes", nullable = false)
    private int appointmentDurationMinutes = DEFAULT_DURATION_MINUTES;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by")
    private UUID updatedBy;

    protected Doctor() {
        // for JPA
    }

    public Doctor(UUID userId, UUID createdBy) {
        this.userId = userId;
        this.updatedBy = createdBy;
    }

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = Instant.now();
    }

    public void setSpecialty(String newSpecialty, UUID by) {
        this.specialty = newSpecialty == null || newSpecialty.isBlank() ? null : newSpecialty.strip();
        this.updatedBy = by;
    }

    /** Only administrators call this (enforced by the controller). */
    public void setAppointmentDuration(int minutes, UUID by) {
        this.appointmentDurationMinutes = minutes;
        this.updatedBy = by;
    }

    public UUID getUserId() {
        return userId;
    }

    public UserAccount getUser() {
        return user;
    }

    public String getSpecialty() {
        return specialty;
    }

    public int getAppointmentDurationMinutes() {
        return appointmentDurationMinutes;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public UUID getUpdatedBy() {
        return updatedBy;
    }
}
