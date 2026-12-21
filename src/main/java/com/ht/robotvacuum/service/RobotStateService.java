package com.ht.robotvacuum.service;

import com.ht.robotvacuum.dto.mqtt.MqttTelemetryDTO;
import com.ht.robotvacuum.dto.response.RobotTelemetrySnapshot;
import com.ht.robotvacuum.event.TelemetryUpdatedEvent;
import com.ht.robotvacuum.exception.ResourceNotFoundException;
import com.ht.robotvacuum.repository.RobotRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.Assert;
import org.springframework.validation.annotation.Validated;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Service
@Validated
@RequiredArgsConstructor
public class RobotStateService {

    private static final Duration TELEMETRY_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration FUTURE_TOLERANCE = Duration.ofSeconds(5);

    private final RobotRepository robotRepository;
    private final RobotService robotService;
    private final ServiceValidation validation;
    private final Clock clock;
    private final AccessUtil access;
    private final ApplicationEventPublisher events;
    private final ConcurrentHashMap<Long, RobotTelemetrySnapshot> states = new ConcurrentHashMap<>();

    public void acceptTelemetry(@Positive long robotId, @NotNull @Valid MqttTelemetryDTO telemetry) {
        Instant receivedAt = clock.instant();
        Assert.isTrue(!telemetry.getSentAt().isAfter(receivedAt.plus(FUTURE_TOLERANCE)),
                "Telemetry timestamp is too far in the future");
        if (!robotRepository.existsById(robotId)) {
            throw new ResourceNotFoundException("Robot", robotId);
        }

        RobotTelemetrySnapshot incoming = new RobotTelemetrySnapshot(
                robotId,
                telemetry.getBatteryPercent(),
                telemetry.getStatus(),
                telemetry.getMode(),
                telemetry.getSentAt(),
                receivedAt,
                false);

        RobotTelemetrySnapshot latest = states.merge(
                robotId,
                incoming,
                (previous, current) -> current.getSentAt().isAfter(previous.getSentAt()) ? current : previous);

        if (latest == incoming) {
            events.publishEvent(new TelemetryUpdatedEvent(incoming));
        }
    }

    @Transactional(readOnly = true)
    public void requireReadAccess(long robotId, Authentication authentication) {
        var actor = access.getActorFromToken(authentication);
        var robot = robotService.getById(robotId);
        access.ownsRobot(actor, robot);
    }

    @Transactional(readOnly = true)
    public Optional<RobotTelemetrySnapshot> getLatest(long robotId, Authentication authentication) {
        requireReadAccess(robotId, authentication);
        return getLatest(robotId);
    }

    public Optional<RobotTelemetrySnapshot> getLatest(long robotId) {
        validation.requirePositiveId(robotId, "Robot id");
        RobotTelemetrySnapshot snapshot = states.get(robotId);
        if (snapshot == null) {
            return Optional.empty();
        }
        Instant cutoff = clock.instant().minus(TELEMETRY_TIMEOUT);
        boolean stale = !snapshot.getSentAt().isAfter(cutoff) || !snapshot.getReceivedAt().isAfter(cutoff);
        return Optional.of(new RobotTelemetrySnapshot(snapshot.getRobotId(), snapshot.getBatteryPercent(),
                snapshot.getStatus(), snapshot.getMode(), snapshot.getSentAt(), snapshot.getReceivedAt(), stale));
    }
}
