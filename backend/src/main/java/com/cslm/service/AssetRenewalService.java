package com.cslm.service;

import com.cslm.audit.AuditService;
import com.cslm.domain.AssetCategory;
import com.cslm.domain.AssetRenewal;
import com.cslm.domain.Certificate;
import com.cslm.domain.RenewalStatus;
import com.cslm.domain.Team;
import com.cslm.domain.User;
import com.cslm.dto.AssetRenewalDtos.AssetRenewalResponse;
import com.cslm.dto.CertificateDtos.CertificateParseResponse;
import com.cslm.dto.CertificateDtos.CertificateRequest;
import com.cslm.dto.CertificateDtos.CertificateResponse;
import com.cslm.dto.CommonDtos.ApplicationLinkRequest;
import com.cslm.exception.BadRequestException;
import com.cslm.exception.ForbiddenException;
import com.cslm.exception.ResourceNotFoundException;
import com.cslm.repository.ApplicationAssetRepository;
import com.cslm.repository.AssetRenewalRepository;
import com.cslm.repository.CertificateRepository;
import com.cslm.repository.UserRepository;
import com.cslm.security.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.security.cert.X509Certificate;
import java.time.LocalDateTime;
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
    private final ApplicationAssetRepository applicationAssetRepository;
    private final UserRepository userRepository;
    private final CertificateService certificateService;
    private final CertificateParsingService certificateParsingService;
    private final CsrService csrService;
    private final AuditService auditService;

    public List<AssetRenewalResponse> findForCertificate(Long certificateId) {
        assertCertificateExists(certificateId);
        return assetRenewalRepository.findByAssetTypeAndAssetIdOrderByRequestedAtDesc(AssetCategory.CERTIFICATE, certificateId)
                .stream().map(this::toResponse).toList();
    }

    public AssetRenewalResponse requestRenewal(Long certificateId, String notes) {
        Certificate cert = getCertificateEntity(certificateId);
        assertCanManage(cert);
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
        assertCanManage(getCertificateEntity(renewal.getAssetId()));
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

    // Attaches (or replaces) the CSR generated in the browser for this renewal. Only the CSR
    // itself is stored here - it carries nothing more sensitive than a public key, unlike the
    // private key it was generated alongside, which never leaves the browser. Generating a CSR
    // also counts as "work has started" on the renewal, so a REQUESTED renewal is bumped to
    // IN_PROGRESS automatically.
    public AssetRenewalResponse attachCsr(Long renewalId, String csrPem) {
        AssetRenewal renewal = getEntity(renewalId);
        assertCanManage(getCertificateEntity(renewal.getAssetId()));
        if (!OPEN_STATUSES.contains(renewal.getStatus())) {
            throw new BadRequestException(
                    "Solo se puede asociar un CSR a una renovación abierta (REQUESTED o IN_PROGRESS), no " + renewal.getStatus());
        }
        csrService.extractSubjectPublicKeyInfo(csrPem); // validates the CSR is well-formed
        renewal.setCsrPem(csrPem);
        renewal.setCsrGeneratedAt(LocalDateTime.now());
        if (renewal.getStatus() == RenewalStatus.REQUESTED) {
            auditService.logFieldChange("AssetRenewal", renewalId, "status", renewal.getStatus(), RenewalStatus.IN_PROGRESS);
            renewal.setStatus(RenewalStatus.IN_PROGRESS);
        }
        renewal.setUpdatedBy(CurrentUser.username());
        auditService.logFieldChange("AssetRenewal", renewalId, "csrGeneratedAt", null, renewal.getCsrGeneratedAt());
        return toResponse(assetRenewalRepository.save(renewal));
    }

    // Completes a renewal by validating that the uploaded, CA-signed certificate was indeed
    // issued for the CSR stored on this renewal (same public key), then auto-creating the
    // replacement Certificate record from it - carrying over the environment/team/type/
    // application links of the certificate being replaced - and finishing through the same
    // complete() used by the manual "pick an existing certificate" path.
    public AssetRenewalResponse completeWithSignedCertificate(Long renewalId, MultipartFile signedCertificateFile) {
        AssetRenewal renewal = getEntity(renewalId);
        Certificate oldCert = getCertificateEntity(renewal.getAssetId());
        assertCanManage(oldCert);
        if (renewal.getCsrPem() == null) {
            throw new BadRequestException(
                    "Debe generar un CSR para esta renovación antes de cargar el certificado firmado.");
        }
        X509Certificate signedCert = certificateParsingService.readLeafCertificate(signedCertificateFile);
        if (!csrService.matchesPublicKey(renewal.getCsrPem(), signedCert.getPublicKey())) {
            throw new BadRequestException(
                    "El certificado cargado no corresponde a la llave pública del CSR generado para esta renovación.");
        }

        CertificateParseResponse parsed = certificateParsingService.toParseResponse(signedCert);
        CertificateResponse newCert = certificateService.create(buildReplacementRequest(oldCert, parsed));

        return complete(renewalId, newCert.id());
    }

    private CertificateRequest buildReplacementRequest(Certificate oldCert, CertificateParseResponse parsed) {
        List<ApplicationLinkRequest> applicationLinks = applicationAssetRepository
                .findByAssetTypeAndAssetId(AssetCategory.CERTIFICATE, oldCert.getId()).stream()
                .map(aa -> new ApplicationLinkRequest(aa.getApplication().getId(),
                        aa.getLocationType() == null ? null : aa.getLocationType().getId(), aa.getIsPrimary()))
                .toList();
        return new CertificateRequest(
                oldCert.getName(), oldCert.getAlias(),
                oldCert.getCertificateType() == null ? null : oldCert.getCertificateType().getId(),
                parsed.commonName(), parsed.subject(), parsed.issuer(), parsed.serialNumber(),
                parsed.algorithm(), parsed.keySize(), parsed.issueDate(), parsed.expirationDate(),
                oldCert.getEnvironment().getId(),
                oldCert.getTeam() == null ? null : oldCert.getTeam().getId(),
                oldCert.getNotes(), null, null,
                parsed.certificatePem(), oldCert.getIssuerCertificateId(), applicationLinks);
    }

    public AssetRenewalResponse complete(Long renewalId, Long newCertificateId) {
        AssetRenewal renewal = getEntity(renewalId);
        assertCanManage(getCertificateEntity(renewal.getAssetId()));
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

    private Certificate getCertificateEntity(Long certificateId) {
        return certificateRepository.findById(certificateId)
                .orElseThrow(() -> ResourceNotFoundException.of("Certificate", certificateId));
    }

    // Mirrors CertificateService/SecretService.assertCanModify(): ADMIN can manage any
    // renewal; anyone else can only request/progress/complete a renewal for a certificate
    // that belongs to their own team, or one with no team assigned. Without this, an
    // operator could work around the edit restriction entirely by driving another team's
    // certificate to REPLACED through the renewal workflow instead of a direct PUT.
    private void assertCanManage(Certificate cert) {
        if (CurrentUser.hasRole("ADMIN") || cert.getTeam() == null) {
            return;
        }
        Long myTeamId = userRepository.findByUsername(CurrentUser.username())
                .map(User::getTeam).map(Team::getId).orElse(null);
        if (!cert.getTeam().getId().equals(myTeamId)) {
            throw new ForbiddenException("No puede gestionar la renovación de un certificado de otro equipo responsable.");
        }
    }

    private AssetRenewalResponse toResponse(AssetRenewal r) {
        String assetName = certificateRepository.findById(r.getAssetId()).map(c -> c.getName()).orElse(null);
        String newAssetName = r.getNewAssetId() == null ? null :
                certificateRepository.findById(r.getNewAssetId()).map(c -> c.getName()).orElse(null);
        return new AssetRenewalResponse(r.getId(), r.getAssetType().name(), r.getAssetId(), assetName,
                r.getStatus(), r.getRequestedBy(), r.getRequestedAt(), r.getUpdatedBy(), r.getUpdatedAt(),
                r.getNewAssetId(), newAssetName, r.getCsrPem(), r.getCsrGeneratedAt(), r.getNotes());
    }
}
