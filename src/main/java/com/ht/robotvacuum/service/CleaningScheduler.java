package com.ht.robotvacuum.service;

import com.ht.robotvacuum.model.Schedule;
import com.ht.robotvacuum.repository.ScheduleRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class CleaningScheduler {

    static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private final ScheduleRepository scheduleRepository;
    private final ScheduledCleaningService cleaningService;
    private final Clock clock;
    private ZonedDateTime lastCheckedMinute;

    @Scheduled(cron = "0 * * * * *", zone = "Asia/Ho_Chi_Minh")
    public synchronized void checkSchedules() {
        var minute = clock.instant().atZone(ZONE).truncatedTo(ChronoUnit.MINUTES);
        if (minute.equals(lastCheckedMinute)) {
            return;
        }

        lastCheckedMinute = minute;

        for (Schedule schedule : scheduleRepository.findDueSchedules(
                minute.toLocalTime(), minute.getDayOfWeek().getValue())) {
            try {
                cleaningService.execute(schedule);
            } catch (RuntimeException ex) {
                log.warn("Scheduled cleaning failed (scheduleId={}, type={})", schedule.getId(), ex.getClass().getSimpleName());
            }
        }
    }
}
