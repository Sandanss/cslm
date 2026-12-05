package com.cslm.dto;

import com.cslm.domain.RenewalStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDateTime;

public class AssetRenewalDtos {

    public record RenewalRequest(String notes) {}

    public record RenewalStatusUpdateRequest(@NotNull RenewalStatus status, String notes) {}

    public record RenewalCompleteRequest(@NotNull Long newCertificateId) {}

    public record AttachCsrRequest(@NotBlank String csrPem) {}

    public record AssetRenewalResponse(
            Long id, String assetType, Long assetId, String assetName,
            RenewalStatus status,
            String requestedBy, LocalDateTime requestedAt,
            String updatedBy, LocalDateTime updatedAt,
            Long newAssetId, String newAssetName,
            String csrPem, LocalDateTime csrGeneratedAt,
            String notes
    ) {}
}
