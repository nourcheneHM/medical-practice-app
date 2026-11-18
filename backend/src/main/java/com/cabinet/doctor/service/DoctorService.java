package com.cabinet.doctor.service;

import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import com.cabinet.common.security.CurrentUser;
import com.cabinet.common.security.Role;
import com.cabinet.doctor.domain.Doctor;
import com.cabinet.doctor.domain.DoctorRepository;
import com.cabinet.user.domain.UserAccount;
import com.cabinet.user.domain.UserAccountRepository;
import com.cabinet.user.service.UserRoleAssignedEvent;
import java.util.List;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Doctor profiles. A profile is created automatically when an account becomes DOCTOR (same transaction as the
 * account change). Doctors edit their own specialty; only admins set the appointment duration.
 */
@Service
public class DoctorService {

    private final DoctorRepository doctors;
    private final UserAccountRepository users;

    public DoctorService(DoctorRepository doctors, UserAccountRepository users) {
        this.doctors = doctors;
        this.users = users;
    }

    public record DoctorProfile(Doctor doctor, UserAccount user) {
    }

    @EventListener
    public void onRoleAssigned(UserRoleAssignedEvent event) {
        if (event.role() == Role.DOCTOR) {
            ensureProfile(event.userId(), CurrentUser.idOrNull());
        }
    }

    /** Idempotent: returns the existing profile or creates one with the default duration. */
    @Transactional
    public Doctor ensureProfile(UUID userId, UUID by) {
        return doctors.findById(userId).orElseGet(() -> doctors.saveAndFlush(new Doctor(userId, by)));
    }

    @Transactional(readOnly = true)
    public List<DoctorProfile> listActive() {
        return doctors.findActive().stream().map(d -> new DoctorProfile(d, d.getUser())).toList();
    }

    @Transactional(readOnly = true)
    public DoctorProfile getActive(UUID id) {
        Doctor doctor = doctors.findActiveById(id).orElseThrow(() -> ApiException.notFound("Doctor"));
        return new DoctorProfile(doctor, doctor.getUser());
    }

    /** Admin: specialty and appointment duration of any account that currently has the DOCTOR role. */
    @Transactional
    public DoctorProfile updateByAdmin(UUID id, String specialty, int durationMinutes) {
        UserAccount user = requireDoctorAccount(id);
        UUID admin = CurrentUser.require().id();
        Doctor doctor = ensureProfile(id, admin);
        doctor.setSpecialty(specialty, admin);
        doctor.setAppointmentDuration(durationMinutes, admin);
        doctors.flush();
        return new DoctorProfile(doctor, user);
    }

    @Transactional
    public DoctorProfile me() {
        UUID id = CurrentUser.require().id();
        UserAccount user = requireDoctorAccount(id);
        return new DoctorProfile(ensureProfile(id, id), user);
    }

    /** Doctor: own specialty only (the duration is not part of the request). */
    @Transactional
    public DoctorProfile updateOwnSpecialty(String specialty) {
        UUID id = CurrentUser.require().id();
        UserAccount user = requireDoctorAccount(id);
        Doctor doctor = ensureProfile(id, id);
        doctor.setSpecialty(specialty, id);
        doctors.flush();
        return new DoctorProfile(doctor, user);
    }

    /** An account that currently has the DOCTOR role (enabled or not), else 404 / 400 NOT_A_DOCTOR. */
    @Transactional(readOnly = true)
    public UserAccount requireDoctorAccount(UUID id) {
        UserAccount user = users.findById(id).orElseThrow(() -> ApiException.notFound("Doctor"));
        if (user.getRole() != Role.DOCTOR) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.NOT_A_DOCTOR, "This account is not a doctor.");
        }
        return user;
    }
}
