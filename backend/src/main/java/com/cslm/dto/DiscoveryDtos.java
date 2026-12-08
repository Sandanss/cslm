package com.cslm.dto;

import com.cslm.domain.ScanMode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** DTOs for network certificate discovery (/api/discovery). */
public final class DiscoveryDtos {
    private DiscoveryDtos() {
    }

    public record ScanTargetRequest(
            @NotBlank @Size(max = 150) String name,
            // One host / IP / IPv4 CIDR per line (commas also accepted).
            @NotBlank @Size(max = 4000) String hosts,
            // Comma separated; defaults to 443 when blank.
            @Size(max = 500) String ports,
            @NotNull ScanMode mode,
            Long environmentId,
            Long teamId,
            Long applicationId,
            Long locationTypeId,
            Boolean enabled
    ) {}

    public record ScanTargetResponse(
            Long id, String name, String hosts, String ports, String mode,
            Long environmentId, String environmentName,
            Long teamId, String teamName,
            Long applicationId, String applicationName,
            Long locationTypeId, String locationTypeName,
            boolean enabled,
            // How many host:port combinations one scan of this target probes.
            int endpointCount,
            String createdBy, LocalDateTime createdAt, LocalDateTime updatedAt,
            ScanRunResponse lastRun
    ) {}

    public record ScanRunResponse(
            Long id, Long targetId, String targetName, String status, String triggeredBy,
            LocalDateTime startedAt, LocalDateTime finishedAt,
            int endpointsTotal, int endpointsScanned, int endpointsTls,
            int foundRegistered, int foundPending, int foundKnown, int foundIgnored,
            int errorsCount, String errorSummary
    ) {}

    public record DiscoveredCertificateResponse(
            Long id, Long targetId, String targetName, String status,
            String commonName, String subject, String issuer, String serialNumber, String subjectAltNames,
            LocalDate notBefore, LocalDate notAfter, long daysRemaining, String semaphoreStatus,
            String algorithm, Integer keySize,
            // "host:port" where this certificate was seen.
            List<String> endpoints,
            // Inventory certificate it was registered as / matched to.
            Long certificateId,
            LocalDateTime firstSeenAt, LocalDateTime lastSeenAt,
            String decidedBy, LocalDateTime decidedAt, String ignoreReason
    ) {}

    public record ApproveRequest(
            @NotEmpty List<Long> ids,
            @NotNull Long environmentId,
            Long teamId,
            Long applicationId,
            Long locationTypeId
    ) {}

    public record IgnoreRequest(
            @NotEmpty List<Long> ids,
            @Size(max = 500) String reason
    ) {}

    public record BulkDecisionResult(
            int processed,
            int registered,
            // Already in the inventory (same serial_number + issuer) - linked, not duplicated.
            int known,
            int ignored,
            List<String> errors
    ) {}
}
