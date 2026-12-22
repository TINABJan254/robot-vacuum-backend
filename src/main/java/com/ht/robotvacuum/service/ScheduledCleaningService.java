package com.ht.robotvacuum.service;

import com.ht.robotvacuum.dto.mqtt.MqttCommandDTO;
import com.ht.robotvacuum.model.Schedule;
import com.ht.robotvacuum.model.Task;
import com.ht.robotvacuum.model.enums.RobotCommandAction;
import com.ht.robotvacuum.model.enums.RobotMode;
import com.ht.robotvacuum.model.enums.RobotStatus;
import com.ht.robotvacuum.model.enums.TaskStatus;
import com.ht.robotvacuum.mqtt.MqttPublisher;
import com.ht.robotvacuum.repository.RobotRepository;
import com.ht.robotvacuum.repository.TaskRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class ScheduledCleaningService {

    private final RobotRepository robotRepository;
    private final TaskRepository taskRepository;
    private final RobotStateService stateService;
    private final MqttPublisher publisher;
    private final Clock clock;

    @Transactional
    public boolean execute(Schedule schedule) {
        long scheduleId = schedule.getId();
        var robot = robotRepository.findLockedById(schedule.getRobot().getId()).orElse(null);
        var now = clock.instant();
        if (robot == null || robot.getUser() == null) {
            return false;
        }

        var state = stateService.getLatest(robot.getId());
        if (state.isEmpty()) {
            log.info("Skipped scheduled cleaning: no telemetry (scheduleId={}, robotId={})",
                    scheduleId, robot.getId());
            return false;
        }
        if (state.get().isStale()) {
            log.info("Skipped scheduled cleaning: stale telemetry (scheduleId={}, robotId={}, sentAt={}, receivedAt={}, now={})",
                    scheduleId, robot.getId(), state.get().getSentAt(), state.get().getReceivedAt(), now);
            return false;
        }
        if (state.get().getStatus() != RobotStatus.IDLE) {
            log.info("Skipped scheduled cleaning: robot is not IDLE (scheduleId={}, robotId={}, status={})",
                    scheduleId, robot.getId(), state.get().getStatus());
            return false;
        }
        if (taskRepository.existsByRobotIdAndStatus(robot.getId(), TaskStatus.RUNNING)) {
            log.info("Skipped scheduled cleaning: RUNNING task exists (scheduleId={}, robotId={})",
                    scheduleId, robot.getId());
            return false;
        }

        Task task = new Task();
        task.setType("scheduled");
        task.setRobot(robot);
        task.setStartedAt(now);
        task.setStatus(TaskStatus.RUNNING);

        task = taskRepository.save(task);
        var issuedAt = clock.instant();
        var command = new MqttCommandDTO(
                UUID.randomUUID(),
                RobotCommandAction.START,
                RobotMode.AUTO,
                null,
                issuedAt,
                issuedAt.plusSeconds(15), //expire
                task.getId());

        publisher.publishCommand(robot.getId(), command);
        log.info("Published scheduled cleaning (scheduleId={}, robotId={}, taskId={})",
                scheduleId, robot.getId(), task.getId());
        return true;
    }
}
