package com.cabinet.doctor.api;

import com.cabinet.doctor.domain.DoctorPatientAssignment;
import com.cabinet.doctor.service.AssignmentService;
import com.cabinet.patient.api.PatientViews.AssignmentPatientView;
import com.cabinet.patient.service.PatientService;
import com.cabinet.patient.domain.PatientRepository;
import com.cabinet.user.api.UserDtos.PageResponse;
import com.cabinet.user.domain.UserAccountRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Doctor-patient assignments (admin only). Creation and revocation are audited; history is kept. */
@RestController
@RequestMapping("/api/v1/assignments")
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Assignments (admin)", description = "Explicit doctor access to a patient")
public class AssignmentController {

    @Autowired
    private AssignmentService assignments;
    @Autowired
    private UserAccountRepository users;
    @Autowired
    private PatientRepository patients;
    @Autowired
    private PatientService patientSearch;

    public record AssignRequest(@NotNull UUID doctorId, @NotNull UUID patientId) {
    }

    /** Own schema name: other modules also have a DoctorRef, and the OpenAPI document keeps one schema per name. */
    @Schema(name = "AssignmentDoctorRef")
    public record DoctorRef(UUID id, String firstName, String lastName) {
    }

    /** The patient is an AssignmentPatientView (OBS-19, approved C5): no e-mail in the assignment workflow. */
    public record AssignmentView(UUID id, DoctorRef doctor, AssignmentPatientView patient, boolean active, Instant assignedAt,
                                 UUID assignedBy, Instant revokedAt, UUID revokedBy) {
    }

    private AssignmentView view(DoctorPatientAssignment a) {
        DoctorRef doctor = users.findById(a.getDoctorId())
                .map(u -> new DoctorRef(u.getId(), u.getFirstName(), u.getLastName())).orElse(null);
        AssignmentPatientView patient = patients.findById(a.getPatientId()).map(AssignmentPatientView::of).orElse(null);
        return new AssignmentView(a.getId(), doctor, patient, a.isActive(), a.getAssignedAt(), a.getAssignedBy(),
                a.getRevokedAt(), a.getRevokedBy());
    }

    @PostMapping
    @Transactional
    @Operation(summary = "Assign a patient to a doctor",
            description = "400 NOT_A_DOCTOR; 404 unknown patient; 409 ASSIGNMENT_EXISTS if already active.")
    public ResponseEntity<AssignmentView> assign(@Valid @RequestBody AssignRequest request) {
        AssignmentView created = view(assignments.assign(request.doctorId(), request.patientId()));
        return ResponseEntity.created(URI.create("/api/v1/assignments/" + created.id())).body(created);
    }

    @PatchMapping("/{id}/revoke")
    @Transactional
    @Operation(summary = "Revoke an assignment (kept in history; idempotent)")
    public AssignmentView revoke(@PathVariable UUID id) {
        return view(assignments.revoke(id));
    }

    @GetMapping
    @Transactional(readOnly = true)
    @Operation(summary = "List assignments, newest first")
    public PageResponse<AssignmentView> list(
            @RequestParam(required = false) UUID doctorId,
            @RequestParam(required = false) UUID patientId,
            @RequestParam(required = false) Boolean active,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return PageResponse.from(assignments.search(doctorId, patientId, active, page, size).map(this::view));
    }

    @GetMapping("/patients")
    @Transactional(readOnly = true)
    @Operation(summary = "Patient search for a new assignment",
            description = "Same search as /admin/patients (name or file number), returning AssignmentPatientView: "
                    + "no e-mail and no account-link flag (OBS-19).")
    public PageResponse<AssignmentPatientView> searchPatients(
            @RequestParam(required = false) @Size(max = 100) String q,
            @RequestParam(defaultValue = "true") boolean active,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(PatientService.MAX_PAGE_SIZE) int size) {
        return PageResponse.from(patientSearch.search(q, active, page, size).map(AssignmentPatientView::of));
    }
}
