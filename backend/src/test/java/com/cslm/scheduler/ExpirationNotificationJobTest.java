package com.cslm.scheduler;

import com.cslm.domain.AssetCategory;
import com.cslm.domain.Certificate;
import com.cslm.domain.Environment;
import com.cslm.domain.NotificationHistory;
import com.cslm.domain.NotificationRule;
import com.cslm.repository.ApplicationAssetRepository;
import com.cslm.repository.CertificateRepository;
import com.cslm.repository.NotificationRuleRepository;
import com.cslm.repository.SecretRepository;
import com.cslm.service.NotificationService;
import com.cslm.service.SemaphoreService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ExpirationNotificationJobTest {

    private final CertificateRepository certificateRepository = mock(CertificateRepository.class);
    private final SecretRepository secretRepository = mock(SecretRepository.class);
    private final NotificationRuleRepository notificationRuleRepository = mock(NotificationRuleRepository.class);
    private final ApplicationAssetRepository applicationAssetRepository = mock(ApplicationAssetRepository.class);
    private final NotificationService notificationService = mock(NotificationService.class);
    private final SemaphoreService semaphoreService = mock(SemaphoreService.class);
    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();

    private final ExpirationNotificationJob job = new ExpirationNotificationJob(
            certificateRepository, secretRepository, notificationRuleRepository, applicationAssetRepository,
            notificationService, semaphoreService, meterRegistry);

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(job, "notificationsEnabled", true);
        when(secretRepository.findAll()).thenReturn(List.of());
    }

    @Test
    void disabledJobDoesNothingAndLeavesStateAsNeverRun() {
        ReflectionTestUtils.setField(job, "notificationsEnabled", false);

        job.run();

        assertThat(job.getLastRunAt()).isNull();
        assertThat(job.getLastStatus()).isEqualTo("NEVER_RUN");
        assertThat(meterRegistry.find("cslm.notifications.job.runs").counter()).isNull();
    }

    @Test
    void emptyRulesStillRecordsASuccessfulRunWithNothingSent() {
        when(notificationRuleRepository.findByEnabledTrue()).thenReturn(List.of());

        job.run();

        assertThat(job.getLastRunAt()).isNotNull();
        assertThat(job.getLastStatus()).isEqualTo("SUCCESS");
        assertThat(job.getLastSentCount()).isEqualTo(0);
        assertThat(job.getLastAssetErrorCount()).isEqualTo(0);
        assertThat(meterRegistry.counter("cslm.notifications.job.runs", "outcome", "SUCCESS").count()).isEqualTo(1.0);
        assertThat(meterRegistry.get("cslm.notifications.job.duration").timer().count()).isEqualTo(1);
    }

    @Test
    void oneBrokenCertificateDoesNotAbortProcessingOfTheRest() {
        NotificationRule rule = NotificationRule.builder().id(7L).assetCategory("ALL").daysBefore(5).enabled(true).build();
        when(notificationRuleRepository.findByEnabledTrue()).thenReturn(List.of(rule));

        // Simulates a bug/data issue (e.g. a lazy relation that fails to initialize):
        // no environment set, so cert.getEnvironment().getName() throws a NullPointerException.
        Certificate broken = Certificate.builder().id(1L).name("broken-cert")
                .expirationDate(LocalDate.now().plusDays(5)).build();
        Certificate healthy = Certificate.builder().id(2L).name("healthy-cert")
                .environment(Environment.builder().id(1L).name("Production").build())
                .expirationDate(LocalDate.now().plusDays(5)).build();
        when(certificateRepository.findAll()).thenReturn(List.of(broken, healthy));

        when(semaphoreService.daysRemaining(any())).thenReturn(5L);
        when(applicationAssetRepository.findByAssetTypeAndAssetId(any(), any())).thenReturn(List.of());
        when(notificationService.alreadyNotifiedToday(eq(AssetCategory.CERTIFICATE), eq(2L), eq(7L))).thenReturn(false);
        when(notificationService.sendExpirationNotification(eq(AssetCategory.CERTIFICATE), eq(2L), any(), any(), any(),
                any(), any(), any(), eq(rule)))
                .thenReturn(List.of(NotificationHistory.builder().status("SENT").build()));

        job.run();

        assertThat(job.getLastSentCount()).isEqualTo(1); // only the healthy certificate's notification
        assertThat(job.getLastAssetErrorCount()).isEqualTo(1); // the broken one was skipped, not fatal
        assertThat(job.getLastStatus()).isEqualTo("PARTIAL_FAILURE");
        assertThat(job.getLastError()).contains("1 asset(s) failed");
        assertThat(meterRegistry.counter("cslm.notifications.job.runs", "outcome", "PARTIAL_FAILURE").count())
                .isEqualTo(1.0);
    }

    @Test
    void aFailureOutsideThePerAssetLoopIsRecordedAsFailed() {
        when(notificationRuleRepository.findByEnabledTrue()).thenThrow(new RuntimeException("DB connection lost"));

        job.run();

        assertThat(job.getLastStatus()).isEqualTo("FAILED");
        assertThat(job.getLastError()).isEqualTo("DB connection lost");
        assertThat(meterRegistry.counter("cslm.notifications.job.runs", "outcome", "FAILED").count()).isEqualTo(1.0);
        assertThat(meterRegistry.get("cslm.notifications.job.duration").timer().count()).isEqualTo(1);
    }
}
