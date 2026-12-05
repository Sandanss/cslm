package com.cslm.domain;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * Tracks the renewal lifecycle of a certificate (or, later, a secret) end to end -
 * "someone asked for this to be renewed" through "it was replaced by asset X" -
 * instead of that only living in whoever did it's head. See {@link RenewalStatus}
 * for the state machine.
 */
@Entity
@Table(name = "asset_renewals")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AssetRenewal {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(name = "asset_type", nullable = false, length = 20)
    private AssetCategory assetType;

    @Column(name = "asset_id", nullable = false)
    private Long assetId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Builder.Default
    private RenewalStatus status = RenewalStatus.REQUESTED;

    @Column(name = "requested_by", nullable = false, length = 100)
    private String requestedBy;

    @Column(name = "requested_at", nullable = false)
    private LocalDateTime requestedAt;

    @Column(name = "updated_by", length = 100)
    private String updatedBy;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    // The certificate that replaced this one - set only once status reaches COMPLETED.
    @Column(name = "new_asset_id")
    private Long newAssetId;

    // The CSR (PKCS#10) generated in the browser for this renewal. Public information only
    // (public key + proof of possession, never a private key) - safe to persist so it can be
    // re-downloaded and so the signed certificate uploaded later can be checked against it.
    @Lob
    @Column(name = "csr_pem", columnDefinition = "LONGTEXT")
    private String csrPem;

    @Column(name = "csr_generated_at")
    private LocalDateTime csrGeneratedAt;

    @Column(length = 2000)
    private String notes;

    @PrePersist
    void prePersist() {
        if (requestedAt == null) {
            requestedAt = LocalDateTime.now();
        }
        updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
