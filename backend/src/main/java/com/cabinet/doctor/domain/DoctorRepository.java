package com.cabinet.doctor.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DoctorRepository extends JpaRepository<Doctor, UUID> {

    /** Doctors that can currently practise: the account has the DOCTOR role and is enabled. */
    @Query("""
            select d from Doctor d join fetch d.user u
             where u.role = com.cabinet.common.security.Role.DOCTOR and u.enabled = true
             order by lower(u.lastName), lower(u.firstName), u.id
            """)
    List<Doctor> findActive();

    @Query("""
            select d from Doctor d join fetch d.user u
             where d.userId = :id and u.role = com.cabinet.common.security.Role.DOCTOR and u.enabled = true
            """)
    Optional<Doctor> findActiveById(@Param("id") UUID id);
}
