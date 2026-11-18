package com.cabinet.scheduling.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UnavailabilityRepository extends JpaRepository<Unavailability, UUID> {

    /** Unavailability periods of a doctor overlapping [start, end). */
    @Query("""
            select u from Unavailability u
             where u.doctorId = :doctorId and u.startAt < :end and u.endAt > :start
             order by u.startAt, u.id
            """)
    List<Unavailability> findOverlapping(@Param("doctorId") UUID doctorId, @Param("start") Instant start,
                                         @Param("end") Instant end);
}
