package com.cabinet.patient.service;

import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import com.cabinet.common.security.CurrentUser;
import com.cabinet.common.validation.NameMatching;
import com.cabinet.consent.domain.ConsentType;
import com.cabinet.consent.service.ConsentService;
import com.cabinet.patient.domain.Patient;
import com.cabinet.patient.domain.PatientRepository;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Administrative patient profiles managed by secretaries (the controller restricts access). Profiles are never
 * deleted, only archived. Same normalised names + birth date as another profile is a possible duplicate (409),
 * unless the caller confirms a genuine homonym.
 */
@Service
public class PatientService {

    public static final int MAX_PAGE_SIZE = 100;

    private final PatientRepository patients;
    private final ConsentService consents;

    public PatientService(PatientRepository patients, ConsentService consents) {
        this.patients = patients;
        this.consents = consents;
    }

    /** All administrative fields of a profile (create / replace). */
    public record PatientData(String firstName, String lastName, LocalDate birthDate, String phone, String email,
                              String addressLine, String city, String postalCode) {
        @Override
        public String toString() {
            return "PatientData[...]";   // never log personal data
        }
    }

    @Transactional(readOnly = true)
    public Page<Patient> search(String query, Boolean active, int page, int size) {
        return patients.search(likePattern(query), active, PageRequest.of(page, Math.min(size, MAX_PAGE_SIZE),
                Sort.by(Sort.Order.asc("lastName"), Sort.Order.asc("firstName"), Sort.Order.asc("fileNumber"))));
    }

    @Transactional(readOnly = true)
    public Patient get(UUID id) {
        return patients.findById(id).orElseThrow(() -> ApiException.notFound("Patient"));
    }

    /** Creation by a secretary who attests that the patient's consent was obtained (recorded with their id). */
    @Transactional
    public Patient create(PatientData data, boolean confirmDuplicate) {
        UUID secretary = CurrentUser.require().id();
        requireNoDuplicate(data.firstName(), data.lastName(), data.birthDate(), null, confirmDuplicate);
        Patient patient = Patient.create(data.firstName(), data.lastName(), data.birthDate(), secretary);
        apply(patient, data);
        patient = patients.saveAndFlush(patient);
        consents.recordForPatient(patient.getId(), ConsentType.DATA_PROCESSING, secretary);
        return patient;
    }

    /** Full replacement of the administrative fields; the birth date can be corrected but never removed. */
    @Transactional
    public Patient update(UUID id, PatientData data, boolean confirmDuplicate) {
        Patient patient = patients.findByIdForUpdate(id).orElseThrow(() -> ApiException.notFound("Patient"));
        boolean identityChanged = !NameMatching.same(patient.getFirstName(), data.firstName())
                || !NameMatching.same(patient.getLastName(), data.lastName())
                || !patient.getBirthDate().equals(data.birthDate());
        if (identityChanged) {
            requireNoDuplicate(data.firstName(), data.lastName(), data.birthDate(), id, confirmDuplicate);
        }
        patient.setIdentity(data.firstName(), data.lastName(), data.birthDate());
        apply(patient, data);
        patient.touchedBy(CurrentUser.require().id());
        patients.flush();
        return patient;
    }

    @Transactional
    public Patient setActive(UUID id, boolean active) {
        Patient patient = patients.findByIdForUpdate(id).orElseThrow(() -> ApiException.notFound("Patient"));
        if (patient.isActive() != active) {
            patient.setActive(active);
            patient.touchedBy(CurrentUser.require().id());
            patients.flush();
        }
        return patient;
    }

    /** Profiles with the same normalised first name, last name and birth date (accents, case, spaces ignored). */
    @Transactional(readOnly = true)
    public List<Patient> findSameIdentity(String firstName, String lastName, LocalDate birthDate) {
        return patients.findByBirthDate(birthDate).stream()
                .filter(p -> NameMatching.same(p.getFirstName(), firstName)
                        && NameMatching.same(p.getLastName(), lastName))
                .toList();
    }

    @Transactional(readOnly = true)
    public void requireNoDuplicate(String firstName, String lastName, LocalDate birthDate, UUID exclude,
                                   boolean confirmed) {
        if (confirmed) {
            return;
        }
        List<String> duplicates = findSameIdentity(firstName, lastName, birthDate).stream()
                .filter(p -> !p.getId().equals(exclude))
                .map(Patient::getFileNumber)
                .toList();
        if (!duplicates.isEmpty()) {
            throw ApiException.conflict(ErrorCode.DUPLICATE_PATIENT,
                            "A patient with the same names and birth date already exists. "
                                    + "Resend with confirmDuplicate=true if this is a different person.")
                    .with("duplicateFileNumbers", duplicates);
        }
    }

    private static void apply(Patient patient, PatientData data) {
        patient.setEmail(data.email());
        patient.setContact(data.phone(), data.addressLine(), data.city(), data.postalCode());
    }

    static String likePattern(String query) {
        if (query == null || query.isBlank()) {
            return null;
        }
        String escaped = query.strip().toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + escaped + "%";
    }
}
