package com.ht.robotvacuum.repository;

import com.ht.robotvacuum.model.Schedule;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.List;
import java.time.LocalTime;

public interface ScheduleRepository extends JpaRepository<Schedule, Long> {

    @Query("""
            select s from Schedule s
            join fetch s.robot
            where s.enabled = true and s.time = :time
              and exists (select r.id from RepeatSchedule r
                          where r.schedule = s and r.dayOfWeek = :dayOfWeek)
            order by s.id
            """)
    List<Schedule> findDueSchedules(@Param("time") LocalTime time, @Param("dayOfWeek") int dayOfWeek);

    Page<Schedule> findByRobotId(long robotId, Pageable pageable);

    Page<Schedule> findByRobotUserId(long userId, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Schedule s where s.id = :id")
    Optional<Schedule> findLockedById(@Param("id") long id);

    boolean existsByRobotId(long robotId);
}
