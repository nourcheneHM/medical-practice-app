package com.cabinet.scheduling.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

/**
 * One entry of an appointment's history (append-only: the application role cannot update or delete it). Keeps the
 * previous and new doctor, times and status of every change.
 */
@Entity
@Immutable
@Table(name = "appointment_change")
public class AppointmentChange {

    public enum Type { CREATED, RESCHEDULED, STATUS_CHANGED }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "appointment_id", nullable = false)
    private UUID appointmentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "change_type", nullable = false, length = 20)
    private Type changeType;

    @Column(name = "changed_by")
    private UUID changedBy;

    @Column(name = "changed_at", nullable = false)
    private Instant changedAt;

    @Column(name = "previous_doctor_id")
    private UUID previousDoctorId;

    @Column(name = "previous_start_at")
    private Instant previousStartAt;

    @Column(name = "previous_end_at")
    private Instant previousEndAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "previous_status", length = 20)
    private AppointmentStatus previousStatus;

    @Column(name = "new_doctor_id", nullable = false)
    private UUID newDoctorId;

    @Column(name = "new_start_at", nullable = false)
    private Instant newStartAt;

    @Column(name = "new_end_at", nullable = false)
    private Instant newEndAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "new_status", nullable = false, length = 20)
    private AppointmentStatus newStatus;

    protected AppointmentChange() {
        // for JPA
    }

    /** Snapshot of the scheduling fields taken before a change. */
    public record Snapshot(UUID doctorId, Instant startAt, Instant endAt, AppointmentStatus status) {
        public static Snapshot of(Appointment a) {
            return new Snapshot(a.getDoctorId(), a.getStartAt(), a.getEndAt(), a.getStatus());
        }
    }

    public static AppointmentChange record(Type type, Appointment after, Snapshot before, UUID by, Instant at) {
        AppointmentChange c = new AppointmentChange();
        c.appointmentId = after.getId();
        c.changeType = type;
        c.changedBy = by;
        c.changedAt = at;
        if (before != null) {
            c.previousDoctorId = before.doctorId();
            c.previousStartAt = before.startAt();
            c.previousEndAt = before.endAt();
            c.previousStatus = before.status();
        }
        c.newDoctorId = after.getDoctorId();
        c.newStartAt = after.getStartAt();
        c.newEndAt = after.getEndAt();
        c.newStatus = after.getStatus();
        return c;
    }

    public UUID getId() {
        return id;
    }

    public UUID getAppointmentId() {
        return appointmentId;
    }

    public Type getChangeType() {
        return changeType;
    }

    public UUID getChangedBy() {
        return changedBy;
    }

    public Instant getChangedAt() {
        return changedAt;
    }

    public UUID getPreviousDoctorId() {
        return previousDoctorId;
    }

    public Instant getPreviousStartAt() {
        return previousStartAt;
    }

    public Instant getPreviousEndAt() {
        return previousEndAt;
    }

    public AppointmentStatus getPreviousStatus() {
        return previousStatus;
    }

    public UUID getNewDoctorId() {
        return newDoctorId;
    }

    public Instant getNewStartAt() {
        return newStartAt;
    }

    public Instant getNewEndAt() {
        return newEndAt;
    }

    public AppointmentStatus getNewStatus() {
        return newStatus;
    }
}
