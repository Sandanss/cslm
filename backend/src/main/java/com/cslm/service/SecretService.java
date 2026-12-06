package com.cslm.service;

import com.cslm.audit.AuditService;
import com.cslm.domain.*;
import com.cslm.dto.CommonDtos.ApplicationLinkRequest;
import com.cslm.dto.CommonDtos.ApplicationSummary;
import com.cslm.dto.SecretDtos.SecretRequest;
import com.cslm.dto.SecretDtos.SecretResponse;
import com.cslm.exception.ForbiddenException;
import com.cslm.exception.ResourceNotFoundException;
import com.cslm.repository.*;
import com.cslm.security.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional
public class SecretService {

    private final SecretRepository secretRepository;
    private final AssetTypeRepository assetTypeRepository;
    private final EnvironmentRepository environmentRepository;
    private final TeamRepository teamRepository;
    private final ApplicationRepository applicationRepository;
    private final ApplicationAssetRepository applicationAssetRepository;
    private final LocationTypeRepository locationTypeRepository;
    private final UserRepository userRepository;
    private final SemaphoreService semaphoreService;
    private final AuditService auditService;

    public Page<SecretResponse> search(Long environmentId, Boolean production, String status, Long typeId,
                                        Long applicationId, Long teamId, String search, Pageable pageable) {
        return secretRepository.search(environmentId, production, status, typeId, applicationId, teamId, search, pageable)
                .map(this::toResponse);
    }

    public SecretResponse findById(Long id) {
        return toResponse(getEntity(id));
    }

    public SecretResponse create(SecretRequest request) {
        Secret secret = new Secret();
        applyRequest(secret, request);
        secret = secretRepository.save(secret);
        auditService.logCreate("Secret", secret.getId());
        syncApplicationLinks(secret.getId(), request.applicationLinks());
        return toResponse(getEntity(secret.getId()));
    }

    public SecretResponse update(Long id, SecretRequest request) {
        Secret secret = getEntity(id);
        assertCanModify(secret.getTeam());
        auditService.logFieldChange("Secret", id, "expirationDate", secret.getExpirationDate(), request.expirationDate());
        auditService.logFieldChange("Secret", id, "status", secret.getStatus(), request.status());
        applyRequest(secret, request);
        secret = secretRepository.save(secret);
        if (request.applicationLinks() != null) {
            syncApplicationLinks(secret.getId(), request.applicationLinks());
        }
        return toResponse(getEntity(secret.getId()));
    }

    public void delete(Long id) {
        Secret secret = getEntity(id);
        applicationAssetRepository.deleteByAssetTypeAndAssetId(AssetCategory.SECRET, id);
        secretRepository.delete(secret);
        auditService.logDelete("Secret", id);
    }

    Secret getEntity(Long id) {
        return secretRepository.findById(id).orElseThrow(() -> ResourceNotFoundException.of("Secret", id));
    }

    // ADMIN can always edit. Anyone else can only edit a secret that belongs to their own
    // team, or one with no team assigned at all (nobody's, so no conflict). Creating a
    // secret is unrestricted - a team can still be assigned freely on create() - this only
    // protects an EXISTING secret from being edited by someone outside its team.
    private void assertCanModify(Team secretTeam) {
        if (CurrentUser.hasRole("ADMIN") || secretTeam == null) {
            return;
        }
        Long myTeamId = userRepository.findByUsername(CurrentUser.username())
                .map(User::getTeam).map(Team::getId).orElse(null);
        if (!secretTeam.getId().equals(myTeamId)) {
            throw new ForbiddenException("No puede modificar un secreto de otro equipo responsable.");
        }
    }

    private void applyRequest(Secret secret, SecretRequest request) {
        secret.setName(request.name());
        secret.setSecretType(request.secretTypeId() == null ? null :
                assetTypeRepository.findById(request.secretTypeId())
                        .orElseThrow(() -> ResourceNotFoundException.of("AssetType", request.secretTypeId())));
        secret.setDescription(request.description());
        secret.setStorageSystem(request.storageSystem());
        secret.setSecretReference(request.secretReference());
        secret.setEnvironment(environmentRepository.findById(request.environmentId())
                .orElseThrow(() -> ResourceNotFoundException.of("Environment", request.environmentId())));
        secret.setTeam(request.teamId() == null ? null :
                teamRepository.findById(request.teamId()).orElseThrow(() -> ResourceNotFoundException.of("Team", request.teamId())));
        secret.setExpirationDate(request.expirationDate());
        secret.setNotes(request.notes());
        if (request.status() != null) {
            secret.setStatus(request.status());
        } else if (secret.getStatus() == null) {
            secret.setStatus("ACTIVE");
        }
    }

    private void syncApplicationLinks(Long secretId, List<ApplicationLinkRequest> applicationLinks) {
        if (applicationLinks == null) {
            return;
        }
        applicationAssetRepository.deleteByAssetTypeAndAssetId(AssetCategory.SECRET, secretId);
        applicationAssetRepository.flush();
        for (ApplicationLinkRequest linkReq : applicationLinks) {
            var app = applicationRepository.findById(linkReq.applicationId())
                    .orElseThrow(() -> ResourceNotFoundException.of("Application", linkReq.applicationId()));
            var locationType = linkReq.locationTypeId() == null ? null :
                    locationTypeRepository.findById(linkReq.locationTypeId())
                            .orElseThrow(() -> ResourceNotFoundException.of("LocationType", linkReq.locationTypeId()));
            applicationAssetRepository.save(ApplicationAsset.builder()
                    .application(app).assetType(AssetCategory.SECRET).assetId(secretId)
                    .locationType(locationType)
                    .isPrimary(linkReq.isPrimary() == null || linkReq.isPrimary())
                    .build());
        }
    }

    private SecretResponse toResponse(Secret s) {
        List<ApplicationSummary> applications = applicationAssetRepository
                .findByAssetTypeAndAssetId(AssetCategory.SECRET, s.getId()).stream()
                .map(aa -> new ApplicationSummary(aa.getApplication().getId(), aa.getApplication().getName(), aa.getApplication().getCode(),
                        aa.getLocationType() == null ? null : aa.getLocationType().getId(),
                        aa.getLocationType() == null ? null : aa.getLocationType().getName(),
                        aa.getIsPrimary()))
                .toList();

        return new SecretResponse(
                s.getId(), s.getName(),
                s.getSecretType() == null ? null : s.getSecretType().getId(),
                s.getSecretType() == null ? null : s.getSecretType().getName(),
                s.getDescription(), s.getStorageSystem(), s.getSecretReference(),
                s.getEnvironment().getId(), s.getEnvironment().getName(),
                s.getTeam() == null ? null : s.getTeam().getId(),
                s.getTeam() == null ? null : s.getTeam().getName(),
                s.getExpirationDate(), semaphoreService.daysRemaining(s.getExpirationDate()),
                semaphoreService.statusFor(s.getExpirationDate()).name(),
                s.getStatus(), s.getNotes(), applications, s.getCreatedAt(), s.getUpdatedAt());
    }
}
