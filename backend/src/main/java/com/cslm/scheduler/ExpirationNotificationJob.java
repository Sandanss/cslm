package com.cslm.scheduler;

import com.cslm.domain.*;
import com.cslm.repository.ApplicationAssetRepository;
import com.cslm.repository.CertificateRepository;
import com.cslm.repository.NotificationRuleRepository;
import com.cslm.repository.SecretRepository;
import com.cslm.service.NotificationService;
import com.cslm.service.SemaphoreService;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

/**
 * Daily job: finds certificates/secrets matching an enabled notification rule's
 * "days before expiration" threshold and sends the corresponding email, once per
 * (asset, rule, day) to avoid duplicate sends. Designed to run under Spring Scheduler
 * for now; the per-asset check is idempotent so it can later run as a distributed job
 * (e.g. one shard per asset range) without behavior changes.
 *
 * <p>One asset failing to process (e.g. a bad relation loaded lazily) never aborts the
 * rest of the run - it's logged, counted, and skipped so every other asset still gets
 * evaluated. The outcome of the last run is tracked here and surfaced by
 * {@link com.cslm.health.NotificationJobHealthIndicator} so a silently-broken job (one
 * that stops running, or keeps failing) shows up in /actuator/health instead of only in
 * logs nobody is watching.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ExpirationNotificationJob {

    private final CertificateRepository certificateRepository;
    private final SecretRepository secretRepository;
    private final NotificationRuleRepository notificationRuleRepository;
    private final ApplicationAssetRepository applicationAssetRepository;
    private final NotificationService notificationService;
    private final SemaphoreService semaphoreService;
    private final MeterRegistry meterRegistry;

    @Value("${cslm.notifications.enabled:true}")
    private boolean notificationsEnabled;

    private final AtomicReference<Instant> lastRunAt = new AtomicReference<>();
    private final AtomicReference<String> lastStatus = new AtomicReference<>("NEVER_RUN");
    private final AtomicReference<String> lastError = new AtomicReference<>();
    private final AtomicReference<Integer> lastSentCount = new AtomicReference<>(0);
    private final AtomicReference<Integer> lastAssetErrorCount = new AtomicReference<>(0);

    public boolean isNotificationsEnabled() {
        return notificationsEnabled;
    }

    public Instant getLastRunAt() {
        return lastRunAt.get();
    }

    public String getLastStatus() {
        return lastStatus.get();
    }

    public String getLastError() {
        return lastError.get();
    }

    public int getLastSentCount() {
        return lastSentCount.get();
    }

    public int getLastAssetErrorCount() {
        return lastAssetErrorCount.get();
    }

    @Scheduled(cron = "${cslm.notifications.cron:0 0 7 * * *}")
    @Transactional
    public void run() {
        if (!notificationsEnabled) {
            log.info("Expiration notification job is disabled (cslm.notifications.enabled=false)");
            return;
        }

        Timer.Sample sample = Timer.start(meterRegistry);
        try {
            List<NotificationRule> rules = notificationRuleRepository.findByEnabledTrue();
            int sent = 0;
            int assetErrors = 0;
            if (!rules.isEmpty()) {
                for (Certificate cert : certificateRepository.findAll()) {
                    if ("REPLACED".equals(cert.getStatus())) {
                        continue; // already renewed - see AssetRenewalService.complete()
                    }
                    try {
                        sent += processAsset(rules, "CERTIFICATE", AssetCategory.CERTIFICATE, cert.getId(), cert.getName(),
                                cert.getExpirationDate(), cert.getEnvironment().getName(), cert.getTeam());
                    } catch (Exception e) {
                        assetErrors++;
                        log.warn("Skipping certificate #{} in expiration notification job: {}", cert.getId(), e.getMessage(), e);
                    }
                }
                for (Secret secret : secretRepository.findAll()) {
                    if (secret.getExpirationDate() == null) {
                        continue;
                    }
                    try {
                        sent += processAsset(rules, "SECRET", AssetCategory.SECRET, secret.getId(), secret.getName(),
                                secret.getExpirationDate(), secret.getEnvironment().getName(), secret.getTeam());
                    } catch (Exception e) {
                        assetErrors++;
                        log.warn("Skipping secret #{} in expiration notification job: {}", secret.getId(), e.getMessage(), e);
                    }
                }
            }

            lastRunAt.set(Instant.now());
            lastSentCount.set(sent);
            lastAssetErrorCount.set(assetErrors);
            lastStatus.set(assetErrors == 0 ? "SUCCESS" : "PARTIAL_FAILURE");
            lastError.set(assetErrors == 0 ? null : assetErrors + " asset(s) failed to process - see logs");
            meterRegistry.counter("cslm.notifications.job.runs", "outcome", lastStatus.get()).increment();
            log.info("Expiration notification job finished: {} email(s) sent, {} asset(s) skipped due to errors",
                    sent, assetErrors);
        } catch (Exception e) {
            // Something broke before/outside the per-asset loop (e.g. rules lookup itself
            // failed) - record it instead of letting it disappear into the scheduler's
            // default error handler, which only logs it once and moves on.
            lastRunAt.set(Instant.now());
            lastStatus.set("FAILED");
            lastError.set(e.getMessage());
            meterRegistry.counter("cslm.notifications.job.runs", "outcome", "FAILED").increment();
            log.error("Expiration notification job failed", e);
        } finally {
            sample.stop(meterRegistry.timer("cslm.notifications.job.duration"));
        }
    }

    private int processAsset(List<NotificationRule> rules, String category, AssetCategory assetType, Long assetId,
                              String name, java.time.LocalDate expirationDate, String environmentName,
                              Team team) {
        if (expirationDate == null) {
            return 0;
        }
        long daysRemaining = semaphoreService.daysRemaining(expirationDate);
        int sent = 0;
        for (NotificationRule rule : rules) {
            boolean applies = "ALL".equals(rule.getAssetCategory()) || rule.getAssetCategory().equals(category);
            if (!applies || daysRemaining != rule.getDaysBefore()) {
                continue;
            }
            if (notificationService.alreadyNotifiedToday(assetType, assetId, rule.getId())) {
                continue;
            }
            String applicationNames = applicationAssetRepository.findByAssetTypeAndAssetId(assetType, assetId).stream()
                    .map(aa -> aa.getApplication().getName()).distinct().collect(Collectors.joining(", "));
            String location = applicationAssetRepository.findByAssetTypeAndAssetId(assetType, assetId).stream()
                    .filter(aa -> aa.getLocationType() != null)
                    .map(aa -> aa.getLocationType().getName()).distinct().collect(Collectors.joining(", "));

            List<NotificationHistory> histories = notificationService.sendExpirationNotification(assetType, assetId,
                    name, applicationNames, environmentName, team, expirationDate, location, rule);
            sent += (int) histories.stream().filter(h -> "SENT".equals(h.getStatus())).count();
        }
        return sent;
    }
}
