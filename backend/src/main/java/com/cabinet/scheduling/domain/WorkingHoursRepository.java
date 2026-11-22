package com.cabinet.scheduling.domain;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface WorkingHoursRepository extends JpaRepository<WorkingHours, UUID> {

    List<WorkingHours> findByDoctorIdOrderByDayOfWeekAscStartTimeAsc(UUID doctorId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from WorkingHours w where w.doctorId = :doctorId")
    int deleteAllOfDoctor(@Param("doctorId") UUID doctorId);
}
