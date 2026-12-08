package com.cslm.service;

import com.cslm.audit.AuditService;
import com.cslm.discovery.DiscoveryProperties;
import com.cslm.discovery.TargetExpander;
import com.cslm.discovery.TargetExpander.Endpoint;
import com.cslm.discovery.TlsCertificateGrabber;
import com.cslm.domain.ScanRun;
import com.cslm.domain.ScanRunStatus;
import com.cslm.domain.ScanTarget;
import com.cslm.dto.DiscoveryDtos.ScanRunResponse;
import com.cslm.exception.BadRequestException;
import com.cslm.exception.ResourceNotFoundException;
import com.cslm.repository.ScanRunRepository;
import com.cslm.repository.ScanTargetRepository;
import com.cslm.security.CurrentUser;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.cert.X509Certificate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runs a scan of one {@link ScanTarget} in the background:
 * <ol>
 *   <li>expand hosts/ports (enforcing the limits of {@link DiscoveryProperties});</li>
 *   <li>TLS-handshake every host:port in parallel (bounded pool) and keep the leaf certificate;</li>
 *   <li>group endpoints by certificate fingerprint (the same certificate on many servers
 *       counts once) and hand each to {@link DiscoveryService#processFinding};</li>
 *   <li>store the counters on the {@link ScanRun}.</li>
 * </ol>
 * Unreachable / non-TLS endpoints are counted as errors and never abort the run.
 */
@Service
@Slf4j
public class NetworkScanService {

    private static final int MAX_ERRORS_IN_SUMMARY = 15;
    private static final int PROGRESS_EVERY = 10;

    private final ScanTargetRepository scanTargetRepository;
    private final ScanRunRepository scanRunRepository;
    private final DiscoveryService discoveryService;
    private final AuditService auditService;
    private final DiscoveryProperties properties;
    private final TransactionTemplate tx;
    // Runs themselves: a small pool so several targets can scan at once without unbounded threads.
    private final ExecutorService runExecutor = Executors.newFixedThreadPool(2, daemonThreads("cslm-scan-run-"));

    public NetworkScanService(ScanTargetRepository scanTargetRepository, ScanRunRepository scanRunRepository,
                              DiscoveryService discoveryService, AuditService auditService,
                              DiscoveryProperties properties, PlatformTransactionManager transactionManager) {
        this.scanTargetRepository = scanTargetRepository;
        this.scanRunRepository = scanRunRepository;
        this.discoveryService = discoveryService;
        this.auditService = auditService;
        this.properties = properties;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /**
     * Starts a scan and returns immediately with the run (status EN_CURSO); poll
     * GET /api/discovery/runs/{id} for progress. One active run per target at a time.
     */
    public synchronized ScanRunResponse startScan(Long targetId) {
        String triggeredBy = CurrentUser.username();
        ScanRun run = tx.execute(status -> {
            ScanTarget target = scanTargetRepository.findById(targetId)
                    .orElseThrow(() -> ResourceNotFoundException.of("ScanTarget", targetId));
            if (!Boolean.TRUE.equals(target.getEnabled())) {
                throw new BadRequestException("El objetivo '" + target.getName() + "' está inactivo.");
            }
            if (scanRunRepository.existsByScanTargetIdAndStatus(targetId, ScanRunStatus.EN_CURSO)) {
                throw new BadRequestException("Ya hay un escaneo en curso para '" + target.getName() + "'.");
            }
            List<Endpoint> endpoints = TargetExpander.expand(target.getHosts(), target.getPorts(), properties);
            ScanRun created = scanRunRepository.save(ScanRun.builder()
                    .scanTarget(target)
                    .status(ScanRunStatus.EN_CURSO)
                    .triggeredBy(triggeredBy)
                    .endpointsTotal(endpoints.size())
                    .build());
            auditService.logCreate("ScanRun", created.getId());
            return created;
        });

        Long runId = run.getId();
        // Carry the caller's identity into the background thread, so inventory rows created by
        // this scan are audited as the person who pressed "Escanear ahora" (or "system").
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        runExecutor.submit(() -> {
            SecurityContext context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(auth);
            SecurityContextHolder.setContext(context);
            try {
                execute(runId, targetId);
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
        return discoveryService.getRun(runId);
    }

    void execute(Long runId, Long targetId) {
        AtomicInteger scanned = new AtomicInteger();
        int tls = 0;
        int registered = 0;
        int pending = 0;
        int known = 0;
        int ignored = 0;
        int errors = 0;
        List<String> errorSamples = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, properties.getThreads()), daemonThreads("cslm-scan-tls-"));
        try {
            ScanTarget target = tx.execute(s -> scanTargetRepository.findById(targetId).orElseThrow());
            List<Endpoint> endpoints = TargetExpander.expand(target.getHosts(), target.getPorts(), properties);
            TlsCertificateGrabber grabber = new TlsCertificateGrabber(properties.getConnectTimeoutMs(), properties.getReadTimeoutMs());

            CompletionService<TlsCertificateGrabber.Result> completion = new ExecutorCompletionService<>(pool);
            for (Endpoint endpoint : endpoints) {
                completion.submit(() -> grabber.grab(endpoint.host(), endpoint.port()));
            }

            // fingerprint -> (certificate, endpoints where it was seen)
            Map<String, X509Certificate> certificates = new LinkedHashMap<>();
            Map<String, List<Endpoint>> seenAt = new LinkedHashMap<>();
            for (int i = 0; i < endpoints.size(); i++) {
                TlsCertificateGrabber.Result result = completion.take().get();
                int done = scanned.incrementAndGet();
                if (result.ok()) {
                    tls++;
                    String fp = DiscoveryService.sha256(result.certificate());
                    certificates.putIfAbsent(fp, result.certificate());
                    seenAt.computeIfAbsent(fp, k -> new ArrayList<>()).add(new Endpoint(result.host(), result.port()));
                } else {
                    errors++;
                    if (errorSamples.size() < MAX_ERRORS_IN_SUMMARY) {
                        errorSamples.add(new Endpoint(result.host(), result.port()) + " - " + result.error());
                    }
                }
                if (done % PROGRESS_EVERY == 0) {
                    updateProgress(runId, done, tls, errors);
                }
            }

            for (Map.Entry<String, X509Certificate> entry : certificates.entrySet()) {
                try {
                    switch (discoveryService.processFinding(runId, targetId, entry.getValue(), seenAt.get(entry.getKey()))) {
                        case REGISTERED -> registered++;
                        case PENDING -> pending++;
                        case KNOWN -> known++;
                        case IGNORED -> ignored++;
                    }
                } catch (RuntimeException e) {
                    errors++;
                    log.warn("Scan run #{}: could not process certificate seen at {}: {}", runId, seenAt.get(entry.getKey()), e.getMessage());
                    if (errorSamples.size() < MAX_ERRORS_IN_SUMMARY) {
                        errorSamples.add(seenAt.get(entry.getKey()).get(0) + " - no se pudo registrar: " + e.getMessage());
                    }
                }
            }

            finish(runId, ScanRunStatus.COMPLETADO, scanned.get(), tls, registered, pending, known, ignored, errors,
                    summarize(errorSamples, errors));
            log.info("Scan run #{} finished: {} endpoint(s), {} with TLS, {} registered, {} pending, {} known, {} ignored, {} error(s)",
                    runId, scanned.get(), tls, registered, pending, known, ignored, errors);
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.error("Scan run #{} failed", runId, e);
            finish(runId, ScanRunStatus.FALLIDO, scanned.get(), tls, registered, pending, known, ignored, errors,
                    "El escaneo falló: " + e.getMessage());
        } finally {
            pool.shutdownNow();
        }
    }

    private void updateProgress(Long runId, int scanned, int tls, int errors) {
        tx.executeWithoutResult(s -> scanRunRepository.findById(runId).ifPresent(run -> {
            run.setEndpointsScanned(scanned);
            run.setEndpointsTls(tls);
            run.setErrorsCount(errors);
            scanRunRepository.save(run);
        }));
    }

    private void finish(Long runId, ScanRunStatus status, int scanned, int tls, int registered, int pending, int known,
                        int ignored, int errors, String errorSummary) {
        tx.executeWithoutResult(s -> scanRunRepository.findById(runId).ifPresent(run -> {
            run.setStatus(status);
            run.setFinishedAt(LocalDateTime.now());
            run.setEndpointsScanned(scanned);
            run.setEndpointsTls(tls);
            run.setFoundRegistered(registered);
            run.setFoundPending(pending);
            run.setFoundKnown(known);
            run.setFoundIgnored(ignored);
            run.setErrorsCount(errors);
            run.setErrorSummary(errorSummary == null ? null
                    : errorSummary.length() > 2000 ? errorSummary.substring(0, 2000) : errorSummary);
            scanRunRepository.save(run);
        }));
    }

    private static String summarize(List<String> samples, int total) {
        if (samples.isEmpty()) {
            return null;
        }
        String joined = String.join("\n", samples);
        return total > samples.size() ? joined + "\n... y " + (total - samples.size()) + " más" : joined;
    }

    /** A run left EN_CURSO by a backend restart can never finish: close it so the target can be scanned again. */
    @EventListener(ApplicationReadyEvent.class)
    public void closeInterruptedRuns() {
        tx.executeWithoutResult(s -> scanRunRepository.findByStatus(ScanRunStatus.EN_CURSO).forEach(run -> {
            run.setStatus(ScanRunStatus.FALLIDO);
            run.setFinishedAt(LocalDateTime.now());
            run.setErrorSummary("Interrumpido por un reinicio del backend.");
            scanRunRepository.save(run);
        }));
    }

    @PreDestroy
    void shutdown() {
        runExecutor.shutdownNow();
    }

    private static ThreadFactory daemonThreads(String prefix) {
        AtomicInteger counter = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, prefix + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }
}
