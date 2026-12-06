package com.cslm.service;

import com.cslm.audit.AuditService;
import com.cslm.domain.*;
import com.cslm.dto.CertificateDtos.CertificateFileResponse;
import com.cslm.dto.CertificateDtos.CertificateRequest;
import com.cslm.dto.CertificateDtos.CertificateResponse;
import com.cslm.dto.CommonDtos.ApplicationLinkRequest;
import com.cslm.dto.CommonDtos.ApplicationSummary;
import com.cslm.dto.CommonDtos.CertificateChainSummary;
import com.cslm.exception.BadRequestException;
import com.cslm.exception.ForbiddenException;
import com.cslm.exception.ResourceNotFoundException;
import com.cslm.repository.*;
import com.cslm.security.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Transactional
public class CertificateService {

    // The lifecycle status is a manual, operator-set fact ("was this certificate revoked?"),
    // independent of the expiration-date-driven semaphore. REPLACED is a third value but is
    // deliberately not in this set - it's never settable through the regular edit form, only
    // reachable by completing a renewal (see markReplaced() / AssetRenewalService.complete()),
    // so a REPLACED certificate always has a renewal record explaining why.
    private static final Set<String> VALID_STATUSES = Set.of("ACTIVE", "REVOKED");

    private final CertificateRepository certificateRepository;
    private final AssetTypeRepository assetTypeRepository;
    private final EnvironmentRepository environmentRepository;
    private final TeamRepository teamRepository;
    private final ApplicationRepository applicationRepository;
    private final ApplicationAssetRepository applicationAssetRepository;
    private final LocationTypeRepository locationTypeRepository;
    private final UserRepository userRepository;
    private final SemaphoreService semaphoreService;
    private final AuditService auditService;

    public Page<CertificateResponse> search(Long environmentId, Boolean production, String status, Long typeId,
                                             Long applicationId, Long teamId, String search, Pageable pageable) {
        return certificateRepository.search(environmentId, production, status, typeId, applicationId, teamId, search, pageable)
                .map(this::toResponse);
    }

    public CertificateResponse findById(Long id) {
        return toResponse(getEntity(id));
    }

    public CertificateResponse create(CertificateRequest request) {
        Certificate cert = new Certificate();
        applyRequest(cert, request);
        cert = certificateRepository.save(cert);
        auditService.logCreate("Certificate", cert.getId());
        syncApplicationLinks(cert.getId(), request.applicationLinks());
        return toResponse(getEntity(cert.getId()));
    }

    public CertificateResponse update(Long id, CertificateRequest request) {
        Certificate cert = getEntity(id);
        assertCanModify(cert.getTeam());
        auditService.logFieldChange("Certificate", id, "expirationDate", cert.getExpirationDate(), request.expirationDate());
        auditService.logFieldChange("Certificate", id, "status", cert.getStatus(), request.status());
        auditService.logFieldChange("Certificate", id, "lastChangeReference", cert.getLastChangeReference(), request.lastChangeReference());
        auditService.logFieldChange("Certificate", id, "issuerCertificateId", cert.getIssuerCertificateId(), request.issuerCertificateId());
        applyRequest(cert, request);
        cert = certificateRepository.save(cert);
        if (request.applicationLinks() != null) {
            syncApplicationLinks(cert.getId(), request.applicationLinks());
        }
        return toResponse(getEntity(cert.getId()));
    }

    // Called only from AssetRenewalService.complete() once a renewal is done - see the note
    // on VALID_STATUSES above for why this bypasses the normal status validation in update().
    public void markReplaced(Long id) {
        Certificate cert = getEntity(id);
        auditService.logFieldChange("Certificate", id, "status", cert.getStatus(), "REPLACED");
        cert.setStatus("REPLACED");
        certificateRepository.save(cert);
    }

    public void delete(Long id) {
        Certificate cert = getEntity(id);
        applicationAssetRepository.deleteByAssetTypeAndAssetId(AssetCategory.CERTIFICATE, id);
        certificateRepository.delete(cert);
        auditService.logDelete("Certificate", id);
    }

    Certificate getEntity(Long id) {
        return certificateRepository.findById(id).orElseThrow(() -> ResourceNotFoundException.of("Certificate", id));
    }

    // ADMIN can always edit. Anyone else can only edit a certificate that belongs to their
    // own team, or one with no team assigned at all (nobody's, so no conflict). Creating a
    // certificate is unrestricted - a team can still be assigned freely on create() - this
    // only protects an EXISTING certificate from being edited by someone outside its team.
    private void assertCanModify(Team certTeam) {
        if (CurrentUser.hasRole("ADMIN") || certTeam == null) {
            return;
        }
        Long myTeamId = userRepository.findByUsername(CurrentUser.username())
                .map(User::getTeam).map(Team::getId).orElse(null);
        if (!certTeam.getId().equals(myTeamId)) {
            throw new ForbiddenException("No puede modificar un certificado de otro equipo responsable.");
        }
    }

    public CertificateFileResponse getFile(Long id) {
        Certificate cert = getEntity(id);
        if (cert.getCertificatePem() == null) {
            throw new BadRequestException("Este certificado no tiene un archivo cargado.");
        }
        String safeName = (cert.getAlias() != null ? cert.getAlias() : cert.getName())
                .replaceAll("[^a-zA-Z0-9._-]", "_");
        return new CertificateFileResponse(safeName + ".crt", cert.getCertificatePem());
    }

    private void applyRequest(Certificate cert, CertificateRequest request) {
        cert.setName(request.name());
        cert.setAlias(request.alias());
        cert.setCertificateType(request.certificateTypeId() == null ? null :
                assetTypeRepository.findById(request.certificateTypeId())
                        .orElseThrow(() -> ResourceNotFoundException.of("AssetType", request.certificateTypeId())));
        cert.setCommonName(request.commonName());
        cert.setSubject(request.subject());
        cert.setIssuer(request.issuer());
        assertNotDuplicate(cert.getId(), request.serialNumber(), request.issuer());
        cert.setSerialNumber(request.serialNumber());
        cert.setAlgorithm(request.algorithm());
        cert.setKeySize(request.keySize());
        cert.setIssueDate(request.issueDate());
        cert.setExpirationDate(request.expirationDate());
        cert.setEnvironment(environmentRepository.findById(request.environmentId())
                .orElseThrow(() -> ResourceNotFoundException.of("Environment", request.environmentId())));
        cert.setTeam(request.teamId() == null ? null :
                teamRepository.findById(request.teamId()).orElseThrow(() -> ResourceNotFoundException.of("Team", request.teamId())));
        cert.setNotes(request.notes());
        cert.setLastChangeReference(request.lastChangeReference());
        cert.setIssuerCertificateId(validateIssuer(cert, request.issuerCertificateId()));
        if (request.certificatePem() != null) {
            cert.setCertificatePem(request.certificatePem());
        }
        if (request.status() != null) {
            if (!VALID_STATUSES.contains(request.status())) {
                throw new BadRequestException("Invalid status '" + request.status() + "'. Valid values: " + VALID_STATUSES);
            }
            cert.setStatus(request.status());
        } else if (cert.getStatus() == null) {
            cert.setStatus("ACTIVE");
        }
    }

    // Two certificates are the same physical certificate when they share both serial_number
    // and issuer - that pair is unique to one CA-issued certificate. Mirrored by the DB
    // constraint uq_certificates_serial_issuer (defense-in-depth) and by
    // CertificateBulkImportService for the bulk-import path; checked here too for a
    // friendlier error than a raw constraint-violation exception.
    private void assertNotDuplicate(Long currentId, String serialNumber, String issuer) {
        if (serialNumber == null || serialNumber.isBlank() || issuer == null || issuer.isBlank()) {
            return; // can't tell without both
        }
        boolean duplicate = certificateRepository
                .findBySerialNumberIgnoreCaseAndIssuerIgnoreCase(serialNumber, issuer).stream()
                .anyMatch(c -> currentId == null || !c.getId().equals(currentId));
        if (duplicate) {
            throw new BadRequestException("Ya existe un certificado registrado con el mismo serial_number ('" +
                    serialNumber + "') e issuer ('" + issuer + "').");
        }
    }

    // Resolves and validates the issuer certificate reference: it must exist, a certificate can't
    // be its own issuer, and it can't create a cycle up the chain (A issued by B issued by A...).
    private Long validateIssuer(Certificate cert, Long issuerCertificateId) {
        if (issuerCertificateId == null) {
            return null;
        }
        if (issuerCertificateId.equals(cert.getId())) {
            throw new BadRequestException("A certificate cannot be its own issuer");
        }
        if (!certificateRepository.existsById(issuerCertificateId)) {
            throw ResourceNotFoundException.of("Certificate", issuerCertificateId);
        }
        if (cert.getId() != null) {
            Set<Long> seen = new HashSet<>();
            Long current = issuerCertificateId;
            while (current != null) {
                if (current.equals(cert.getId())) {
                    throw new BadRequestException("This issuer would create a circular certificate chain");
                }
                if (!seen.add(current)) {
                    break; // pre-existing cycle elsewhere in the data; stop walking rather than loop forever
                }
                current = certificateRepository.findById(current).map(Certificate::getIssuerCertificateId).orElse(null);
            }
        }
        return issuerCertificateId;
    }

    private void syncApplicationLinks(Long certificateId, List<ApplicationLinkRequest> applicationLinks) {
        if (applicationLinks == null) {
            return;
        }
        applicationAssetRepository.deleteByAssetTypeAndAssetId(AssetCategory.CERTIFICATE, certificateId);
        applicationAssetRepository.flush();
        for (ApplicationLinkRequest linkReq : applicationLinks) {
            var app = applicationRepository.findById(linkReq.applicationId())
                    .orElseThrow(() -> ResourceNotFoundException.of("Application", linkReq.applicationId()));
            var locationType = linkReq.locationTypeId() == null ? null :
                    locationTypeRepository.findById(linkReq.locationTypeId())
                            .orElseThrow(() -> ResourceNotFoundException.of("LocationType", linkReq.locationTypeId()));
            applicationAssetRepository.save(ApplicationAsset.builder()
                    .application(app).assetType(AssetCategory.CERTIFICATE).assetId(certificateId)
                    .locationType(locationType)
                    .isPrimary(linkReq.isPrimary() == null || linkReq.isPrimary())
                    .build());
        }
    }

    private CertificateResponse toResponse(Certificate c) {
        List<ApplicationSummary> applications = applicationAssetRepository
                .findByAssetTypeAndAssetId(AssetCategory.CERTIFICATE, c.getId()).stream()
                .map(aa -> new ApplicationSummary(aa.getApplication().getId(), aa.getApplication().getName(), aa.getApplication().getCode(),
                        aa.getLocationType() == null ? null : aa.getLocationType().getId(),
                        aa.getLocationType() == null ? null : aa.getLocationType().getName(),
                        aa.getIsPrimary()))
                .toList();

        CertificateChainSummary issuerCertificate = c.getIssuerCertificateId() == null ? null :
                certificateRepository.findById(c.getIssuerCertificateId()).map(this::toChainSummary).orElse(null);

        List<CertificateChainSummary> issuedCertificates = certificateRepository
                .findByIssuerCertificateId(c.getId()).stream()
                .map(this::toChainSummary)
                .toList();

        return new CertificateResponse(
                c.getId(), c.getName(), c.getAlias(),
                c.getCertificateType() == null ? null : c.getCertificateType().getId(),
                c.getCertificateType() == null ? null : c.getCertificateType().getName(),
                c.getCommonName(), c.getSubject(), c.getIssuer(), c.getSerialNumber(),
                c.getAlgorithm(), c.getKeySize(), c.getIssueDate(), c.getExpirationDate(),
                semaphoreService.daysRemaining(c.getExpirationDate()),
                semaphoreService.statusFor(c.getExpirationDate()).name(),
                c.getEnvironment().getId(), c.getEnvironment().getName(),
                c.getTeam() == null ? null : c.getTeam().getId(),
                c.getTeam() == null ? null : c.getTeam().getName(),
                c.getNotes(), c.getStatus(), c.getLastChangeReference(),
                c.getCertificatePem() != null,
                applications, issuerCertificate, issuedCertificates, c.getCreatedAt(), c.getUpdatedAt());
    }

    private CertificateChainSummary toChainSummary(Certificate c) {
        return new CertificateChainSummary(c.getId(), c.getName(), c.getExpirationDate(),
                semaphoreService.daysRemaining(c.getExpirationDate()),
                semaphoreService.statusFor(c.getExpirationDate()).name());
    }
}
