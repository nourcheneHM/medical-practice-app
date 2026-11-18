package com.cabinet.scheduling.service;

import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ConstraintNames;
import com.cabinet.common.exception.ErrorCode;
import com.cabinet.common.security.AuthenticatedUser;
import com.cabinet.common.security.CurrentUser;
import com.cabinet.common.security.Role;
import com.cabinet.doctor.service.DoctorService;
import com.cabinet.scheduling.domain.Appointment;
import com.cabinet.scheduling.domain.AppointmentRepository;
import com.cabinet.scheduling.domain.AppointmentStatus;
import com.cabinet.scheduling.domain.Unavailability;
import com.cabinet.scheduling.domain.UnavailabilityRepository;
import com.cabinet.scheduling.domain.WorkingHours;
import com.cabinet.scheduling.domain.WorkingHoursRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Doctors' working hours and unavailability (approved plan §4, §8). A doctor manages their own schedule, a secretary
 * any doctor's; admins never reach this (controller). Nothing here ever cancels or moves an appointment.
 */
@Service
public class AvailabilityService {

    static final Duration MAX_RANGE = Duration.ofDays(366);

    private final WorkingHoursRepository workingHours;
    private final UnavailabilityRepository unavailability;
    private final AppointmentRepository appointments;
    private final DoctorService doctors;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final Clock clock;

    public AvailabilityService(WorkingHoursRepository workingHours, UnavailabilityRepository unavailability,
                               AppointmentRepository appointments, DoctorService doctors, JdbcTemplate jdbc,
                               TransactionTemplate tx, Clock clock) {
        this.workingHours = workingHours;
        this.unavailability = unavailability;
        this.appointments = appointments;
        this.doctors = doctors;
        this.jdbc = jdbc;
        this.tx = tx;
        this.clock = clock;
    }

    public record Interval(int dayOfWeek, LocalTime startTime, LocalTime endTime) {
    }

    // ---------------------------------------------------------------- working hours

    @Transactional(readOnly = true)
    public List<WorkingHours> workingHours(UUID doctorId) {
        requireScope(doctorId);
        return workingHours.findByDoctorIdOrderByDayOfWeekAscStartTimeAsc(doctorId);
    }

    /** Replaces the whole week. Existing appointments are never affected. */
    @Transactional
    public List<WorkingHours> replaceWorkingHours(UUID doctorId, List<Interval> intervals) {
        UUID by = requireScope(doctorId);
        validate(intervals);
        lockDoctor(doctorId);
        workingHours.deleteAllOfDoctor(doctorId);
        Instant now = clock.instant();
        workingHours.saveAllAndFlush(intervals.stream()
                .map(i -> new WorkingHours(doctorId, i.dayOfWeek(), i.startTime(), i.endTime(), by, now)).toList());
        return workingHours.findByDoctorIdOrderByDayOfWeekAscStartTimeAsc(doctorId);
    }

    private static void validate(List<Interval> intervals) {
        List<Interval> sorted = new ArrayList<>(intervals);
        sorted.sort(Comparator.comparingInt(Interval::dayOfWeek).thenComparing(Interval::startTime));
        for (int i = 0; i < sorted.size(); i++) {
            Interval current = sorted.get(i);
            if (!current.startTime().isBefore(current.endTime())) {
                throw ApiException.fieldError("intervals[" + i + "]", "startTime must be before endTime");
            }
            if (i > 0 && sorted.get(i - 1).dayOfWeek() == current.dayOfWeek()
                    && current.startTime().isBefore(sorted.get(i - 1).endTime())) {
                throw ApiException.fieldError("intervals", "intervals of the same day must not overlap");
            }
        }
    }

    // ---------------------------------------------------------------- unavailability

    @Transactional(readOnly = true)
    public List<Unavailability> unavailability(UUID doctorId, Instant from, Instant to) {
        requireScope(doctorId);
        requireRange(from, to);
        return unavailability.findOverlapping(doctorId, from, to);
    }

    /** The upcoming appointments an unavailability over [start, end) would conflict with. Saves nothing. */
    @Transactional(readOnly = true)
    public List<Appointment> preview(UUID doctorId, Instant start, Instant end) {
        requireScope(doctorId);
        requirePeriod(start, end);
        return conflicts(doctorId, start, end);
    }

    /**
     * Saves the unavailability only if no PLANIFIE/CONFIRME appointment overlaps it; otherwise 409
     * UNAVAILABILITY_CONFLICT with the conflicting appointments (rendered by {@code renderer}), and nothing is saved.
     * The insert is re-checked by the database guard under a lock on the doctor's row, so a booking committed between
     * the check and the save is detected too.
     */
    public <V> Unavailability create(UUID doctorId, Instant start, Instant end,
                                     Function<List<Appointment>, List<V>> renderer) {
        UUID by = requireScope(doctorId);
        requirePeriod(start, end);
        List<Appointment> conflicts = conflicts(doctorId, start, end);
        if (!conflicts.isEmpty()) {
            throw conflict(renderer.apply(conflicts));
        }
        try {
            return tx.execute(status -> unavailability.saveAndFlush(
                    new Unavailability(doctorId, start, end, by, clock.instant())));
        } catch (DataIntegrityViolationException e) {
            if (ConstraintNames.contains(e, "unavailability_appointment_conflict")) {
                throw conflict(renderer.apply(conflicts(doctorId, start, end)));
            }
            throw e;
        }
    }

    @Transactional
    public void delete(UUID doctorId, UUID unavailabilityId) {
        requireScope(doctorId);
        Unavailability u = unavailability.findById(unavailabilityId)
                .filter(x -> x.getDoctorId().equals(doctorId))
                .orElseThrow(() -> ApiException.notFound("Unavailability"));
        unavailability.delete(u);
    }

    private List<Appointment> conflicts(UUID doctorId, Instant start, Instant end) {
        return appointments.findOverlapping(doctorId, start, end, AppointmentStatus.SCHEDULED);
    }

    private static ApiException conflict(List<?> rendered) {
        return ApiException.conflict(ErrorCode.UNAVAILABILITY_CONFLICT,
                        "Appointments overlap this period. Reschedule or cancel them, then try again.")
                .with("conflictingAppointments", rendered);
    }

    private void requirePeriod(Instant start, Instant end) {
        if (start == null || end == null || !start.isBefore(end)) {
            throw ApiException.fieldError("endAt", "must be after startAt");
        }
        if (start.isBefore(clock.instant())) {
            throw ApiException.fieldError("startAt", "must not be in the past");
        }
        if (Duration.between(start, end).compareTo(MAX_RANGE) > 0) {
            throw ApiException.fieldError("endAt", "an unavailability cannot exceed 366 days");
        }
    }

    private static void requireRange(Instant from, Instant to) {
        if (from == null || to == null || !from.isBefore(to)) {
            throw ApiException.fieldError("to", "must be after from");
        }
        if (Duration.between(from, to).compareTo(MAX_RANGE) > 0) {
            throw ApiException.fieldError("to", "the range must not exceed 366 days");
        }
    }

    /** Serialises schedule changes of one doctor (same row lock as the availability guard). */
    private void lockDoctor(UUID doctorId) {
        jdbc.queryForList("SELECT 1 FROM doctor WHERE user_id = ? FOR UPDATE", doctorId);
    }

    /**
     * Doctor: own schedule only (another doctor's → 404). Secretary: any doctor. The target must be a DOCTOR account;
     * its profile is created if missing. Returns the caller's id.
     */
    private UUID requireScope(UUID doctorId) {
        AuthenticatedUser caller = CurrentUser.require();
        if (caller.role() == Role.DOCTOR && !caller.id().equals(doctorId)) {
            throw ApiException.notFound("Doctor");
        }
        if (caller.role() != Role.DOCTOR && caller.role() != Role.SECRETARY) {
            throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.ACCESS_DENIED,
                    "You are not allowed to perform this action.");
        }
        doctors.requireDoctorAccount(doctorId);
        doctors.ensureProfile(doctorId, caller.id());
        return caller.id();
    }
}
