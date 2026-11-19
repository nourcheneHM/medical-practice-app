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

public interface HistoryRevisionRepository extends JpaRepository<MedicalHistoryRevision, UUID> {
    List<MedicalHistoryRevision> findByEntryIdOrderByRevisionAsc(UUID entryId);

    @Query("select coalesce(max(r.revision), 0) from MedicalHistoryRevision r where r.entryId = :entryId")
    int lastRevision(@Param("entryId") UUID entryId);
}
