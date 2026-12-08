package com.cslm.domain;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * A public certificate a network scan found on one or more host:port endpoints of a
 * {@link ScanTarget}. Identified per target by its SHA-256 fingerprint, so re-scanning
 * updates the same row instead of piling up duplicates. Public data only - never keys.
 */
@Entity
@Table(name = "discovered_certificates", uniqueConstraints = @UniqueConstraint(
        name = "uq_discovered_certificates_target_fp", columnNames = {"scan_target_id", "fingerprint_sha256"}))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DiscoveredCertificate {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "scan_target_id", nullable = false)
    private ScanTarget scanTarget;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "last_run_id")
    private ScanRun lastRun;

    @Column(name = "fingerprint_sha256", nullable = false, length = 64)
    private String fingerprintSha256;

    @Column(name = "common_name")
    private String commonName;

    @Column(length = 500)
    private String subject;

    @Column(length = 500)
    private String issuer;

    @Column(name = "serial_number")
    private String serialNumber;

    @Column(name = "subject_alt_names", length = 4000)
    private String subjectAltNames;

    @Column(name = "not_before")
    private LocalDate notBefore;

    @Column(name = "not_after", nullable = false)
    private LocalDate notAfter;

    @Column(length = 100)
    private String algorithm;

    @Column(name = "key_size")
    private Integer keySize;

    @Lob
    @Column(name = "certificate_pem", columnDefinition = "LONGTEXT")
    private String certificatePem;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Builder.Default
    private DiscoveryStatus status = DiscoveryStatus.PENDIENTE;

    // Plain id (not a @ManyToOne) so a soft-deleted inventory certificate never breaks a
    // lazy proxy - same reasoning as Certificate.issuerCertificateId.
    @Column(name = "certificate_id")
    private Long certificateId;

    @Column(name = "decided_by", length = 100)
    private String decidedBy;

    @Column(name = "decided_at")
    private LocalDateTime decidedAt;

    @Column(name = "ignore_reason", length = 500)
    private String ignoreReason;

    @Column(name = "first_seen_at", nullable = false)
    private LocalDateTime firstSeenAt;

    @Column(name = "last_seen_at", nullable = false)
    private LocalDateTime lastSeenAt;

    @OneToMany(mappedBy = "discoveredCertificate", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("host ASC, port ASC")
    @Builder.Default
    private List<DiscoveredEndpoint> endpoints = new ArrayList<>();

    @PrePersist
    void prePersist() {
        LocalDateTime now = LocalDateTime.now();
        if (firstSeenAt == null) {
            firstSeenAt = now;
        }
        if (lastSeenAt == null) {
            lastSeenAt = now;
        }
    }
}
