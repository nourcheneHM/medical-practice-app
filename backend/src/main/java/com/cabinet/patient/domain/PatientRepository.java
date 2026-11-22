package com.cabinet.patient.domain;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PatientRepository extends JpaRepository<Patient, UUID> {

    Optional<Patient> findByUserId(UUID userId);

    List<Patient> findByBirthDate(LocalDate birthDate);

    /** E-mails are stored normalised (trimmed, lowercased); callers pass a normalised value. */
    List<Patient> findByEmail(String email);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Patient p where p.id = :id")
    Optional<Patient> findByIdForUpdate(@Param("id") UUID id);

    /** Secretary search over names, file number, phone and e-mail. */
    @Query("""
            select p from Patient p
             where (:active is null or p.active = :active)
               and (:pattern is null
                    or lower(p.lastName) like :pattern escape '\\'
                    or lower(p.firstName) like :pattern escape '\\'
                    or lower(p.fileNumber) like :pattern escape '\\'
                    or p.phone like :pattern escape '\\'
                    or p.email like :pattern escape '\\')
            """)
    Page<Patient> search(@Param("pattern") String pattern, @Param("active") Boolean active, Pageable pageable);

    /**
     * Active patients the doctor may access: an active assignment, or an appointment with that doctor in PLANIFIE,
     * CONFIRME or TERMINE (same rule as PatientAccessService).
     */
    @Query("""
            select p from Patient p
             where p.active = true
               and (exists (select 1 from DoctorPatientAssignment a
                             where a.patientId = p.id and a.doctorId = :doctorId and a.revokedAt is null)
                    or exists (select 1 from Appointment ap
                                where ap.patientId = p.id and ap.doctorId = :doctorId
                                  and ap.status in (com.cabinet.scheduling.domain.AppointmentStatus.PLANIFIE,
                                                    com.cabinet.scheduling.domain.AppointmentStatus.CONFIRME,
                                                    com.cabinet.scheduling.domain.AppointmentStatus.TERMINE)))
               and (:pattern is null
                    or lower(p.lastName) like :pattern escape '\\'
                    or lower(p.firstName) like :pattern escape '\\'
                    or lower(p.fileNumber) like :pattern escape '\\')
            """)
    Page<Patient> findAccessibleByDoctor(@Param("doctorId") UUID doctorId, @Param("pattern") String pattern,
                                         Pageable pageable);

    /** Candidates for the admin link queue when no birth date is known: same names, any birth date. */
    @Query("""
            select p from Patient p
             where lower(p.lastName) = lower(:lastName) and lower(p.firstName) = lower(:firstName)
            """)
    List<Patient> findByNamesIgnoreCase(@Param("firstName") String firstName, @Param("lastName") String lastName);
}
