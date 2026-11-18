package com.cabinet.doctor.api;

import com.cabinet.common.security.CurrentUser;
import com.cabinet.doctor.service.DoctorService;
import com.cabinet.doctor.service.DoctorService.DoctorProfile;
import com.cabinet.patient.api.PatientViews;
import com.cabinet.patient.domain.PatientRepository;
import com.cabinet.patient.service.PatientService;
import com.cabinet.user.api.UserDtos.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Doctor profiles. Everyone can list active doctors; doctors edit their specialty; admins set the duration. */
@RestController
@RequestMapping("/api/v1/doctors")
@Tag(name = "Doctors")
public class DoctorController {

    private final DoctorService doctors;
    private final PatientRepository patients;

    public DoctorController(DoctorService doctors, PatientRepository patients) {
        this.doctors = doctors;
        this.patients = patients;
    }

    public record DoctorView(UUID id, String firstName, String lastName, String specialty,
                             int appointmentDurationMinutes) {
        static DoctorView of(DoctorProfile p) {
            return new DoctorView(p.user().getId(), p.user().getFirstName(), p.user().getLastName(),
                    p.doctor().getSpecialty(), p.doctor().getAppointmentDurationMinutes());
        }
    }

    /** Admin: specialty and appointment duration. */
    public record AdminDoctorRequest(
            @Size(max = 100) String specialty,
            @NotNull @Min(10) @Max(120) @Schema(description = "10 to 120, multiple of 5") Integer appointmentDurationMinutes) {

        @Schema(hidden = true)
        @AssertTrue(message = "appointmentDurationMinutes must be a multiple of 5")
        public boolean isDurationMultipleOfFive() {
            return appointmentDurationMinutes == null || appointmentDurationMinutes % 5 == 0;
        }
    }

    /** Doctor: own specialty only (the appointment duration is set by an admin). */
    public record OwnDoctorRequest(@Size(max = 100) String specialty) {
    }

    @GetMapping
    @Operation(summary = "Active doctors (any authenticated user)")
    public List<DoctorView> list() {
        return doctors.listActive().stream().map(DoctorView::of).toList();
    }

    @GetMapping("/me")
    @PreAuthorize("hasRole('DOCTOR')")
    @Operation(summary = "My doctor profile")
    public DoctorView me() {
        return DoctorView.of(doctors.me());
    }

    @PutMapping("/me")
    @PreAuthorize("hasRole('DOCTOR')")
    @Operation(summary = "Edit my specialty", description = "The appointment duration can only be changed by an admin.")
    public DoctorView updateMe(@Valid @RequestBody OwnDoctorRequest request) {
        return DoctorView.of(doctors.updateOwnSpecialty(request.specialty()));
    }

    @GetMapping("/me/patients")
    @PreAuthorize("hasRole('DOCTOR')")
    @Transactional(readOnly = true)
    @Operation(summary = "Patients I am authorized to see (identity view)")
    public PageResponse<PatientViews.DoctorView> myPatients(
            @RequestParam(required = false) @Size(max = 100) String q,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(PatientService.MAX_PAGE_SIZE) int size) {
        String pattern = q == null || q.isBlank() ? null
                : "%" + q.strip().toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%")
                        .replace("_", "\\_") + "%";
        return PageResponse.from(patients.findAccessibleByDoctor(CurrentUser.require().id(), pattern,
                        PageRequest.of(page, size, Sort.by("lastName", "firstName", "fileNumber")))
                .map(PatientViews.DoctorView::of));
    }

    @GetMapping("/{id}")
    @Operation(summary = "An active doctor (any authenticated user)")
    public DoctorView get(@PathVariable UUID id) {
        return DoctorView.of(doctors.getActive(id));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Set a doctor's specialty and appointment duration (admin)")
    public DoctorView update(@PathVariable UUID id, @Valid @RequestBody AdminDoctorRequest request) {
        return DoctorView.of(doctors.updateByAdmin(id, request.specialty(), request.appointmentDurationMinutes()));
    }
}
