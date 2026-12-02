package com.cslm.dto;

import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;

public class CommonDtos {

    // Application this certificate/secret is linked to, together with where it is
    // located inside that application (e.g. Kubernetes, F5, API Gateway).
    public record ApplicationSummary(
            Long id, String name, String code,
            Long locationTypeId, String locationTypeName, Boolean isPrimary
    ) {}

    public record ApplicationLinkRequest(
            @NotNull Long applicationId,
            Long locationTypeId,
            Boolean isPrimary
    ) {}

    // Another certificate in the same chain of trust (issuer or issued), with its own
    // expiration/semaphore so an about-to-expire intermediate is visible even when the
    // certificate being viewed is perfectly healthy.
    public record CertificateChainSummary(
            Long id, String name, LocalDate expirationDate, Long daysRemaining, String semaphoreStatus
    ) {}
}
