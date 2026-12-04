package com.ht.robotvacuum.repository;

import com.ht.robotvacuum.model.Task;
import com.ht.robotvacuum.model.enums.TaskStatus;
import java.time.Instant;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TaskRepository extends JpaRepository<Task, Long> {

    @Query(value = """
    SELECT
        COUNT(*) AS completedTasks,
        COALESCE(
            SUM(TIMESTAMPDIFF(SECOND, t.started_at, t.finished_at)),
            0
        ) AS totalDurationSeconds
    FROM tasks t
    WHERE t.robot_id = :robotId
      AND t.status = 'COMPLETED'
      AND t.started_at IS NOT NULL
      AND t.finished_at IS NOT NULL
      AND t.finished_at >= t.started_at
    """, nativeQuery = true)
    Summary summarizeRobotTasksByRobotId(@Param("robotId") Long robotId);

    boolean existsByRobotIdAndStatus(long robotId, TaskStatus status);

    boolean existsByRobotIdAndStartedAtGreaterThanEqualAndStartedAtLessThan(
            long robotId, Instant from, Instant to);

    Page<Task> findByRobotUserId(long userId, Pageable pageable);

    Page<Task> findByRobotId(long robotId, Pageable pageable);

    boolean existsByRobotId(long robotId);

    interface Summary {
        long getCompletedTasks();

        long getTotalDurationSeconds();
    }
}
