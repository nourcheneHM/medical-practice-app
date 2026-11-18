package com.cabinet.patient.api;

import com.cabinet.patient.api.PatientRequests.OwnContactRequest;
import com.cabinet.patient.api.PatientViews.OwnView;
import com.cabinet.patient.service.PatientSelfService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The logged-in patient's own administrative profile. 409 PATIENT_PROFILE_PENDING while linking is pending. */
@RestController
@RequestMapping("/api/v1/patients/me")
@PreAuthorize("hasRole('PATIENT')")
@Tag(name = "My patient file")
public class PatientMeController {

    private final PatientSelfService self;

    public PatientMeController(PatientSelfService self) {
        this.self = self;
    }

    @GetMapping
    @Operation(summary = "My patient profile", description = "409 PATIENT_PROFILE_PENDING while the practice verifies "
            + "the link between the account and the patient file.")
    public OwnView me() {
        return OwnView.of(self.requireOwnPatient());
    }

    @PutMapping
    @Operation(summary = "Edit my phone and address", description = "Names, birth date and e-mail are managed by the practice.")
    public OwnView updateContact(@Valid @RequestBody OwnContactRequest request) {
        return OwnView.of(self.updateOwnContact(request.phone(), request.addressLine(), request.city(),
                request.postalCode()));
    }
}
