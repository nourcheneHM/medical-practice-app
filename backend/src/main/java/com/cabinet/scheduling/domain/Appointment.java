package com.cabinet.scheduling.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/**
 * An appointment. It stores its own start and end, so a later change of the doctor's default duration never alters it.
 * Never deleted. Double booking is prevented by the database (exclusion constraints, V12).
 */
@Entity
@Table(name = "appointment")
public class Appointment {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "doctor_id", nullable = false)
    private UUID doctorId;

    @Column(name = "patient_id", nullable = false, updatable = false)
    private UUID patientId;

    @Column(name = "start_at", nullable = false)
    private Instant startAt;

    @Column(name = "end_at", nullable = false)
    private Instant endAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AppointmentStatus status;

    @Column(name = "created_by", updatable = false)
    private UUID createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_by")
    private UUID updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(nullable = false)
    private long version;

    protected Appointment() {
        // for JPA
    }

    public static Appointment book(UUID doctorId, UUID patientId, Instant startAt, Instant endAt, UUID by,
                                   Instant now) {
        Appointment a = new Appointment();
        a.doctorId = doctorId;
        a.patientId = patientId;
        a.startAt = startAt;
        a.endAt = endAt;
        a.status = AppointmentStatus.CONFIRME;
        a.createdBy = by;
        a.createdAt = now;
        a.updatedBy = by;
        a.updatedAt = now;
        return a;
    }

    public void changeStatus(AppointmentStatus newStatus, UUID by, Instant now) {
        this.status = newStatus;
        touch(by, now);
    }

    public void moveTo(UUID newDoctorId, Instant newStart, Instant newEnd, UUID by, Instant now) {
        this.doctorId = newDoctorId;
        this.startAt = newStart;
        this.endAt = newEnd;
        touch(by, now);
    }

    private void touch(UUID by, Instant now) {
        this.updatedBy = by;
        this.updatedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public UUID getDoctorId() {
        return doctorId;
    }

    public UUID getPatientId() {
        return patientId;
    }

    public Instant getStartAt() {
        return startAt;
    }

    public Instant getEndAt() {
        return endAt;
    }

    public AppointmentStatus getStatus() {
        return status;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public UUID getUpdatedBy() {
        return updatedBy;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public long getVersion() {
        return version;
    }
}
