package com.cabinet.scheduling.api;

import com.cabinet.common.security.Role;
import com.cabinet.doctor.domain.Doctor;
import com.cabinet.doctor.domain.DoctorRepository;
import com.cabinet.patient.api.PatientViews;
import com.cabinet.patient.domain.Patient;
import com.cabinet.patient.domain.PatientRepository;
import com.cabinet.scheduling.domain.Appointment;
import com.cabinet.scheduling.domain.AppointmentStatus;
import com.cabinet.user.domain.UserAccount;
import com.cabinet.user.domain.UserAccountRepository;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Appointment views per role (approved plan §9). FullCalendar-ready: {@code id, start, end, status} plus the doctor
 * and, for staff, the patient. Patients never see other patients; doctors see the Phase 2 identity view.
 */
@Component
public class AppointmentViews {

    private final UserAccountRepository users;
    private final DoctorRepository doctors;
    private final PatientRepository patients;

    public AppointmentViews(UserAccountRepository users, DoctorRepository doctors, PatientRepository patients) {
        this.users = users;
        this.doctors = doctors;
        this.patients = patients;
    }

    public record DoctorRef(UUID id, String firstName, String lastName, String specialty) {
    }

    /** Secretary: identification of the patient (full profile through the Phase 2 endpoint). */
    @Schema(name = "AppointmentPatientRef")
    public record PatientRef(UUID id, String fileNumber, String firstName, String lastName) {
    }

    @Schema(name = "AppointmentPatientView")
    public record PatientView(UUID id, Instant start, Instant end, AppointmentStatus status, DoctorRef doctor) {
    }

    @Schema(name = "AppointmentDoctorView")
    public record DoctorView(UUID id, Instant start, Instant end, AppointmentStatus status, DoctorRef doctor,
                             PatientViews.DoctorView patient) {
    }

    @Schema(name = "AppointmentSecretaryView")
    public record SecretaryView(UUID id, Instant start, Instant end, AppointmentStatus status, DoctorRef doctor,
                                PatientRef patient) {
    }

    @Transactional(readOnly = true)
    public Object forRole(Role role, Appointment appointment) {
        return forRole(role, List.of(appointment)).getFirst();
    }

    @Transactional(readOnly = true)
    public List<Object> forRole(Role role, List<Appointment> appointments) {
        Map<UUID, DoctorRef> doctorRefs = doctorRefs(appointments.stream().map(Appointment::getDoctorId)
                .collect(Collectors.toSet()));
        Map<UUID, Patient> patientMap = role == Role.PATIENT ? Map.of()
                : patients.findAllById(appointments.stream().map(Appointment::getPatientId).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(Patient::getId, Function.identity()));
        return appointments.stream().<Object>map(a -> {
            DoctorRef doctor = doctorRefs.get(a.getDoctorId());
            return switch (role) {
                case PATIENT -> new PatientView(a.getId(), a.getStartAt(), a.getEndAt(), a.getStatus(), doctor);
                case DOCTOR -> new DoctorView(a.getId(), a.getStartAt(), a.getEndAt(), a.getStatus(), doctor,
                        PatientViews.DoctorView.of(patientMap.get(a.getPatientId())));
                default -> {
                    Patient p = patientMap.get(a.getPatientId());
                    yield new SecretaryView(a.getId(), a.getStartAt(), a.getEndAt(), a.getStatus(), doctor,
                            new PatientRef(p.getId(), p.getFileNumber(), p.getFirstName(), p.getLastName()));
                }
            };
        }).toList();
    }

    private Map<UUID, DoctorRef> doctorRefs(Set<UUID> ids) {
        Map<UUID, String> specialties = doctors.findAllById(ids).stream()
                .collect(Collectors.toMap(Doctor::getUserId, d -> d.getSpecialty() == null ? "" : d.getSpecialty()));
        return users.findAllById(ids).stream().collect(Collectors.toMap(UserAccount::getId, u -> new DoctorRef(
                u.getId(), u.getFirstName(), u.getLastName(), blankToNull(specialties.get(u.getId())))));
    }

    private static String blankToNull(String s) {
        return s == null || s.isEmpty() ? null : s;
    }

    /** Doctor names for e-mails and history (not role-dependent). */
    @Transactional(readOnly = true)
    public Map<UUID, DoctorRef> doctors(Collection<UUID> ids) {
        return doctorRefs(Set.copyOf(ids));
    }
}
