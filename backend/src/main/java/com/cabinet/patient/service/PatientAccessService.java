package com.cabinet.patient.service;

import com.cabinet.common.exception.ApiException;
import com.cabinet.doctor.domain.DoctorPatientAssignmentRepository;
import com.cabinet.patient.domain.Patient;
import com.cabinet.patient.domain.PatientRepository;
import com.cabinet.scheduling.domain.AppointmentRepository;
import com.cabinet.scheduling.domain.AppointmentStatus;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The single answer to "may this doctor see this patient?", used by every doctor-facing patient endpoint, by doctor
 * booking (Phase 3) and by the medical endpoints in Phase 4. The profile must be active, and either an active
 * assignment exists (Phase 2) or an appointment of that doctor with that patient is PLANIFIE, CONFIRME or TERMINE
 * (Phase 3; ANNULE and ABSENT never grant access).
 */
@Service
public class PatientAccessService {

    private final PatientRepository patients;
    private final DoctorPatientAssignmentRepository assignments;
    private final AppointmentRepository appointments;

    public PatientAccessService(PatientRepository patients, DoctorPatientAssignmentRepository assignments,
                                AppointmentRepository appointments) {
        this.patients = patients;
        this.assignments = assignments;
        this.appointments = appointments;
    }

    @Transactional(readOnly = true)
    public boolean canDoctorAccess(UUID doctorId, UUID patientId) {
        return patients.findById(patientId)
                .filter(Patient::isActive)
                .filter(p -> assignments.existsByDoctorIdAndPatientIdAndRevokedAtIsNull(doctorId, patientId)
                        || appointments.existsByDoctorIdAndPatientIdAndStatusIn(doctorId, patientId,
                        AppointmentStatus.GRANTING_ACCESS))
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
