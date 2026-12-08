package com.cslm.domain;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** One execution of a scan over a {@link ScanTarget}, with its outcome counters. */
@Entity
@Table(name = "scan_runs")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ScanRun {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "scan_target_id", nullable = false)
    private ScanTarget scanTarget;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Builder.Default
    private ScanRunStatus status = ScanRunStatus.EN_CURSO;

    @Column(name = "triggered_by", length = 100)
    private String triggeredBy;

    @Column(name = "started_at", nullable = false)
    private LocalDateTime startedAt;

    @Column(name = "finished_at")
    private LocalDateTime finishedAt;

    @Column(name = "endpoints_total", nullable = false)
    @Builder.Default
    private Integer endpointsTotal = 0;

    @Column(name = "endpoints_scanned", nullable = false)
    @Builder.Default
    private Integer endpointsScanned = 0;

    // Endpoints that answered a TLS handshake and presented a certificate.
    @Column(name = "endpoints_tls", nullable = false)
    @Builder.Default
    private Integer endpointsTls = 0;

    @Column(name = "found_registered", nullable = false)
    @Builder.Default
    private Integer foundRegistered = 0;

    @Column(name = "found_pending", nullable = false)
    @Builder.Default
    private Integer foundPending = 0;

    @Column(name = "found_known", nullable = false)
    @Builder.Default
    private Integer foundKnown = 0;

    @Column(name = "found_ignored", nullable = false)
    @Builder.Default
    private Integer foundIgnored = 0;

    // Endpoints that could not be read (timeout, refused, not TLS...). Never abort the run.
    @Column(name = "errors_count", nullable = false)
    @Builder.Default
    private Integer errorsCount = 0;

    @Column(name = "error_summary", length = 2000)
    private String errorSummary;

    @PrePersist
    void prePersist() {
        if (startedAt == null) {
            startedAt = LocalDateTime.now();
        }
    }
}
