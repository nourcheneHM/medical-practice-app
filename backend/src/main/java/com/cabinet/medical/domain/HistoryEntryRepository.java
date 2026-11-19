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

public interface HistoryEntryRepository extends JpaRepository<MedicalHistoryEntry, UUID> {
    List<MedicalHistoryEntry> findByPatientIdOrderByCategoryAscCreatedAtAsc(UUID patientId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from MedicalHistoryEntry e where e.id = :id")
    Optional<MedicalHistoryEntry> findByIdForUpdate(@Param("id") UUID id);
}
