package com.cabinet.medical.domain;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ConsultationRevisionRepository extends JpaRepository<ConsultationRevision, UUID> {
    List<ConsultationRevision> findByConsultationIdOrderByRevisionAsc(UUID consultationId);

    @Query("select coalesce(max(r.revision), 0) from ConsultationRevision r where r.consultationId = :id")
    int lastRevision(@Param("id") UUID consultationId);
}
