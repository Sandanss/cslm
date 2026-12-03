package com.cslm.service;

import com.cslm.audit.AuditService;
import com.cslm.domain.AssetCategory;
import com.cslm.domain.AssetRenewal;
import com.cslm.domain.RenewalStatus;
import com.cslm.dto.AssetRenewalDtos.AssetRenewalResponse;
import com.cslm.exception.BadRequestException;
import com.cslm.exception.ResourceNotFoundException;
import com.cslm.repository.AssetRenewalRepository;
import com.cslm.repository.CertificateRepository;
import com.cslm.security.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Drives the renewal workflow for certificates (asset_type is already polymorphic so
 * secrets can be added later without a redesign - see AssetRenewal). Only certificates
 * are wired up for now: requesting a renewal, moving it through REQUESTED -&gt;
 * IN_PROGRESS -&gt; ... and completing it, which links the replacement certificate and
 * flips the old one to status REPLACED via CertificateService.markReplaced().
 */
@Service
@RequiredArgsConstructor
@Transactional
public class AssetRenewalService {

    // "Open" = still being worked, i.e. not COMPLETED/CANCELLED - only one of these is
    // allowed per asset at a time so two people can't track the same renewal separately.
    private static final Set<RenewalStatus> OPEN_STATUSES = EnumSet.of(RenewalStatus.REQUESTED, RenewalStatus.IN_PROGRESS);

    private static final Set<RenewalStatus> COMPLETABLE_FROM = EnumSet.of(RenewalStatus.IN_PROGRESS);

    // Transitions reachable through changeStatus(). COMPLETED is deliberately absent from
    // every set here - it only happens through complete(), which also links the replacement
    // certificate and marks the old one REPLACED; see the class javadoc for the full diagram.
    private static final Map<RenewalStatus, Set<RenewalStatus>> ALLOWED_TRANSITIONS = new EnumMap<>(RenewalStatus.class);
    static {
        ALLOWED_TRANSITIONS.put(RenewalStatus.REQUESTED, EnumSet.of(RenewalStatus.IN_PROGRESS, RenewalStatus.CANCELLED));
        ALLOWED_TRANSITIONS.put(RenewalStatus.IN_PROGRESS, EnumSet.of(RenewalStatus.CANCELLED));
        ALLOWED_TRANSITIONS.put(RenewalStatus.COMPLETED, EnumSet.noneOf(RenewalStatus.class));
        ALLOWED_TRANSITIONS.put(RenewalStatus.CANCELLED, EnumSet.noneOf(RenewalStatus.class));
    }

    private final AssetRenewalRepository assetRenewalRepository;
    private final CertificateRepository certificateRepository;
    private final CertificateService certificateService;
    private final AuditService auditService;

    public List<AssetRenewalResponse> findForCertificate(Long certificateId) {
        assertCertificateExists(certificateId);
        return assetRenewalRepository.findByAssetTypeAndAssetIdOrderByRequestedAtDesc(AssetCategory.CERTIFICATE, certificateId)
                .stream().map(this::toResponse).toList();
    }

    public AssetRenewalResponse requestRenewal(Long certificateId, String notes) {
        assertCertificateExists(certificateId);
        if (assetRenewalRepository.existsByAssetTypeAndAssetIdAndStatusIn(AssetCategory.CERTIFICATE, certificateId, OPEN_STATUSES)) {
            throw new BadRequestException("This certificate already has an open renewal in progress");
        }
        String username = CurrentUser.username();
        AssetRenewal renewal = AssetRenewal.builder()
                .assetType(AssetCategory.CERTIFICATE)
                .assetId(certificateId)
                .status(RenewalStatus.REQUESTED)
                .requestedBy(username)
                .updatedBy(username)
                .notes(notes)
                .build();
        renewal = assetRenewalRepository.save(renewal);
        auditService.logCreate("AssetRenewal", renewal.getId());
        return toResponse(renewal);
    }

    public AssetRenewalResponse changeStatus(Long renewalId, RenewalStatus newStatus, String notes) {
        AssetRenewal renewal = getEntity(renewalId);
        if (newStatus == RenewalStatus.COMPLETED) {
            throw new BadRequestException("Use PUT /api/renewals/{id}/complete to move a renewal to COMPLETED");
        }
        Set<RenewalStatus> allowed = ALLOWED_TRANSITIONS.getOrDefault(renewal.getStatus(), Set.of());
        if (!allowed.contains(newStatus)) {
            throw new BadRequestException("Cannot move a renewal from " + renewal.getStatus() + " to " + newStatus
                    + ". Allowed from " + renewal.getStatus() + ": " + allowed);
        }
        auditService.logFieldChange("AssetRenewal", renewalId, "status", renewal.getStatus(), newStatus);
        renewal.setStatus(newStatus);
        renewal.setUpdatedBy(CurrentUser.username());
        if (notes != null) {
            renewal.setNotes(notes);
        }
        return toResponse(assetRenewalRepository.save(renewal));
    }

    public AssetRenewalResponse complete(Long renewalId, Long newCertificateId) {
        AssetRenewal renewal = getEntity(renewalId);
        if (!COMPLETABLE_FROM.contains(renewal.getStatus())) {
            throw new BadRequestException(
                    "A renewal can only be completed from IN_PROGRESS, not " + renewal.getStatus());
        }
        if (newCertificateId.equals(renewal.getAssetId())) {
            throw new BadRequestException("The replacement certificate must be a different certificate");
        }
        if (!certificateRepository.existsById(newCertificateId)) {
            throw ResourceNotFoundException.of("Certificate", newCertificateId);
        }

        auditService.logFieldChange("AssetRenewal", renewalId, "status", renewal.getStatus(), RenewalStatus.COMPLETED);
        renewal.setStatus(RenewalStatus.COMPLETED);
        renewal.setNewAssetId(newCertificateId);
        renewal.setUpdatedBy(CurrentUser.username());
        renewal = assetRenewalRepository.save(renewal);

        certificateService.markReplaced(renewal.getAssetId());
        return toResponse(renewal);
    }

    private AssetRenewal getEntity(Long id) {
        return assetRenewalRepository.findById(id).orElseThrow(() -> ResourceNotFoundException.of("AssetRenewal", id));
    }

    private void assertCertificateExists(Long certificateId) {
        if (!certificateRepository.existsById(certificateId)) {
            throw ResourceNotFoundException.of("Certificate", certificateId);
        }
    }

    private AssetRenewalResponse toResponse(AssetRenewal r) {
        String assetName = certificateRepository.findById(r.getAssetId()).map(c -> c.getName()).orElse(null);
        String newAssetName = r.getNewAssetId() == null ? null :
                certificateRepository.findById(r.getNewAssetId()).map(c -> c.getName()).orElse(null);
        return new AssetRenewalResponse(r.getId(), r.getAssetType().name(), r.getAssetId(), assetName,
                r.getStatus(), r.getRequestedBy(), r.getRequestedAt(), r.getUpdatedBy(), r.getUpdatedAt(),
                r.getNewAssetId(), newAssetName, r.getNotes());
    }
}
