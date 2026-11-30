package com.cslm.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public class SecretDtos {

    public record SecretResponse(
            Long id, String name,
            String appServiceName, String clientId, String secret,
            Long environmentId, String environmentName,
            LocalDate expirationDate, Long daysRemaining, String semaphoreStatus,
            String changeReference, String notes,
            List<CommonDtos.ApplicationSummary> applications,
            List<CommonDtos.DeploymentSummary> deployments,
            LocalDateTime createdAt, LocalDateTime updatedAt
    ) {}

    public record SecretRequest(
            @NotBlank String name,
            String appServiceName, String clientId, String secret,
            @NotNull Long environmentId,
            LocalDate expirationDate, String changeReference, String notes,
            List<Long> applicationIds
    ) {}
}
