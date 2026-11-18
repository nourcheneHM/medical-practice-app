package com.cabinet.patient.api;

import com.cabinet.common.security.AuthenticatedUser;
import com.cabinet.common.security.CurrentUser;
import com.cabinet.common.security.Role;
import com.cabinet.common.exception.ApiException;
import com.cabinet.patient.api.PatientRequests.ActiveRequest;
import com.cabinet.patient.api.PatientRequests.CreatePatientRequest;
import com.cabinet.patient.api.PatientRequests.UpdatePatientRequest;
import com.cabinet.patient.api.PatientViews.DoctorView;
import com.cabinet.patient.api.PatientViews.OwnView;
import com.cabinet.patient.api.PatientViews.SecretaryView;
import com.cabinet.patient.service.PatientAccessService;
import com.cabinet.patient.service.PatientSelfService;
import com.cabinet.patient.service.PatientService;
import com.cabinet.user.api.UserDtos.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Administrative patient profiles. Secretaries manage them; a doctor reads the patients they are authorized for
 * (identity only); a patient reads their own profile. Admins never receive a full profile. No delete endpoint.
 */
@RestController
@RequestMapping("/api/v1/patients")
@Tag(name = "Patients", description = "Administrative patient profiles (no medical content)")
public class PatientController {

    private final PatientService patients;
    private final PatientAccessService access;
    private final PatientSelfService self;

    public PatientController(PatientService patients, PatientAccessService access, PatientSelfService self) {
        this.patients = patients;
        this.access = access;
        this.self = self;
    }

    @GetMapping
    @PreAuthorize("hasRole('SECRETARY')")
    @Operation(summary = "Search patients (secretary)", description = "q: name, file number, phone or e-mail. "
            + "Archived profiles are listed only with active=false.")
    public PageResponse<SecretaryView> search(
            @RequestParam(required = false) @Size(max = 100) String q,
            @RequestParam(defaultValue = "true") boolean active,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(PatientService.MAX_PAGE_SIZE) int size) {
        return PageResponse.from(patients.search(q, active, page, size).map(SecretaryView::of));
    }

    @PostMapping
    @PreAuthorize("hasRole('SECRETARY')")
    @Operation(summary = "Create a patient profile (secretary)",
            description = "consentRecorded must be true. 409 DUPLICATE_PATIENT lists duplicateFileNumbers; resend "
                    + "with confirmDuplicate=true for a genuine homonym.")
    public ResponseEntity<SecretaryView> create(@Valid @RequestBody CreatePatientRequest request) {
        SecretaryView created = SecretaryView.of(
                patients.create(request.data(), Boolean.TRUE.equals(request.confirmDuplicate())));
        return ResponseEntity.created(URI.create("/api/v1/patients/" + created.id())).body(created);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('SECRETARY', 'DOCTOR', 'PATIENT')")
    @Operation(summary = "Read a patient profile",
            description = "Secretary: full view. Doctor: identity view, only for authorized patients (else 404). "
                    + "Patient: own profile only (else 404).")
    @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(
            oneOf = {SecretaryView.class, DoctorView.class, OwnView.class})))
    public Object get(@PathVariable UUID id) {
        AuthenticatedUser user = CurrentUser.require();
        if (user.role() == Role.SECRETARY) {
            return SecretaryView.of(patients.get(id));
        }
        if (user.role() == Role.DOCTOR) {
            return DoctorView.of(access.requireDoctorAccess(user.id(), id));
        }
        if (self.isOwn(id)) {
            return OwnView.of(patients.get(id));
        }
        throw ApiException.notFound("Patient");
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('SECRETARY')")
    @Operation(summary = "Replace a patient profile's administrative fields (secretary)")
    public SecretaryView update(@PathVariable UUID id, @Valid @RequestBody UpdatePatientRequest request) {
        return SecretaryView.of(patients.update(id, request.data(), Boolean.TRUE.equals(request.confirmDuplicate())));
    }

    @PatchMapping("/{id}/active")
    @PreAuthorize("hasRole('SECRETARY')")
    @Operation(summary = "Archive (active=false) or restore a patient profile (secretary). Profiles are never deleted")
    public SecretaryView setActive(@PathVariable UUID id, @Valid @RequestBody ActiveRequest request) {
        return SecretaryView.of(patients.setActive(id, request.active()));
    }
}
