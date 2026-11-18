package com.cabinet.patient.service;

import com.cabinet.common.exception.ApiException;
import com.cabinet.common.security.CurrentUser;
import com.cabinet.patient.domain.Patient;
import com.cabinet.patient.domain.PatientRepository;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A patient's own profile. Every patient feature (now: the profile; Phase 3: booking; later: documents, invoices)
 * goes through {@link #requireOwnPatient()}, which links lazily if needed and answers 409 PATIENT_PROFILE_PENDING
 * while an admin has not resolved the account.
 */
@Service
public class PatientSelfService {

    private final PatientRepository patients;
    private final PatientLinkingService linking;

    public PatientSelfService(PatientRepository patients, PatientLinkingService linking) {
        this.patients = patients;
        this.linking = linking;
    }

    /** The current patient's profile; tries automatic linking first for accounts verified before Phase 2. */
    public Patient requireOwnPatient() {
        UUID userId = CurrentUser.require().id();
        Optional<Patient> linked = patients.findByUserId(userId);
        if (linked.isPresent()) {
            return linked.get();
        }
        if (linking.attemptLink(userId) == PatientLinkingService.Outcome.LINKED) {
            return patients.findByUserId(userId).orElseThrow(PatientLinkingService::pendingError);
        }
        throw PatientLinkingService.pendingError();
    }

    /** Contact fields only: phone, address. Names, birth date and e-mail are managed by the practice. */
    @Transactional
    public Patient updateOwnContact(String phone, String addressLine, String city, String postalCode) {
        UUID patientId = requireOwnPatient().getId();
        Patient patient = patients.findByIdForUpdate(patientId).orElseThrow(() -> ApiException.notFound("Patient"));
        patient.setContact(phone, addressLine, city, postalCode);
        patient.touchedBy(CurrentUser.require().id());
        patients.flush();
        return patient;
    }

    /** True when the given profile belongs to the current patient (otherwise callers answer 404). */
    @Transactional(readOnly = true)
    public boolean isOwn(UUID patientId) {
        UUID userId = CurrentUser.require().id();
        return patients.findById(patientId).map(p -> userId.equals(p.getUserId())).orElse(false);
    }
}
