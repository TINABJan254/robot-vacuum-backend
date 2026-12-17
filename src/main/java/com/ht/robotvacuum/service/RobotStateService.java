package com.ht.robotvacuum.service;

import com.ht.robotvacuum.dto.mqtt.MqttTelemetryDTO;
import com.ht.robotvacuum.dto.response.RobotTelemetrySnapshot;
import com.ht.robotvacuum.event.TelemetryUpdatedEvent;
import com.ht.robotvacuum.exception.ResourceNotFoundException;
import com.ht.robotvacuum.repository.RobotRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.Assert;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Service
@RequiredArgsConstructor
public class RobotStateService {

    private static final Duration TELEMETRY_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration FUTURE_TOLERANCE = Duration.ofSeconds(5);

    private final RobotRepository robots;
    private final ServiceValidation validation;
    private final Clock clock;
    private final CrudAccess access;
    private final ApplicationEventPublisher events;
    private final ConcurrentHashMap<Long, RobotTelemetrySnapshot> states = new ConcurrentHashMap<>();

    public void acceptTelemetry(long robotId, MqttTelemetryDTO telemetry) {
        validation.requirePositiveId(robotId, "Robot id");
        Assert.notNull(telemetry, "Telemetry is required");
        validation.validate(telemetry);
        Instant receivedAt = clock.instant();
        Assert.isTrue(!telemetry.getSentAt().isAfter(receivedAt.plus(FUTURE_TOLERANCE)),
                "Telemetry timestamp is too far in the future");
        if (!robots.existsById(robotId)) {
            throw new ResourceNotFoundException("Robot", robotId);
        }

        RobotTelemetrySnapshot incoming = new RobotTelemetrySnapshot(robotId, telemetry.getBatteryPercent(),
                telemetry.getStatus(), telemetry.getMode(), telemetry.getSentAt(), receivedAt, false);
        RobotTelemetrySnapshot latest = states.merge(robotId, incoming,
                (previous, current) -> current.getSentAt().isAfter(previous.getSentAt()) ? current : previous);
        if (latest == incoming) {
            events.publishEvent(new TelemetryUpdatedEvent(incoming));
        }
    }

    /**
     * Checks that the caller may read this robot's live state. Throws the same exceptions as the
     * HTTP endpoints: ResourceNotFoundException, BadCredentialsException or AccessDeniedException.
     */
    @Transactional(readOnly = true)
    public void requireReadAccess(long robotId, Authentication authentication) {
        access.robot(access.actor(authentication), robotId);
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
