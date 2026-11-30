package com.cabinet.patient.api;

import com.cabinet.common.validation.EmailMasking;
import com.cabinet.patient.domain.Patient;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * The four views of a patient profile (approved plan §5.2). Each is a separate type, so no field can leak to a role
 * that must not see it.
 */
public final class PatientViews {

    private PatientViews() {
    }

    /** Secretary: every administrative field. */
    @Schema(name = "PatientSecretaryView")
    public record SecretaryView(UUID id, String fileNumber, String firstName, String lastName, LocalDate birthDate,
                                String phone, String email, String addressLine, String city, String postalCode,
                                boolean active, boolean linked, Instant createdAt, Instant updatedAt) {
        public static SecretaryView of(Patient p) {
            return new SecretaryView(p.getId(), p.getFileNumber(), p.getFirstName(), p.getLastName(), p.getBirthDate(),
                    p.getPhone(), p.getEmail(), p.getAddressLine(), p.getCity(), p.getPostalCode(), p.isActive(),
                    p.isLinked(), p.getCreatedAt(), p.getUpdatedAt());
        }
    }

    /** The patient's own profile: administrative fields without internal metadata. */
    @Schema(name = "PatientOwnView")
    public record OwnView(UUID id, String fileNumber, String firstName, String lastName, LocalDate birthDate,
                          String phone, String email, String addressLine, String city, String postalCode,
                          boolean active) {
        public static OwnView of(Patient p) {
            return new OwnView(p.getId(), p.getFileNumber(), p.getFirstName(), p.getLastName(), p.getBirthDate(),
                    p.getPhone(), p.getEmail(), p.getAddressLine(), p.getCity(), p.getPostalCode(), p.isActive());
        }
    }

    /** Doctor: identity only (minimum necessary). */
    @Schema(name = "PatientDoctorView")
    public record DoctorView(UUID id, String fileNumber, String firstName, String lastName, LocalDate birthDate) {
        public static DoctorView of(Patient p) {
            return new DoctorView(p.getId(), p.getFileNumber(), p.getFirstName(), p.getLastName(), p.getBirthDate());
        }
    }

    /**
     * Admin, assignments only (OBS-19, approved C5): what is needed to pick and show a patient in a doctor assignment,
     * without any e-mail (not even masked) and without the account-link flag. Linking keeps {@link AdminView}.
     */
    @Schema(name = "AssignmentPatientView")
    public record AssignmentPatientView(UUID id, String fileNumber, String firstName, String lastName, LocalDate birthDate,
                                        boolean active) {
        public static AssignmentPatientView of(Patient p) {
            return new AssignmentPatientView(p.getId(), p.getFileNumber(), p.getFirstName(), p.getLastName(),
                    p.getBirthDate(), p.isActive());
        }
    }

    /** Admin: minimal fields for account linking (and the general admin search), e-mail masked. */
    @Schema(name = "PatientAdminView")
    public record AdminView(UUID id, String fileNumber, String firstName, String lastName, LocalDate birthDate,
                            String maskedEmail, boolean active, boolean linked) {
        public static AdminView of(Patient p) {
            return new AdminView(p.getId(), p.getFileNumber(), p.getFirstName(), p.getLastName(), p.getBirthDate(),
                    EmailMasking.mask(p.getEmail()), p.isActive(), p.isLinked());
        }
    }
}
