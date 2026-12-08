package com.cslm.scheduler;

import com.cslm.discovery.DiscoveryProperties;
import com.cslm.domain.ScanTarget;
import com.cslm.repository.ScanTargetRepository;
import com.cslm.service.NetworkScanService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Optional periodic re-scan of every enabled target (cslm.discovery.schedule-enabled,
 * off by default). Same per-target rules as "Escanear ahora": a target already being
 * scanned is skipped, and one target failing never stops the others.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class NetworkDiscoveryJob {

    private final DiscoveryProperties properties;
    private final ScanTargetRepository scanTargetRepository;
    private final NetworkScanService networkScanService;

    @Scheduled(cron = "${cslm.discovery.cron:0 0 2 * * *}")
    public void run() {
        if (!properties.isScheduleEnabled()) {
            return;
        }
        for (ScanTarget target : scanTargetRepository.findByEnabledTrue()) {
            try {
                networkScanService.startScan(target.getId());
            } catch (RuntimeException e) {
                log.warn("Scheduled discovery skipped target #{} ({}): {}", target.getId(), target.getName(), e.getMessage());
            }
        }
    }
}
