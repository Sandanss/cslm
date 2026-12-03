package com.cslm.health;

import com.cslm.scheduler.ExpirationNotificationJob;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * Surfaces the daily expiration-notification job's last outcome under
 * /actuator/health (component "notificationJob") so a job that silently stopped
 * running, or that has been failing, shows up as DOWN instead of only existing as a
 * log line nobody is watching. "Stale" (no run in cslm.notifications.health.stale-after-hours,
 * default 48h - double the daily cron period) is treated the same as a failure, since
 * for this job "it didn't run" is just as bad as "it ran and failed".
 */
@Component("notificationJob")
@RequiredArgsConstructor
public class NotificationJobHealthIndicator implements HealthIndicator {

    private final ExpirationNotificationJob job;

    @Value("${cslm.notifications.health.stale-after-hours:48}")
    private long staleAfterHours;

    @Override
    public Health health() {
        if (!job.isNotificationsEnabled()) {
            return Health.up().withDetail("enabled", false).build();
        }

        Instant lastRunAt = job.getLastRunAt();
        if (lastRunAt == null) {
            return Health.unknown()
                    .withDetail("message", "Job has not run yet since this instance started")
                    .build();
        }

        Health.Builder builder;
        if ("FAILED".equals(job.getLastStatus())) {
            builder = Health.down().withDetail("lastError", job.getLastError());
        } else if (Duration.between(lastRunAt, Instant.now()).toHours() >= staleAfterHours) {
            builder = Health.down()
                    .withDetail("stale", true)
                    .withDetail("staleAfterHours", staleAfterHours);
        } else {
            builder = Health.up();
            if (job.getLastAssetErrorCount() > 0) {
                builder.withDetail("assetErrors", job.getLastAssetErrorCount());
            }
        }

        return builder
                .withDetail("lastRunAt", lastRunAt)
                .withDetail("lastStatus", job.getLastStatus())
                .withDetail("lastSentCount", job.getLastSentCount())
                .build();
    }
}
