package com.ht.robotvacuum.service;

import com.ht.robotvacuum.dto.mqtt.MqttCommandDTO;
import com.ht.robotvacuum.dto.request.ReqRobotCommandDTO;
import com.ht.robotvacuum.dto.response.ResRobotCommandDTO;
import com.ht.robotvacuum.exception.ResourceInUseException;
import com.ht.robotvacuum.model.Task;
import com.ht.robotvacuum.model.enums.RobotCommandAction;
import com.ht.robotvacuum.model.enums.RobotMode;
import com.ht.robotvacuum.model.enums.TaskStatus;
import com.ht.robotvacuum.mqtt.MqttPublisher;
import com.ht.robotvacuum.repository.TaskRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class RobotCommandService {

    private static final Duration COMMAND_TTL = Duration.ofSeconds(15);

    private static final Duration MOVE_TTL = Duration.ofSeconds(5);

    private final AccessUtil access;
    private final RobotService robotService;
    private final TaskRepository taskRepository;
    private final MqttPublisher publisher;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    public ResRobotCommandDTO send(long robotId, ReqRobotCommandDTO input, Authentication authentication) {
        var actor = access.getActorFromToken(authentication);

        if (input.getAction() == RobotCommandAction.START) {
            return transactionTemplate.execute(status -> {
                var robot = robotService.getLockedById(robotId);
                access.ownsRobot(actor, robot);
                if (taskRepository.existsByRobotIdAndStatus(robotId, TaskStatus.RUNNING)) {
                    throw new ResourceInUseException("Robot already has a running task");
                }

                Task task = new Task();
                task.setType("on_demand");
                task.setRobot(robot);
                task.setStartedAt(clock.instant());
                task.setStatus(TaskStatus.RUNNING);

                return publish(robotId, input, taskRepository.save(task).getId());
            });
        }

        var robot = robotService.getById(robotId);
        access.ownsRobot(actor, robot);
        return publish(robotId, input, null);
    }

    private ResRobotCommandDTO publish(long robotId, ReqRobotCommandDTO input, Long taskId) {
        var mode = input.getMode();
        if (input.getAction() == RobotCommandAction.START && mode == null) {
            mode = RobotMode.MANUAL;
        }
        var issuedAt = clock.instant();
        var command = new MqttCommandDTO(
                UUID.randomUUID(),
                input.getAction(),
                mode,
                input.getDirection(),
                issuedAt,
                issuedAt.plus(input.getAction() == RobotCommandAction.MOVE ? MOVE_TTL : COMMAND_TTL),
                taskId);

        publisher.publishCommand(robotId, command);
        return new ResRobotCommandDTO(command.commandId(), robotId, command.action(), command.mode(),
                command.direction(), "PUBLISHED", command.issuedAt(), command.expiresAt());
    }
}
