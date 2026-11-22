package com.cabinet.doctor.service;

import com.cabinet.audit.AuditAction;
import com.cabinet.audit.AuditService;
import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import com.cabinet.common.security.CurrentUser;
import com.cabinet.doctor.domain.DoctorPatientAssignment;
import com.cabinet.doctor.domain.DoctorPatientAssignmentRepository;
import com.cabinet.patient.domain.Patient;
import com.cabinet.patient.domain.PatientRepository;
import com.cabinet.user.domain.UserAccount;
import java.time.Clock;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admin-managed doctor-patient assignments. Each creation and revocation is written to the audit log, because it
 * grants or removes a doctor's access to a patient's file. Rows are never deleted.
 */
@Service
public class AssignmentService {

    static final String AUDIT_TARGET = "DOCTOR_PATIENT_ASSIGNMENT";

    @Autowired
    private DoctorPatientAssignmentRepository assignments;
    @Autowired
    private PatientRepository patients;
    @Autowired
    private DoctorService doctors;
    @Autowired
    private AuditService audit;
    @Autowired
    private Clock clock;

    @Transactional
    public DoctorPatientAssignment assign(UUID doctorId, UUID patientId) {
        UserAccount doctor = doctors.requireDoctorAccount(doctorId);
        if (!doctor.isEnabled()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.NOT_A_DOCTOR, "This doctor account is disabled.");
        }
        UUID admin = CurrentUser.require().id();
        doctors.ensureProfile(doctorId, admin);
        Patient patient = patients.findById(patientId).orElseThrow(() -> ApiException.notFound("Patient"));
        if (!patient.isActive()) {
            throw ApiException.conflict(ErrorCode.CONFLICT, "This patient profile is archived.");
        }
        if (assignments.existsByDoctorIdAndPatientIdAndRevokedAtIsNull(doctorId, patientId)) {
            throw ApiException.conflict(ErrorCode.ASSIGNMENT_EXISTS, "This doctor is already assigned to this patient.");
        }
        DoctorPatientAssignment assignment = assignments.saveAndFlush(
                new DoctorPatientAssignment(doctorId, patientId, admin, clock.instant()));   // index decides races
        audit.record(AuditAction.ASSIGN, AUDIT_TARGET, assignment.getId());
        return assignment;
    }

    /** Idempotent: revoking an already revoked assignment changes nothing. */
    @Transactional
    public DoctorPatientAssignment revoke(UUID id) {
        DoctorPatientAssignment assignment = assignments.findByIdForUpdate(id)
                .orElseThrow(() -> ApiException.notFound("Assignment"));
        if (assignment.isActive()) {
            assignment.revoke(CurrentUser.require().id(), clock.instant());
            assignments.flush();
            audit.record(AuditAction.REVOKE, AUDIT_TARGET, assignment.getId());
        }
        return assignment;
    }

    @Transactional(readOnly = true)
    public Page<DoctorPatientAssignment> search(UUID doctorId, UUID patientId, Boolean active, int page, int size) {
        return assignments.search(doctorId, patientId, active,
                PageRequest.of(page, size, Sort.by(Sort.Order.desc("assignedAt"), Sort.Order.asc("id"))));
    }
}
