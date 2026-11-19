package com.cabinet.medical.domain;

import com.cabinet.medical.domain.MedicalEnums.ConsultationStatus;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ConsultationRepository extends JpaRepository<Consultation, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Consultation c where c.id = :id")
    Optional<Consultation> findByIdForUpdate(@Param("id") UUID id);

    /** For a doctor: every finalized consultation of the patient, plus the doctor's own drafts. */
    @Query("""
            select c from Consultation c
             where c.patientId = :patientId
               and (c.status = com.cabinet.medical.domain.MedicalEnums.ConsultationStatus.FINALIZED
                    or c.doctorId = :doctorId)
             order by c.consultedAt desc, c.id
            """)
    Page<Consultation> visibleToDoctor(@Param("patientId") UUID patientId, @Param("doctorId") UUID doctorId,
                                       Pageable pageable);

    Page<Consultation> findByPatientIdAndStatusOrderByConsultedAtDescIdAsc(UUID patientId,
                                                                           ConsultationStatus status,
                                                                           Pageable pageable);
}
