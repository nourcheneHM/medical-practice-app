package com.cabinet.scheduling.api;

import com.cabinet.common.exception.ApiException;
import com.cabinet.common.security.AuthenticatedUser;
import com.cabinet.common.security.CurrentUser;
import com.cabinet.common.security.Role;
import com.cabinet.doctor.domain.Doctor;
import com.cabinet.doctor.domain.DoctorRepository;
import com.cabinet.scheduling.domain.Unavailability;
import com.cabinet.scheduling.domain.WorkingHours;
import com.cabinet.scheduling.service.AvailabilityService;
import com.cabinet.scheduling.service.AvailabilityService.Interval;
import com.cabinet.scheduling.service.BookingWindow;
import com.cabinet.scheduling.service.SlotService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Doctors' working hours, unavailability and free slots. {@code {doctor}} is a doctor id or {@code me}. Schedules:
 * the doctor (own) and secretaries; free slots: patients, secretaries and doctors. Admins: no access.
 */
@RestController
@RequestMapping("/api/v1/doctors/{doctor}")
@Tag(name = "Doctor availability", description = "Working hours, unavailability and free slots")
public class AvailabilityController {

    static final Duration MAX_SLOT_RANGE = Duration.ofDays(31);

    private final AvailabilityService availability;
    private final SlotService slots;
    private final DoctorRepository doctors;
    private final AppointmentViews views;

    public AvailabilityController(AvailabilityService availability, SlotService slots, DoctorRepository doctors,
                                  AppointmentViews views) {
        this.availability = availability;
        this.slots = slots;
        this.doctors = doctors;
        this.views = views;
    }

    public record IntervalDto(@NotNull @Min(1) @Max(7) Integer dayOfWeek, @NotNull LocalTime startTime,
                              @NotNull LocalTime endTime) {
        static IntervalDto of(WorkingHours w) {
            return new IntervalDto(w.getDayOfWeek(), w.getStartTime(), w.getEndTime());
        }
    }

    public record PeriodRequest(@NotNull OffsetDateTime startAt, @NotNull OffsetDateTime endAt) {
    }

    public record UnavailabilityView(UUID id, UUID doctorId, Instant startAt, Instant endAt) {
        static UnavailabilityView of(Unavailability u) {
            return new UnavailabilityView(u.getId(), u.getDoctorId(), u.getStartAt(), u.getEndAt());
        }
    }

    public record SlotView(Instant start, Instant end) {
    }

    // ---------------------------------------------------------------- working hours

    @GetMapping("/working-hours")
    @PreAuthorize("hasAnyRole('DOCTOR', 'SECRETARY')")
    @Operation(summary = "Weekly working hours (local Africa/Tunis times; breaks are the gaps)")
    public List<IntervalDto> workingHours(@PathVariable @Parameter(description = "Doctor id or 'me'") String doctor) {
        return availability.workingHours(resolve(doctor)).stream().map(IntervalDto::of).toList();
    }

    @PutMapping("/working-hours")
    @PreAuthorize("hasAnyRole('DOCTOR', 'SECRETARY')")
    @Operation(summary = "Replace the weekly working hours", description = "Existing appointments are never changed.")
    public List<IntervalDto> replaceWorkingHours(@PathVariable String doctor,
                                                 @RequestBody @Size(max = 70) List<@Valid IntervalDto> intervals) {
        List<Interval> parsed = intervals.stream()
                .map(i -> new Interval(i.dayOfWeek(), i.startTime(), i.endTime())).toList();
        return availability.replaceWorkingHours(resolve(doctor), parsed).stream().map(IntervalDto::of).toList();
    }

    // ---------------------------------------------------------------- unavailability

    @GetMapping("/unavailabilities")
    @PreAuthorize("hasAnyRole('DOCTOR', 'SECRETARY')")
    @Operation(summary = "Unavailability periods overlapping [from, to) (≤ 366 days)")
    public List<UnavailabilityView> unavailabilities(
            @PathVariable String doctor,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to) {
        return availability.unavailability(resolve(doctor), from.toInstant(), to.toInstant()).stream()
                .map(UnavailabilityView::of).toList();
    }

    @PostMapping("/unavailabilities/preview")
    @PreAuthorize("hasAnyRole('DOCTOR', 'SECRETARY')")
    @Operation(summary = "List the appointments a new unavailability would conflict with (saves nothing)")
    public Map<String, List<Object>> preview(@PathVariable String doctor, @Valid @RequestBody PeriodRequest request) {
        Role role = CurrentUser.require().role();
        return Map.of("conflictingAppointments", views.forRole(role,
                availability.preview(resolve(doctor), request.startAt().toInstant(), request.endAt().toInstant())));
    }

    @PostMapping("/unavailabilities")
    @PreAuthorize("hasAnyRole('DOCTOR', 'SECRETARY')")
    @Operation(summary = "Add an unavailability period",
            description = "409 UNAVAILABILITY_CONFLICT with conflictingAppointments while any upcoming appointment "
                    + "overlaps: reschedule or cancel them, then resend. Appointments are never changed automatically.")
    public ResponseEntity<UnavailabilityView> create(@PathVariable String doctor,
                                                     @Valid @RequestBody PeriodRequest request) {
        Role role = CurrentUser.require().role();
        UUID doctorId = resolve(doctor);
        Unavailability saved = availability.create(doctorId, request.startAt().toInstant(),
                request.endAt().toInstant(), conflicts -> views.forRole(role, conflicts));
        return ResponseEntity.created(URI.create("/api/v1/doctors/" + doctorId + "/unavailabilities/" + saved.getId()))
                .body(UnavailabilityView.of(saved));
    }

    @DeleteMapping("/unavailabilities/{unavailabilityId}")
    @PreAuthorize("hasAnyRole('DOCTOR', 'SECRETARY')")
    @Operation(summary = "Remove an unavailability period")
    public ResponseEntity<Void> delete(@PathVariable String doctor, @PathVariable UUID unavailabilityId) {
        availability.delete(resolve(doctor), unavailabilityId);
        return ResponseEntity.noContent().build();
    }

    // ---------------------------------------------------------------- slots

    @GetMapping("/slots")
    @PreAuthorize("hasAnyRole('PATIENT', 'DOCTOR', 'SECRETARY')")
    @Operation(summary = "Free slots of an active doctor within [from, to) (≤ 31 days) and the caller's booking window")
    public List<SlotView> slots(
            @PathVariable String doctor,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to) {
        Instant start = from.toInstant();
        Instant end = to.toInstant();
        if (!start.isBefore(end) || Duration.between(start, end).compareTo(MAX_SLOT_RANGE) > 0) {
            throw ApiException.fieldError("to", "must be after from, within 31 days");
        }
        Doctor profile = doctors.findActiveById(resolve(doctor)).orElseThrow(() -> ApiException.notFound("Doctor"));
        BookingWindow window = CurrentUser.require().role() == Role.PATIENT ? BookingWindow.PATIENT : BookingWindow.STAFF;
        return slots.freeSlots(profile.getUserId(), profile.getAppointmentDurationMinutes(), start, end, window)
                .stream().map(s -> new SlotView(s.start(), s.end())).toList();
    }

    private static UUID resolve(String doctor) {
        AuthenticatedUser caller = CurrentUser.require();
        if ("me".equals(doctor)) {
            return caller.id();
        }
        try {
            return UUID.fromString(doctor);
        } catch (IllegalArgumentException e) {
            throw ApiException.fieldError("doctor", "must be a doctor id or 'me'");
        }
    }
}
