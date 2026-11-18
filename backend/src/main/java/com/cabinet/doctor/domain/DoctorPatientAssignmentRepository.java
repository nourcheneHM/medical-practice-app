package com.cabinet.doctor.domain;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DoctorPatientAssignmentRepository extends JpaRepository<DoctorPatientAssignment, UUID> {

    boolean existsByDoctorIdAndPatientIdAndRevokedAtIsNull(UUID doctorId, UUID patientId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from DoctorPatientAssignment a where a.id = :id")
    Optional<DoctorPatientAssignment> findByIdForUpdate(@Param("id") UUID id);

    @Query("""
            select a from DoctorPatientAssignment a
             where (:doctorId is null or a.doctorId = :doctorId)
               and (:patientId is null or a.patientId = :patientId)
               and (:active is null or (:active = true and a.revokedAt is null) or (:active = false and a.revokedAt is not null))
            """)
    Page<DoctorPatientAssignment> search(@Param("doctorId") UUID doctorId, @Param("patientId") UUID patientId,
                                         @Param("active") Boolean active, Pageable pageable);
}
