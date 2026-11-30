package com.cabinet.patient.api;

import com.cabinet.common.validation.EmailMasking;
import com.cabinet.patient.api.PatientRequests.CreateProfileRequest;
import com.cabinet.patient.api.PatientRequests.LinkRequest;
import com.cabinet.patient.api.PatientViews.AdminView;
import com.cabinet.patient.domain.PatientLinkRequest;
import com.cabinet.patient.service.PatientLinkingService;
import com.cabinet.patient.service.PatientService;
import com.cabinet.user.api.UserDtos.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin screens that need patients: a minimal search (for account linking) and the account-linking queue. Admins only
 * ever receive the minimal view (id, file number, names, birth date, masked e-mail, active, linked).
 */
@RestController
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Patients (admin)", description = "Minimal patient data for linking and assignments")
public class AdminPatientController {

    @Autowired
    private PatientService patients;
    @Autowired
    private PatientLinkingService linking;

    /** A pending account and the profiles that might be its file. */
    public record PendingLinkView(UUID requestId, PatientLinkRequest.Reason reason, Instant createdAt,
                                  AccountView account, List<AdminView> candidates) {
    }

    /** The pending account: id, names, registration birth date (may be null), masked e-mail. */
    public record AccountView(UUID userId, String firstName, String lastName, LocalDate birthDate,
                              String maskedEmail) {
    }

    @GetMapping("/api/v1/admin/patients")
    @Operation(summary = "Minimal patient search for account linking (admin)",
            description = "Includes the masked e-mail, which helps avoid a wrong link. The assignment workflow uses "
                    + "GET /assignments/patients instead, without any e-mail (OBS-19).")
    public PageResponse<AdminView> search(
            @RequestParam(required = false) @Size(max = 100) String q,
            @RequestParam(defaultValue = "true") boolean active,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(PatientService.MAX_PAGE_SIZE) int size) {
        return PageResponse.from(patients.search(q, active, page, size).map(AdminView::of));
    }

    @GetMapping("/api/v1/patient-links")
    @Operation(summary = "Patient accounts waiting to be linked to a profile, oldest first")
    public PageResponse<PendingLinkView> pending(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(PatientService.MAX_PAGE_SIZE) int size) {
        return PageResponse.from(linking.pending(page, size).map(p -> new PendingLinkView(
                p.request().getId(), p.request().getReason(), p.request().getCreatedAt(),
                new AccountView(p.account().getId(), p.account().getFirstName(), p.account().getLastName(),
                        p.account().getRegistrationBirthDate(), EmailMasking.mask(p.account().getEmail())),
                p.candidates().stream().map(AdminView::of).toList())));
    }

    @PostMapping("/api/v1/patient-links/{userId}/link")
    @Operation(summary = "Link the pending account to an existing profile",
            description = "409 PATIENT_ALREADY_LINKED if the profile already has an account.")
    public AdminView link(@PathVariable UUID userId, @Valid @RequestBody LinkRequest request) {
        return AdminView.of(linking.link(userId, request.patientId()));
    }

    @PostMapping("/api/v1/patient-links/{userId}/create-profile")
    @Operation(summary = "Create a new profile from the pending account and link it",
            description = "409 PATIENT_BIRTH_DATE_MISSING if the account has no birth date; 409 DUPLICATE_PATIENT "
                    + "unless confirmDuplicate=true.")
    public AdminView createProfile(@PathVariable UUID userId,
                                   @RequestBody(required = false) CreateProfileRequest request) {
        boolean confirm = request != null && Boolean.TRUE.equals(request.confirmDuplicate());
        return AdminView.of(linking.createProfile(userId, confirm));
    }
}
