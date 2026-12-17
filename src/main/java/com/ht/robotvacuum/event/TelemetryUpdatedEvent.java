package com.ht.robotvacuum.event;

import com.ht.robotvacuum.dto.response.RobotTelemetrySnapshot;

public record TelemetryUpdatedEvent(RobotTelemetrySnapshot snapshot) {
}
