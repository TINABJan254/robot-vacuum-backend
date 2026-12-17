package com.ht.robotvacuum.realtime;

import com.ht.robotvacuum.dto.response.RobotTelemetrySnapshot;
import com.ht.robotvacuum.event.TelemetryUpdatedEvent;
import com.ht.robotvacuum.service.RobotStateService;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Slf4j
@Component
@RequiredArgsConstructor
public class TelemetryWebSocketHandler extends TextWebSocketHandler {

    static final CloseStatus TOKEN_EXPIRED = new CloseStatus(4401, "Access token expired");

    private final RobotStateService states;
    private final ObjectMapper mapper;
    private final Clock clock;

    private final Map<Long, Map<String, WebSocketSession>> sessionsByRobot = new ConcurrentHashMap<>();
    private final Set<Long> staleNotified = ConcurrentHashMap.newKeySet();
    private final ExecutorService sender = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "telemetry-ws-sender");
        thread.setDaemon(true);
        return thread;
    });

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        Long robotId = robotId(session);
        if (robotId == null) {
            closeQuietly(session, CloseStatus.POLICY_VIOLATION);
            return;
        }
        sessionsByRobot.compute(robotId, (id, sessions) -> {
            if (sessions == null) {
                sessions = new ConcurrentHashMap<>();
            }
            sessions.put(session.getId(), session);
            return sessions;
        });
        enqueueTelemetry(List.of(session), robotId, states.getLatest(robotId).orElse(null));
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        Long robotId = robotId(session);
        if (robotId == null) {
            return;
        }
        sessionsByRobot.computeIfPresent(robotId, (id, sessions) -> {
            sessions.remove(session.getId());
            if (sessions.isEmpty()) {
                staleNotified.remove(id);
                return null;
            }
            return sessions;
        });
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.debug("Telemetry WebSocket transport error ({})", exception.getClass().getSimpleName());
        closeQuietly(session, CloseStatus.SERVER_ERROR);
    }

    @EventListener
    public void onTelemetry(TelemetryUpdatedEvent event) {
        RobotTelemetrySnapshot snapshot = event.snapshot();
        long robotId = snapshot.getRobotId();
        staleNotified.remove(robotId);
        Map<String, WebSocketSession> sessions = sessionsByRobot.get(robotId);
        if (sessions != null) {
            enqueueTelemetry(sessions.values(), robotId, snapshot);
        }
    }

    /** Closes connections whose access token expired and pushes the online -> offline (stale) transition. */
    @Scheduled(fixedDelay = 5_000)
    public void sweep() {
        Instant now = clock.instant();
        sessionsByRobot.forEach((robotId, sessions) -> {
            sessions.values().forEach(session -> {
                Object expiresAt = session.getAttributes().get(TelemetryHandshakeInterceptor.TOKEN_EXPIRES_AT);
                if (expiresAt instanceof Instant expiry && !expiry.isAfter(now)) {
                    closeQuietly(session, TOKEN_EXPIRED);
                }
            });
            states.getLatest(robotId).ifPresent(snapshot -> {
                if (snapshot.isStale() && staleNotified.add(robotId)) {
                    enqueueTelemetry(sessions.values(), robotId, snapshot);
                }
            });
        });
    }

    @PreDestroy
    void shutdown() {
        sender.shutdownNow();
    }

    private void enqueueTelemetry(Collection<WebSocketSession> sessions, long robotId,
                                  RobotTelemetrySnapshot snapshot) {
        TextMessage message;
        try {
            message = new TextMessage(mapper.writeValueAsString(new TelemetryMessage("telemetry", robotId, snapshot)));
        } catch (JacksonException ex) {
            log.warn("Could not serialize telemetry for robot {}", robotId);
            return;
        }
        for (WebSocketSession session : sessions) {
            sender.execute(() -> send(session, message));
        }
    }

    private void send(WebSocketSession session, TextMessage message) {
        if (!session.isOpen()) {
            return;
        }
        try {
            session.sendMessage(message);
        } catch (IOException | RuntimeException ex) {
            log.debug("Telemetry WebSocket send failed ({})", ex.getClass().getSimpleName());
            closeQuietly(session, CloseStatus.SESSION_NOT_RELIABLE);
        }
    }

    private record TelemetryMessage(String type, long robotId, RobotTelemetrySnapshot data) {
    }

    private static Long robotId(WebSocketSession session) {
        return session.getAttributes().get(TelemetryHandshakeInterceptor.ROBOT_ID) instanceof Long id ? id : null;
    }

    private static void closeQuietly(WebSocketSession session, CloseStatus status) {
        try {
            if (session.isOpen()) {
                session.close(status);
            }
        } catch (IOException | RuntimeException ignored) {
            // Already closing.
        }
    }
}
