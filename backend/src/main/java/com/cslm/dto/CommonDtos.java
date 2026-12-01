package com.cslm.dto;

import jakarta.validation.constraints.NotNull;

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
}
