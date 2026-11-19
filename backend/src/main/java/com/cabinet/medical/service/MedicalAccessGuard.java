package com.cabinet.medical.service;

import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import com.cabinet.common.security.AuthenticatedUser;
import com.cabinet.common.security.CurrentUser;
import com.cabinet.common.security.Role;
import com.cabinet.patient.domain.Patient;
import com.cabinet.patient.service.PatientAccessService;
import com.cabinet.patient.service.PatientSelfService;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * The access rules of medical data (approved plan §2), in one place. Doctors: {@link PatientAccessService} (404 when
 * not authorized); patients: their own linked profile only. Refusals are logged at WARN level (ids only).
 * Secretaries and admins never reach the medical services (controllers allow DOCTOR / PATIENT only).
 */
@Component
public class MedicalAccessGuard {

    private static final Logger log = LoggerFactory.getLogger(MedicalAccessGuard.class);

    private final PatientAccessService access;
    private final PatientSelfService self;

    public MedicalAccessGuard(PatientAccessService access, PatientSelfService self) {
        this.access = access;
        this.self = self;
    }

    /** The patient, if the current DOCTOR may access them; otherwise 404 (existence not revealed). */
    public Patient doctorPatient(UUID patientId) {
        AuthenticatedUser caller = CurrentUser.require();
        if (caller.role() != Role.DOCTOR) {
            log.warn("Medical access refused: role {} actor {}", caller.role(), caller.id());
            throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.ACCESS_DENIED,
                    "You are not allowed to perform this action.");
        }
        if (!access.canDoctorAccess(caller.id(), patientId)) {
            log.warn("Medical access refused: doctor {} is not authorized for patient {}", caller.id(), patientId);
            throw ApiException.notFound("Patient");
        }
        return access.requireDoctorAccess(caller.id(), patientId);
    }

    /** The current PATIENT's own profile (409 PATIENT_PROFILE_PENDING while pending). */
    public Patient ownPatient() {
        return self.requireOwnPatient();
    }

    /** New medical data cannot be added to an archived profile. */
    public static void requireWritable(Patient patient) {
        if (!patient.isActive()) {
            throw ApiException.conflict(ErrorCode.MEDICAL_RECORD_READ_ONLY, "This patient file is archived.");
        }
    }

    /** Only the author may change a consultation, its prescriptions, or withdraw an uploaded document. */
    public static void requireAuthor(UUID authorId, String what) {
        UUID caller = CurrentUser.require().id();
        if (!caller.equals(authorId)) {
            log.warn("Medical change refused: {} is not the author of this {}", caller, what);
            throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.NOT_AUTHOR,
                    "Only the author can change this " + what + ".");
        }
    }

    /** Hidden from the caller (not the patient's, or a colleague's draft): 404 without revealing existence. */
    public static ApiException notFound(String what) {
        return ApiException.notFound(what);
    }
}
