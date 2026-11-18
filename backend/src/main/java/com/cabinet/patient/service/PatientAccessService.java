package com.cabinet.patient.service;

import com.cabinet.common.exception.ApiException;
import com.cabinet.doctor.domain.DoctorPatientAssignmentRepository;
import com.cabinet.patient.domain.Patient;
import com.cabinet.patient.domain.PatientRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The single answer to "may this doctor see this patient?", used by every doctor-facing patient endpoint now and by
 * the medical endpoints in Phase 4. Phase 2: an active assignment on an active profile. Phase 3 adds: or an
 * appointment in status PLANIFIE, CONFIRME or TERMINE (ANNULE and ABSENT never grant access).
 */
@Service
public class PatientAccessService {

    private final PatientRepository patients;
    private final DoctorPatientAssignmentRepository assignments;

    public PatientAccessService(PatientRepository patients, DoctorPatientAssignmentRepository assignments) {
        this.patients = patients;
        this.assignments = assignments;
    }

    @Transactional(readOnly = true)
    public boolean canDoctorAccess(UUID doctorId, UUID patientId) {
        return patients.findById(patientId)
                .filter(Patient::isActive)
                .filter(p -> assignments.existsByDoctorIdAndPatientIdAndRevokedAtIsNull(doctorId, patientId))
                .isPresent();
    }

    /** The patient if the doctor may access it; otherwise 404, so the patient's existence is not revealed. */
    @Transactional(readOnly = true)
    public Patient requireDoctorAccess(UUID doctorId, UUID patientId) {
        if (!canDoctorAccess(doctorId, patientId)) {
            throw ApiException.notFound("Patient");
        }
        return patients.findById(patientId).orElseThrow(() -> ApiException.notFound("Patient"));
    }
}
