package com.cslm.service;

import com.cslm.domain.*;
import com.cslm.dto.NotificationDtos.NotificationHistoryResponse;
import com.cslm.dto.NotificationDtos.TestNotificationRequest;
import com.cslm.exception.ResourceNotFoundException;
import com.cslm.repository.ApplicationAssetRepository;
import com.cslm.repository.AssetDeploymentRepository;
import com.cslm.repository.CertificateRepository;
import com.cslm.repository.NotificationHistoryRepository;
import com.cslm.repository.SecretRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional
public class NotificationHistoryService {

    private final NotificationHistoryRepository notificationHistoryRepository;
    private final CertificateRepository certificateRepository;
    private final SecretRepository secretRepository;
    private final ApplicationAssetRepository applicationAssetRepository;
    private final AssetDeploymentRepository assetDeploymentRepository;
    private final NotificationService notificationService;

    public Page<NotificationHistoryResponse> findAll(Pageable pageable) {
        return notificationHistoryRepository.findAllByOrderBySentAtDesc(pageable).map(this::toResponse);
    }

    public NotificationHistoryResponse sendTest(TestNotificationRequest request) {
        AssetCategory type = AssetCategory.valueOf(request.assetType().toUpperCase());
        NotificationHistory history;
        if (type == AssetCategory.CERTIFICATE) {
            Certificate cert = certificateRepository.findById(request.assetId())
                    .orElseThrow(() -> ResourceNotFoundException.of("Certificate", request.assetId()));
            history = notificationService.sendExpirationNotification(type, cert.getId(), cert.getName(),
                    applicationNames(type, cert.getId()), cert.getEnvironment().getName(), cert.getOwner(),
                    cert.getTeam(), cert.getContactEmail(), cert.getExpirationDate(),
                    locationSummary(type, cert.getId()), null).get(0);
        } else {
            Secret secret = secretRepository.findById(request.assetId())
                    .orElseThrow(() -> ResourceNotFoundException.of("Secret", request.assetId()));
            Application owningApp = primaryApplication(type, secret.getId());
            history = notificationService.sendExpirationNotification(type, secret.getId(), secret.getName(),
                    applicationNames(type, secret.getId()), secret.getEnvironment().getName(),
                    owningApp == null ? null : owningApp.getOwner(),
                    owningApp == null ? null : owningApp.getTeam(),
                    owningApp == null ? null : owningApp.getOwnerEmail(),
                    secret.getExpirationDate(),
                    locationSummary(type, secret.getId()), null).get(0);
        }
        return toResponse(history);
    }

    private Application primaryApplication(AssetCategory assetType, Long assetId) {
        List<ApplicationAsset> links = applicationAssetRepository.findByAssetTypeAndAssetId(assetType, assetId);
        return links.stream().filter(ApplicationAsset::getIsPrimary).map(ApplicationAsset::getApplication).findFirst()
                .orElseGet(() -> links.stream().map(ApplicationAsset::getApplication).findFirst().orElse(null));
    }

    private String applicationNames(AssetCategory type, Long assetId) {
        return applicationAssetRepository.findByAssetTypeAndAssetId(type, assetId).stream()
                .map(aa -> aa.getApplication().getName()).distinct().collect(Collectors.joining(", "));
    }

    private String locationSummary(AssetCategory type, Long assetId) {
        return assetDeploymentRepository.findByAssetTypeAndAssetId(type, assetId).stream()
                .map(d -> d.getDeploymentLocation().getName())
                .distinct()
                .collect(Collectors.joining(", "));
    }

    private NotificationHistoryResponse toResponse(NotificationHistory h) {
        String assetName = h.getAssetType() == AssetCategory.CERTIFICATE
                ? certificateRepository.findById(h.getAssetId()).map(Certificate::getName).orElse("(deleted)")
                : secretRepository.findById(h.getAssetId()).map(Secret::getName).orElse("(deleted)");
        return new NotificationHistoryResponse(h.getId(), h.getAssetType().name(), h.getAssetId(), assetName,
                h.getRule() == null ? null : h.getRule().getId(), h.getRule() == null ? "Manual test" : h.getRule().getName(),
                h.getRecipient(), h.getSubject(), h.getStatus(), h.getErrorMessage(), h.getSentAt());
    }
}
