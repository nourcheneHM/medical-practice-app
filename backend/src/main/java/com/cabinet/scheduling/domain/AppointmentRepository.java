package com.cabinet.scheduling.domain;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AppointmentRepository extends JpaRepository<Appointment, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Appointment a where a.id = :id")
    Optional<Appointment> findByIdForUpdate(@Param("id") UUID id);

    boolean existsByDoctorIdAndPatientIdAndStatusIn(UUID doctorId, UUID patientId,
                                                    Collection<AppointmentStatus> statuses);

    /** Appointments of a doctor in the given statuses overlapping [start, end). */
    @Query("""
            select a from Appointment a
             where a.doctorId = :doctorId and a.status in :statuses
               and a.startAt < :end and a.endAt > :start
             order by a.startAt, a.id
            """)
    List<Appointment> findOverlapping(@Param("doctorId") UUID doctorId, @Param("start") Instant start,
                                      @Param("end") Instant end,
                                      @Param("statuses") Collection<AppointmentStatus> statuses);

    /**
     * Calendar search. {@code forcedDoctorId}/{@code forcedPatientId} restrict to the caller's scope (null for
     * secretaries); the other ids are optional filters.
     */
    @Query("""
            select a from Appointment a
             where a.startAt < :to and a.endAt > :from
               and (:forcedDoctorId is null or a.doctorId = :forcedDoctorId)
               and (:forcedPatientId is null or a.patientId = :forcedPatientId)
               and (:doctorId is null or a.doctorId = :doctorId)
               and (:patientId is null or a.patientId = :patientId)
               and (:status is null or a.status = :status)
             order by a.startAt, a.id
            """)
    List<Appointment> search(@Param("from") Instant from, @Param("to") Instant to,
                             @Param("forcedDoctorId") UUID forcedDoctorId,
                             @Param("forcedPatientId") UUID forcedPatientId,
                             @Param("doctorId") UUID doctorId, @Param("patientId") UUID patientId,
                             @Param("status") AppointmentStatus status);
}
