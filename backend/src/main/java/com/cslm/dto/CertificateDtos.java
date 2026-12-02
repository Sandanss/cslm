package com.cslm.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public class CertificateDtos {

    public record CertificateResponse(
            Long id, String name, String alias,
            Long certificateTypeId, String certificateTypeName,
            String commonName, String subject, String issuer, String serialNumber,
            String algorithm, Integer keySize,
            LocalDate issueDate, LocalDate expirationDate,
            Long daysRemaining, String semaphoreStatus,
            Long environmentId, String environmentName,
            Long teamId, String teamName,
            String notes, String status, String lastChangeReference,
            boolean certificateFilePresent,
            List<CommonDtos.ApplicationSummary> applications,
            // The certificate that issued this one (its intermediate/root CA), when that CA is
            // itself tracked in CSLM - null if unset or if it was only ever recorded as free text
            // in `issuer`.
            CommonDtos.CertificateChainSummary issuerCertificate,
            // Certificates issued BY this one, when it is itself a CA - lets you see what breaks
            // if this intermediate/root expires.
            List<CommonDtos.CertificateChainSummary> issuedCertificates,
            LocalDateTime createdAt, LocalDateTime updatedAt
    ) {}

    public record CertificateRequest(
            @NotBlank String name, String alias,
            Long certificateTypeId,
            String commonName, String subject, String issuer, String serialNumber,
            String algorithm, Integer keySize,
            LocalDate issueDate,
            @NotNull LocalDate expirationDate,
            @NotNull Long environmentId,
            Long teamId, String notes, String status,
            String lastChangeReference,
            // PEM content of the uploaded certificate file; null/omitted means "keep whatever is stored".
            String certificatePem,
            // Another certificate already in CSLM that issued this one (its intermediate/root CA).
            Long issuerCertificateId,
            List<CommonDtos.ApplicationLinkRequest> applicationLinks
    ) {}

    // Metadata extracted by reading an uploaded X.509 certificate file (PEM/DER/CRT/CER).
    public record CertificateParseResponse(
            String commonName, String subject, String issuer, String serialNumber,
            String algorithm, Integer keySize,
            LocalDate issueDate, LocalDate expirationDate,
            String suggestedName,
            // Normalized PEM content of the uploaded certificate, to be stored via create/update.
            String certificatePem
    ) {}

    // Downloadable public certificate content.
    public record CertificateFileResponse(String fileName, String pem) {}
}
