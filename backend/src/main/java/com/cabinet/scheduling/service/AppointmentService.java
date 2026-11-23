package com.cabinet.scheduling.service;

import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import com.cabinet.common.security.AuthenticatedUser;
import com.cabinet.common.security.CurrentUser;
import com.cabinet.common.security.Role;
import com.cabinet.doctor.domain.Doctor;
import com.cabinet.doctor.service.DoctorService;
import com.cabinet.patient.domain.Patient;
import com.cabinet.patient.domain.PatientRepository;
import com.cabinet.patient.service.PatientAccessService;
import com.cabinet.patient.service.PatientSelfService;
import com.cabinet.scheduling.domain.Appointment;
import com.cabinet.scheduling.domain.AppointmentChange;
import com.cabinet.scheduling.domain.AppointmentChangeRepository;
import com.cabinet.scheduling.domain.AppointmentRepository;
import com.cabinet.scheduling.domain.AppointmentStatus;
import com.cabinet.user.domain.UserAccount;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import com.cabinet.notification.service.NotificationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Booking, lifecycle and rescheduling of appointments (approved plan §5–§7). The database is the final authority on
 * overlaps (exclusion constraints) and on unavailability (trigger); their violations become 409 SLOT_CONFLICT,
 * PATIENT_OVERLAP or SLOT_UNAVAILABLE through the global constraint mapping. Every change writes a history row in
 * the same transaction and, for bookings, cancellations and reschedules, a notification in the same transaction
 * (Phase 5 outbox), delivered after commit by the notification dispatcher.
 */
@Service
public class AppointmentService {

    static final Duration MAX_CALENDAR_RANGE = Duration.ofDays(62);

    @Autowired
    private AppointmentRepository appointments;
    @Autowired
    private AppointmentChangeRepository changes;
    @Autowired
    private PatientRepository patients;
    @Autowired
    private PatientSelfService patientSelf;
    @Autowired
    private PatientAccessService access;
    @Autowired
    private DoctorService doctors;
    @Autowired
    private SlotService slots;
    @Autowired
    private NotificationService notifications;
    @Autowired
    private SlotWriteLocks slotLocks;
    @Autowired
    private Clock clock;

    // ---------------------------------------------------------------- booking

    /**
     * Books a CONFIRME appointment. Patient: self only. Secretary: any active patient. Doctor: own agenda only and
     * patients authorized through {@link PatientAccessService}. Admins never reach this (controller).
     */
    @Transactional
    public Appointment book(UUID doctorIdParam, UUID patientIdParam, Instant startAt) {
        AuthenticatedUser caller = CurrentUser.require();
        UUID doctorId;
        Patient patient;
        BookingWindow window;
        switch (caller.role()) {
            case PATIENT -> {
                doctorId = require(doctorIdParam, "doctorId");
                patient = patientSelf.requireOwnPatient();
                window = BookingWindow.PATIENT;
            }
            case SECRETARY -> {
                doctorId = require(doctorIdParam, "doctorId");
                patient = patients.findById(require(patientIdParam, "patientId"))
                        .orElseThrow(() -> ApiException.notFound("Patient"));
                window = BookingWindow.STAFF;
            }
            case DOCTOR -> {
                if (doctorIdParam != null && !doctorIdParam.equals(caller.id())) {
                    throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.ACCESS_DENIED,
                            "Doctors can only book appointments in their own agenda.");
                }
                doctorId = caller.id();
                patient = access.requireDoctorAccess(caller.id(), require(patientIdParam, "patientId"));
                window = BookingWindow.STAFF;
            }
            default -> throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.ACCESS_DENIED,
                    "You are not allowed to perform this action.");
        }
        requireActive(patient);
        Doctor doctor = requireBookableDoctor(doctorId);
        int duration = doctor.getAppointmentDurationMinutes();
        if (!slots.isBookable(doctorId, duration, startAt, window)) {
            throw slotUnavailable();
        }
        // competing writes for this doctor or patient wait here, so the loser meets the committed winner (409)
        slotLocks.lock(List.of(doctorId), patient.getId());
        Instant now = clock.instant();
        Appointment appointment = appointments.saveAndFlush(Appointment.book(doctorId, patient.getId(), startAt,
                startAt.plus(Duration.ofMinutes(duration)), caller.id(), now));
        changes.save(AppointmentChange.record(AppointmentChange.Type.CREATED, appointment, null, caller.id(), now));
        notifications.enqueueBooked(appointment);
        return appointment;
    }

    // ---------------------------------------------------------------- reading

    /** Calendar search within the caller's scope (patient: own; doctor: own agenda; secretary: all). */
    @Transactional(readOnly = true)
    public List<Appointment> search(Instant from, Instant to, UUID doctorId, UUID patientId,
                                    AppointmentStatus status) {
        if (from == null || to == null || !from.isBefore(to)) {
            throw ApiException.fieldError("to", "must be after from");
        }
        if (Duration.between(from, to).compareTo(MAX_CALENDAR_RANGE) > 0) {
            throw ApiException.fieldError("to", "the range must not exceed 62 days");
        }
        AuthenticatedUser caller = CurrentUser.require();
        UUID forcedDoctor = caller.role() == Role.DOCTOR ? caller.id() : null;
        UUID forcedPatient = caller.role() == Role.PATIENT ? patientSelf.requireOwnPatient().getId() : null;
        return appointments.search(from, to, forcedDoctor, forcedPatient, doctorId, patientId, status);
    }

    /** One appointment within the caller's scope; 404 otherwise. */
    @Transactional(readOnly = true)
    public Appointment get(UUID id) {
        Appointment appointment = appointments.findById(id).orElseThrow(() -> ApiException.notFound("Appointment"));
        requireInScope(appointment, CurrentUser.require());
        return appointment;
    }

    /** History (staff only: secretary any, doctor own). */
    @Transactional(readOnly = true)
    public List<AppointmentChange> history(UUID id) {
        get(id);
        return changes.findByAppointmentIdOrderByChangedAtAscIdAsc(id);
    }

    // ---------------------------------------------------------------- lifecycle

    /**
     * CONFIRME → TERMINE | ABSENT (after the start) | ANNULE (before the start); PLANIFIE → CONFIRME | ANNULE (before
     * the start). Terminal states never change. Secretary: all appointments; doctor: own. Patient: cancellation
     * (ANNULE) of their own PLANIFIE/CONFIRME appointment only, at least 24 hours before the start
     * ({@link PatientCancellationPolicy}); other targets 403, other patients' appointments 404, terminal statuses 409
     * INVALID_STATUS_TRANSITION, later than 24 hours before the start 409 CANCELLATION_TOO_LATE.
     */
    @Transactional
    public Appointment changeStatus(UUID id, AppointmentStatus target) {
        AuthenticatedUser caller = CurrentUser.require();
        Appointment appointment = lockInScope(id, caller);
        Instant now = clock.instant();
        boolean started = !now.isBefore(appointment.getStartAt());
        AppointmentStatus from = appointment.getStatus();
        if (caller.role() == Role.PATIENT) {
            requirePatientCancellation(appointment, from, target, now);
        }
        boolean allowed = switch (from) {
            case PLANIFIE -> (target == AppointmentStatus.CONFIRME || target == AppointmentStatus.ANNULE) && !started;
            case CONFIRME -> (target == AppointmentStatus.ANNULE && !started)
                    || ((target == AppointmentStatus.TERMINE || target == AppointmentStatus.ABSENT) && started);
            default -> false;
        };
        if (!allowed) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_STATUS_TRANSITION,
                    "Cannot change this appointment from " + from + " to " + target + " now.");
        }
        AppointmentChange.Snapshot before = AppointmentChange.Snapshot.of(appointment);
        appointment.changeStatus(target, caller.id(), now);
        appointments.flush();
        changes.save(AppointmentChange.record(AppointmentChange.Type.STATUS_CHANGED, appointment, before, caller.id(),
                now));
        if (target == AppointmentStatus.ANNULE) {
            notifications.enqueueCancelled(appointment);
        }
        return appointment;
    }

    // ---------------------------------------------------------------- rescheduling

    /**
     * Moves a CONFIRME, not yet started appointment in place (same id). Secretary: time and doctor; doctor: own
     * appointments, time only. One UPDATE: the exclusion constraints compare the new range with the other rows, so if
     * the new slot is taken nothing changes and the old slot is kept; on success the old slot is freed in the same
     * commit. A RESCHEDULED history row keeps the previous and new values.
     */
    @Transactional
    public Appointment reschedule(UUID id, Instant newStart, UUID newDoctorParam) {
        AuthenticatedUser caller = CurrentUser.require();
        Appointment appointment = lockInScope(id, caller);
        Instant now = clock.instant();
        if (appointment.getStatus() != AppointmentStatus.CONFIRME || !now.isBefore(appointment.getStartAt())) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_STATUS_TRANSITION,
                    "Only confirmed appointments that have not started can be rescheduled.");
        }
        UUID newDoctorId = newDoctorParam == null ? appointment.getDoctorId() : newDoctorParam;
        if (caller.role() == Role.DOCTOR && !newDoctorId.equals(caller.id())) {
            throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.ACCESS_DENIED,
                    "Doctors can only reschedule within their own agenda.");
        }
        Patient patient = patients.findById(appointment.getPatientId()).orElseThrow();
        requireActive(patient);
        Doctor doctor = requireBookableDoctor(newDoctorId);
        int duration = doctor.getAppointmentDurationMinutes();
        Instant newEnd = newStart.plus(Duration.ofMinutes(duration));
        if (newDoctorId.equals(appointment.getDoctorId()) && newStart.equals(appointment.getStartAt())
                && newEnd.equals(appointment.getEndAt())) {
            return appointment;   // nothing changes
        }
        if (!slots.isBookable(newDoctorId, duration, newStart, BookingWindow.STAFF)) {
            throw slotUnavailable();
        }
        // old and new doctor (old and new slot) and the patient: competing writes wait here (see SlotWriteLocks)
        slotLocks.lock(List.of(appointment.getDoctorId(), newDoctorId), appointment.getPatientId());
        AppointmentChange.Snapshot before = AppointmentChange.Snapshot.of(appointment);
        appointment.moveTo(newDoctorId, newStart, newEnd, caller.id(), now);
        appointments.flush();
        changes.save(AppointmentChange.record(AppointmentChange.Type.RESCHEDULED, appointment, before, caller.id(),
                now));
        notifications.enqueueRescheduled(appointment, before.doctorId(), before.startAt());
        return appointment;
    }

    // ---------------------------------------------------------------- helpers

    /** Checked on the locked row, so a concurrent change by staff is seen before deciding. */
    private static void requirePatientCancellation(Appointment appointment, AppointmentStatus from,
                                                   AppointmentStatus target, Instant now) {
        if (target != AppointmentStatus.ANNULE) {
            throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.ACCESS_DENIED,
                    "Patients can only cancel their own appointments.");
        }
        if (from != AppointmentStatus.CONFIRME && from != AppointmentStatus.PLANIFIE) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_STATUS_TRANSITION,
                    "Cannot change this appointment from " + from + " to " + target + " now.");
        }
        if (!PatientCancellationPolicy.allows(appointment.getStartAt(), now)) {
            throw ApiException.conflict(ErrorCode.CANCELLATION_TOO_LATE,
                            "Online cancellation is possible until 24 hours before the appointment. "
                                    + "Please call the practice.")
                    .with("cancellableUntil", PatientCancellationPolicy.cancellableUntil(appointment.getStartAt()));
        }
    }

    private Appointment lockInScope(UUID id, AuthenticatedUser caller) {
        Appointment appointment = appointments.findByIdForUpdate(id)
                .orElseThrow(() -> ApiException.notFound("Appointment"));
        requireInScope(appointment, caller);
        return appointment;
    }

    private void requireInScope(Appointment appointment, AuthenticatedUser caller) {
        boolean inScope = switch (caller.role()) {
            case SECRETARY -> true;
            case DOCTOR -> appointment.getDoctorId().equals(caller.id());
            case PATIENT -> patients.findById(appointment.getPatientId())
                    .map(p -> caller.id().equals(p.getUserId())).orElse(false);
            default -> false;
        };
        if (!inScope) {
            throw ApiException.notFound("Appointment");
        }
    }

    /** An enabled DOCTOR account with its profile; else 404 / 400 NOT_A_DOCTOR. */
    private Doctor requireBookableDoctor(UUID doctorId) {
        UserAccount account = doctors.requireDoctorAccount(doctorId);
        if (!account.isEnabled()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.NOT_A_DOCTOR, "This doctor account is disabled.");
        }
        return doctors.ensureProfile(doctorId, null);
    }

    private static void requireActive(Patient patient) {
        if (!patient.isActive()) {
            throw ApiException.conflict(ErrorCode.CONFLICT, "This patient profile is archived.");
        }
    }

    private static UUID require(UUID value, String field) {
        if (value == null) {
            throw ApiException.fieldError(field, "must not be null");
        }
        return value;
    }

    static ApiException slotUnavailable() {
        return ApiException.conflict(ErrorCode.SLOT_UNAVAILABLE,
                "This time is not an available slot of the doctor (working hours, unavailability or booking window).");
    }
}
