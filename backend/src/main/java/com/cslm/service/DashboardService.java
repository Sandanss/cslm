package com.cslm.service;

import com.cslm.domain.AssetCategory;
import com.cslm.domain.Certificate;
import com.cslm.domain.Secret;
import com.cslm.domain.SemaphoreStatus;
import com.cslm.dto.DashboardDtos.DashboardSummaryResponse;
import com.cslm.dto.DashboardDtos.ExpiringAssetResponse;
import com.cslm.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DashboardService {

    private final CertificateRepository certificateRepository;
    private final SecretRepository secretRepository;
    private final ApplicationRepository applicationRepository;
    private final EnvironmentRepository environmentRepository;
    private final ApplicationAssetRepository applicationAssetRepository;
    private final SemaphoreService semaphoreService;

    // teamId, when present, scopes every certificate/secret figure below to that team only -
    // used to default an OPERATOR/VIEWER's dashboard to "my team" (see CurrentUser/the
    // frontend toggle). Applications and environments are organization-wide reference data,
    // not owned by a team, so their totals are never scoped.
    public DashboardSummaryResponse summary(Long teamId) {
        LocalDate today = LocalDate.now();
        LocalDate horizon = today.plusDays(semaphoreService.yellowMaxDays());

        long certExpiringSoon = teamId == null
                ? certificateRepository.countByExpirationDateBetweenAndStatusNot(today, horizon, "REPLACED")
                : certificateRepository.countByExpirationDateBetweenAndStatusNotAndTeamId(today, horizon, "REPLACED", teamId);
        long secretExpiringSoon = teamId == null
                ? secretRepository.countByExpirationDateBetween(today, horizon)
                : secretRepository.countByExpirationDateBetweenAndTeamId(today, horizon, teamId);
        long certExpired = teamId == null
                ? certificateRepository.countByExpirationDateLessThanAndStatusNot(today, "REPLACED")
                : certificateRepository.countByExpirationDateLessThanAndStatusNotAndTeamId(today, "REPLACED", teamId);
        long secretExpired = teamId == null
                ? secretRepository.countByExpirationDateLessThan(today)
                : secretRepository.countByExpirationDateLessThanAndTeamId(today, teamId);

        Map<SemaphoreStatus, Long> counts = new EnumMap<>(SemaphoreStatus.class);
        for (SemaphoreStatus s : SemaphoreStatus.values()) {
            counts.put(s, 0L);
        }
        List<Certificate> certificates = teamId == null ? certificateRepository.findAll() : certificateRepository.findByTeamId(teamId);
        for (Certificate c : certificates) {
            if ("REPLACED".equals(c.getStatus())) {
                continue; // already renewed - don't clutter the semaphore summary
            }
            counts.merge(semaphoreService.statusFor(c.getExpirationDate()), 1L, Long::sum);
        }
        List<Secret> secrets = teamId == null ? secretRepository.findAll() : secretRepository.findByTeamId(teamId);
        for (Secret s : secrets) {
            counts.merge(semaphoreService.statusFor(s.getExpirationDate()), 1L, Long::sum);
        }
        Map<String, Long> semaphoreCounts = counts.entrySet().stream()
                .collect(Collectors.toMap(e -> e.getKey().name(), Map.Entry::getValue));

        long totalCertificates = teamId == null ? certificateRepository.count() : certificateRepository.countByTeamId(teamId);
        long totalSecrets = teamId == null ? secretRepository.count() : secretRepository.countByTeamId(teamId);

        return new DashboardSummaryResponse(
                totalCertificates, totalSecrets,
                applicationRepository.count(), environmentRepository.count(),
                certExpiringSoon, secretExpiringSoon, certExpired, secretExpired,
                semaphoreCounts
        );
    }

    public List<ExpiringAssetResponse> expiring(Integer withinDays, Long teamId) {
        LocalDate today = LocalDate.now();
        long horizonDays = withinDays != null ? withinDays : semaphoreService.yellowMaxDays();
        LocalDate horizon = today.plusDays(horizonDays);
        LocalDate floor = today.minusYears(50);

        List<ExpiringAssetResponse> result = new ArrayList<>();

        List<Certificate> certificates = teamId == null
                ? certificateRepository.findByExpirationDateBetweenAndStatusNot(floor, horizon, "REPLACED")
                : certificateRepository.findByExpirationDateBetweenAndStatusNotAndTeamId(floor, horizon, "REPLACED", teamId);
        for (Certificate c : certificates) {
            result.add(toExpiringAsset(AssetCategory.CERTIFICATE, c.getId(), c.getName(), c.getEnvironment().getName(),
                    c.getTeam() == null ? null : c.getTeam().getName(), c.getExpirationDate()));
        }
        List<Secret> secrets = teamId == null
                ? secretRepository.findByExpirationDateBetween(floor, horizon)
                : secretRepository.findByExpirationDateBetweenAndTeamId(floor, horizon, teamId);
        for (Secret s : secrets) {
            result.add(toExpiringAsset(AssetCategory.SECRET, s.getId(), s.getName(), s.getEnvironment().getName(),
                    s.getTeam() == null ? null : s.getTeam().getName(), s.getExpirationDate()));
        }
        return result.stream()
                .sorted((a, b) -> a.daysRemaining().compareTo(b.daysRemaining()))
                .toList();
    }

    private ExpiringAssetResponse toExpiringAsset(AssetCategory type, Long id, String name, String environmentName,
                                                   String teamName, LocalDate expirationDate) {
        String applicationNames = applicationAssetRepository.findByAssetTypeAndAssetId(type, id).stream()
                .map(aa -> aa.getApplication().getName())
                .distinct()
                .collect(Collectors.joining(", "));
        return new ExpiringAssetResponse(type.name(), id, name, applicationNames, environmentName, teamName,
                expirationDate, semaphoreService.daysRemaining(expirationDate), semaphoreService.statusFor(expirationDate).name());
    }
}
