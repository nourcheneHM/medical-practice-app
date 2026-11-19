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

public interface PrescriptionRepository extends JpaRepository<Prescription, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Prescription p where p.id = :id")
    Optional<Prescription> findByIdForUpdate(@Param("id") UUID id);

    List<Prescription> findByConsultationIdOrderByIssuedAtAscIdAsc(UUID consultationId);

    /** Doctors: all prescriptions of the patient that belong to consultations visible to them. */
    @Query("""
            select p from Prescription p, Consultation c
             where c.id = p.consultationId and p.patientId = :patientId
               and (c.status = com.cabinet.medical.domain.MedicalEnums.ConsultationStatus.FINALIZED
                    or c.doctorId = :doctorId)
             order by p.issuedAt desc, p.id
            """)
    Page<Prescription> visibleToDoctor(@Param("patientId") UUID patientId, @Param("doctorId") UUID doctorId,
                                       Pageable pageable);

    /** Patients: prescriptions of finalized consultations only. */
    @Query("""
            select p from Prescription p, Consultation c
             where c.id = p.consultationId and p.patientId = :patientId
               and c.status = com.cabinet.medical.domain.MedicalEnums.ConsultationStatus.FINALIZED
             order by p.issuedAt desc, p.id
            """)
    Page<Prescription> visibleToPatient(@Param("patientId") UUID patientId, Pageable pageable);
}
