package com.cabinet.patient.domain;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PatientLinkRequestRepository extends JpaRepository<PatientLinkRequest, UUID> {

    Optional<PatientLinkRequest> findByUserIdAndResolvedAtIsNull(UUID userId);

    Page<PatientLinkRequest> findByResolvedAtIsNullOrderByCreatedAtAsc(Pageable pageable);
}
