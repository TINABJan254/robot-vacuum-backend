package com.ht.robotvacuum.dto.mqtt;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;

public record MqttAlertDTO(@NotBlank @Size(max = 255) String title,
                           String message,
                           @NotNull Instant sendAt) {
}
