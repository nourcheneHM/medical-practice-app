package com.cabinet.medical.domain;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AddendumRepository extends JpaRepository<ConsultationAddendum, UUID> {
    List<ConsultationAddendum> findByConsultationIdOrderByCreatedAtAscIdAsc(UUID consultationId);
}
