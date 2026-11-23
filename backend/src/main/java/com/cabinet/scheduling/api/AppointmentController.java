package com.cabinet.scheduling.api;

import com.cabinet.common.persistence.DeadlockRetry;
import com.cabinet.common.security.CurrentUser;
import com.cabinet.common.security.Role;
import com.cabinet.scheduling.domain.Appointment;
import com.cabinet.scheduling.domain.AppointmentChange;
import com.cabinet.scheduling.domain.AppointmentStatus;
import com.cabinet.scheduling.service.AppointmentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Appointments (approved plan §5–§11). Patients, secretaries and doctors only (admins: 403). Responses depend on the
 * caller's role ({@link AppointmentViews}) and are FullCalendar-ready.
 */
@RestController
@RequestMapping("/api/v1/appointments")
@Tag(name = "Appointments")
public class AppointmentController {

    @Autowired
    private AppointmentService appointments;
    @Autowired
    private AppointmentViews views;
    @Autowired
    private DeadlockRetry deadlockRetry;

    public record BookRequest(
            @Schema(description = "Required for patients and secretaries; doctors may omit it (own agenda only)")
            UUID doctorId,
            @Schema(description = "Required for secretaries and doctors; ignored for patients (self)") UUID patientId,
            @NotNull @Schema(description = "ISO-8601 with offset, e.g. 2026-11-20T09:30:00+01:00") OffsetDateTime startAt) {
    }

    public record StatusRequest(@NotNull @Schema(description = "ANNULE, TERMINE or ABSENT") AppointmentStatus status) {
    }

    public record RescheduleRequest(
            @NotNull OffsetDateTime startAt,
            @Schema(description = "Secretaries only: move to another doctor") UUID doctorId) {
    }

    public record Values(UUID doctorId, Instant start, Instant end, AppointmentStatus status) {
    }

    public record HistoryEntry(AppointmentChange.Type changeType, Instant changedAt, UUID changedBy, Values previous,
                               Values next) {
        static HistoryEntry of(AppointmentChange c) {
            Values previous = c.getPreviousStatus() == null ? null : new Values(c.getPreviousDoctorId(),
                    c.getPreviousStartAt(), c.getPreviousEndAt(), c.getPreviousStatus());
            return new HistoryEntry(c.getChangeType(), c.getChangedAt(), c.getChangedBy(), previous,
                    new Values(c.getNewDoctorId(), c.getNewStartAt(), c.getNewEndAt(), c.getNewStatus()));
        }
    }

    private Object view(Appointment appointment) {
        return views.forRole(CurrentUser.require().role(), appointment);
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('PATIENT', 'SECRETARY', 'DOCTOR')")
    @Operation(summary = "Book an appointment (status CONFIRME)",
            description = "Patient: self. Secretary: any active patient. Doctor: own agenda, authorized patients. "
                    + "409 SLOT_UNAVAILABLE, SLOT_CONFLICT, PATIENT_OVERLAP, PATIENT_PROFILE_PENDING.")
    @ApiResponse(responseCode = "201", content = @Content(schema = @Schema(oneOf = {
            AppointmentViews.PatientView.class, AppointmentViews.DoctorView.class,
            AppointmentViews.SecretaryView.class})))
    public ResponseEntity<Object> book(@Valid @RequestBody BookRequest request) {
        // a concurrent booking of the same slot may make PostgreSQL abort this transaction as a deadlock victim: the
        // whole transaction is run once more and then ends normally (e.g. 409 SLOT_CONFLICT)
        Appointment created = deadlockRetry.once("Booking", () -> appointments.book(request.doctorId(),
                request.patientId(), request.startAt().toInstant()));
        return ResponseEntity.created(URI.create("/api/v1/appointments/" + created.getId())).body(view(created));
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('PATIENT', 'SECRETARY', 'DOCTOR')")
    @Operation(summary = "Appointments overlapping [from, to) (≤ 62 days) within the caller's scope",
            description = "FullCalendar events source.")
    public List<Object> search(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
            @RequestParam(required = false) UUID doctorId,
            @RequestParam(required = false) UUID patientId,
            @RequestParam(required = false) AppointmentStatus status) {
        Role role = CurrentUser.require().role();
        return views.forRole(role, appointments.search(from.toInstant(), to.toInstant(), doctorId, patientId, status));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('PATIENT', 'SECRETARY', 'DOCTOR')")
    public Object get(@PathVariable UUID id) {
        return view(appointments.get(id));
    }

    @PatchMapping("/{id}/status")
    @PreAuthorize("hasAnyRole('SECRETARY', 'DOCTOR', 'PATIENT')")
    @Operation(summary = "Cancel (before the start) or mark TERMINE/ABSENT (after the start)",
            description = "409 INVALID_STATUS_TRANSITION otherwise. Doctors: own appointments. Patients: ANNULE only, "
                    + "own appointments, at least 24 hours before the start (409 CANCELLATION_TOO_LATE with "
                    + "cancellableUntil; 403 for another status; 404 for another patient's appointment).")
    public Object changeStatus(@PathVariable UUID id, @Valid @RequestBody StatusRequest request) {
        return view(appointments.changeStatus(id, request.status()));
    }

    @PatchMapping("/{id}/reschedule")
    @PreAuthorize("hasAnyRole('SECRETARY', 'DOCTOR')")
    @Operation(summary = "Move a confirmed appointment (same id)",
            description = "Secretary: time and doctor. Doctor: own appointments, time only.")
    public Object reschedule(@PathVariable UUID id, @Valid @RequestBody RescheduleRequest request) {
        return view(deadlockRetry.once("Reschedule", () -> appointments.reschedule(id, request.startAt().toInstant(),
                request.doctorId())));
    }

    @GetMapping("/{id}/history")
    @PreAuthorize("hasAnyRole('SECRETARY', 'DOCTOR')")
    @Operation(summary = "History of the appointment (creation, reschedules, status changes), oldest first")
    public List<HistoryEntry> history(@PathVariable UUID id) {
        return appointments.history(id).stream().map(HistoryEntry::of).toList();
    }
}
