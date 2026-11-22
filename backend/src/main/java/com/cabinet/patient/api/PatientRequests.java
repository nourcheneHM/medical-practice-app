package com.cabinet.patient.api;

import com.cabinet.common.validation.E164Phone;
import com.cabinet.common.validation.PersonName;
import com.cabinet.patient.service.PatientService.PatientData;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.UUID;

/** Request bodies of the patient endpoints. */
public final class PatientRequests {

    private PatientRequests() {
    }

    static final LocalDate EARLIEST_BIRTH_DATE = LocalDate.of(1900, 1, 1);
    static final String POSTAL_CODE = "[A-Za-z0-9 -]*";

    /** POST /patients (secretary). */
    public record CreatePatientRequest(
            @NotNull @PersonName String firstName,
            @NotNull @PersonName String lastName,
            @NotNull @Past LocalDate birthDate,
            @E164Phone String phone,
            @Email @Size(max = 254) String email,
            @Size(max = 200) String addressLine,
            @Size(max = 100) String city,
            @Size(max = 20) @Pattern(regexp = POSTAL_CODE) String postalCode,
            @Schema(description = "Must be true: the secretary confirms the patient's consent was obtained")
            @NotNull @AssertTrue(message = "must be confirmed") Boolean consentRecorded,
            @Schema(description = "true to create a genuine homonym after a 409 DUPLICATE_PATIENT")
            Boolean confirmDuplicate) {

        @Schema(hidden = true)
        @AssertTrue(message = "birthDate must be on or after 1900-01-01")
        public boolean isBirthDatePlausible() {
            return birthDate == null || !birthDate.isBefore(EARLIEST_BIRTH_DATE);
        }

        PatientData data() {
            return new PatientData(firstName, lastName, birthDate, phone, email, addressLine, city, postalCode);
        }
    }

    /** PUT /patients/{id} (secretary): full replacement; the birth date stays required. */
    public record UpdatePatientRequest(
            @NotNull @PersonName String firstName,
            @NotNull @PersonName String lastName,
            @NotNull @Past LocalDate birthDate,
            @E164Phone String phone,
            @Email @Size(max = 254) String email,
            @Size(max = 200) String addressLine,
            @Size(max = 100) String city,
            @Size(max = 20) @Pattern(regexp = POSTAL_CODE) String postalCode,
            Boolean confirmDuplicate) {

        @Schema(hidden = true)
        @AssertTrue(message = "birthDate must be on or after 1900-01-01")
        public boolean isBirthDatePlausible() {
            return birthDate == null || !birthDate.isBefore(EARLIEST_BIRTH_DATE);
        }

        PatientData data() {
            return new PatientData(firstName, lastName, birthDate, phone, email, addressLine, city, postalCode);
        }
    }

    /** PUT /patients/me: the contact fields a patient may change. */
    public record OwnContactRequest(
            @E164Phone String phone,
            @Size(max = 200) String addressLine,
            @Size(max = 100) String city,
            @Size(max = 20) @Pattern(regexp = POSTAL_CODE) String postalCode) {
    }

    public record ActiveRequest(@NotNull Boolean active) {
    }

    public record LinkRequest(@NotNull UUID patientId) {
    }

    public record CreateProfileRequest(Boolean confirmDuplicate) {
    }
}
