package com.cslm.health;

import com.cslm.scheduler.ExpirationNotificationJob;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.Status;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NotificationJobHealthIndicatorTest {

    private final ExpirationNotificationJob job = mock(ExpirationNotificationJob.class);
    private final NotificationJobHealthIndicator indicator = new NotificationJobHealthIndicator(job);

    @Test
    void reportsUpWithoutRunningWhenNotificationsAreDisabled() {
        when(job.isNotificationsEnabled()).thenReturn(false);

        Health health = indicator.health();

        assertThat(health.getStatus()).isEqualTo(Status.UP);
        assertThat(health.getDetails()).containsEntry("enabled", false);
    }

    @Test
    void reportsUnknownWhenTheJobHasNeverRunSinceStartup() {
        when(job.isNotificationsEnabled()).thenReturn(true);
        when(job.getLastRunAt()).thenReturn(null);

        Health health = indicator.health();

        assertThat(health.getStatus()).isEqualTo(Status.UNKNOWN);
    }

    @Test
    void reportsDownWhenTheLastRunFailed() {
        when(job.isNotificationsEnabled()).thenReturn(true);
        when(job.getLastRunAt()).thenReturn(Instant.now());
        when(job.getLastStatus()).thenReturn("FAILED");
        when(job.getLastError()).thenReturn("DB connection lost");

        Health health = indicator.health();

        assertThat(health.getStatus()).isEqualTo(Status.DOWN);
        assertThat(health.getDetails()).containsEntry("lastError", "DB connection lost");
    }

    @Test
    void reportsDownWhenTheLastRunIsStale() {
        when(job.isNotificationsEnabled()).thenReturn(true);
        when(job.getLastRunAt()).thenReturn(Instant.now().minus(70, java.time.temporal.ChronoUnit.HOURS));
        when(job.getLastStatus()).thenReturn("SUCCESS");
        ReflectionTestUtils.setField(indicator, "staleAfterHours", 48L);

        Health health = indicator.health();

        assertThat(health.getStatus()).isEqualTo(Status.DOWN);
        assertThat(health.getDetails()).containsEntry("stale", true);
    }

    @Test
    void reportsUpForARecentSuccessfulRun() {
        when(job.isNotificationsEnabled()).thenReturn(true);
        when(job.getLastRunAt()).thenReturn(Instant.now().minus(2, java.time.temporal.ChronoUnit.HOURS));
        when(job.getLastStatus()).thenReturn("SUCCESS");
        when(job.getLastSentCount()).thenReturn(5);
        when(job.getLastAssetErrorCount()).thenReturn(0);
        ReflectionTestUtils.setField(indicator, "staleAfterHours", 48L);

        Health health = indicator.health();

        assertThat(health.getStatus()).isEqualTo(Status.UP);
        assertThat(health.getDetails()).containsEntry("lastSentCount", 5);
        assertThat(health.getDetails()).doesNotContainKey("assetErrors");
    }

    @Test
    void reportsUpButFlagsAssetErrorsForAPartialFailure() {
        when(job.isNotificationsEnabled()).thenReturn(true);
        when(job.getLastRunAt()).thenReturn(Instant.now().minus(2, java.time.temporal.ChronoUnit.HOURS));
        when(job.getLastStatus()).thenReturn("PARTIAL_FAILURE");
        when(job.getLastAssetErrorCount()).thenReturn(3);
        ReflectionTestUtils.setField(indicator, "staleAfterHours", 48L);

        Health health = indicator.health();

        assertThat(health.getStatus()).isEqualTo(Status.UP);
        assertThat(health.getDetails()).containsEntry("assetErrors", 3);
    }
}
