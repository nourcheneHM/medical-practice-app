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

public interface DocumentRepository extends JpaRepository<MedicalDocument, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from MedicalDocument d where d.id = :id")
    Optional<MedicalDocument> findByIdForUpdate(@Param("id") UUID id);

    Page<MedicalDocument> findByPatientIdOrderByUploadedAtDescIdAsc(UUID patientId, Pageable pageable);

    Page<MedicalDocument> findByPatientIdAndStatusOrderByUploadedAtDescIdAsc(
            UUID patientId, MedicalEnums.DocumentStatus status, Pageable pageable);
}
