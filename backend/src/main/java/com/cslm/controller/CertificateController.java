package com.cslm.controller;

import com.cslm.dto.AssetRenewalDtos.AssetRenewalResponse;
import com.cslm.dto.AssetRenewalDtos.RenewalRequest;
import com.cslm.dto.BulkImportDtos.BulkImportResult;
import com.cslm.dto.CertificateDtos.CertificateFileResponse;
import com.cslm.dto.CertificateDtos.CertificateParseResponse;
import com.cslm.dto.CertificateDtos.CertificateRequest;
import com.cslm.dto.CertificateDtos.CertificateResponse;
import com.cslm.dto.CommonDtos.ApplicationSummary;
import com.cslm.dto.GraphDtos.GraphResponse;
import com.cslm.export.CsvExporter;
import com.cslm.service.AssetRenewalService;
import com.cslm.service.CertificateBulkImportService;
import com.cslm.service.CertificateParsingService;
import com.cslm.service.CertificateService;
import com.cslm.service.GraphService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;

import static com.cslm.export.CsvExporter.cell;

@RestController
@RequestMapping("/api/certificates")
@RequiredArgsConstructor
public class CertificateController {

    private final CertificateService certificateService;
    private final GraphService graphService;
    private final CertificateParsingService certificateParsingService;
    private final AssetRenewalService assetRenewalService;
    private final CertificateBulkImportService certificateBulkImportService;

    @GetMapping
    public Page<CertificateResponse> search(
            @RequestParam(required = false) Long environmentId,
            @RequestParam(required = false) Boolean production,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Long typeId,
            @RequestParam(required = false) Long applicationId,
            @RequestParam(required = false) Long teamId,
            @RequestParam(required = false) String search,
            Pageable pageable) {
        return certificateService.search(environmentId, production, status, typeId, applicationId, teamId, search, pageable);
    }

    @GetMapping(value = "/export", produces = "text/csv")
    @PreAuthorize("hasAnyRole('ADMIN','AUDITOR')")
    public ResponseEntity<byte[]> export(
            @RequestParam(required = false) Long environmentId,
            @RequestParam(required = false) Boolean production,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Long typeId,
            @RequestParam(required = false) Long applicationId,
            @RequestParam(required = false) Long teamId,
            @RequestParam(required = false) String search) {
        List<CertificateResponse> certificates = certificateService
                .search(environmentId, production, status, typeId, applicationId, teamId, search, Pageable.unpaged())
                .getContent();

        List<String> headers = List.of("ID", "Nombre", "Alias", "Tipo", "Common Name", "Subject", "Issuer",
                "Serial Number", "Algoritmo", "Tamaño de clave", "Fecha de emisión", "Fecha de vencimiento",
                "Días restantes", "Semáforo", "Estado", "Ambiente", "Equipo responsable", "Aplicaciones",
                "Referencia de cambio", "Notas", "Creado", "Actualizado");

        List<List<String>> rows = certificates.stream().map(c -> List.of(
                cell(c.id()), cell(c.name()), cell(c.alias()), cell(c.certificateTypeName()), cell(c.commonName()),
                cell(c.subject()), cell(c.issuer()), cell(c.serialNumber()), cell(c.algorithm()), cell(c.keySize()),
                cell(c.issueDate()), cell(c.expirationDate()), cell(c.daysRemaining()), cell(c.semaphoreStatus()),
                cell(c.status()), cell(c.environmentName()), cell(c.teamName()), applicationNames(c.applications()),
                cell(c.lastChangeReference()), cell(c.notes()), cell(c.createdAt()), cell(c.updatedAt())
        )).collect(Collectors.toList());

        return CsvExporter.asAttachment(CsvExporter.toCsv(headers, rows), "certificates");
    }

    @GetMapping("/{id}")
    public CertificateResponse findById(@PathVariable Long id) {
        return certificateService.findById(id);
    }

    @GetMapping("/{id}/dependencies")
    public GraphResponse dependencies(@PathVariable Long id) {
        return graphService.certificateDependencies(id);
    }

    @GetMapping("/{id}/renewals")
    public List<AssetRenewalResponse> renewals(@PathVariable Long id) {
        return assetRenewalService.findForCertificate(id);
    }

    @PostMapping("/{id}/renewals")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN','OPERATOR')")
    public AssetRenewalResponse requestRenewal(@PathVariable Long id, @RequestBody RenewalRequest request) {
        return assetRenewalService.requestRenewal(id, request.notes());
    }

    @GetMapping("/{id}/file")
    public ResponseEntity<byte[]> downloadFile(@PathVariable Long id) {
        CertificateFileResponse file = certificateService.getFile(id);
        byte[] content = file.pem().getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .contentType(MediaType.valueOf("application/x-x509-ca-cert"))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(file.fileName()).build().toString())
                .body(content);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN','OPERATOR')")
    public CertificateResponse create(@Valid @RequestBody CertificateRequest request) {
        return certificateService.create(request);
    }

    @PostMapping(value = "/parse", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('ADMIN','OPERATOR')")
    public CertificateParseResponse parse(@RequestParam("file") MultipartFile file) {
        return certificateParsingService.parse(file);
    }

    // Bulk-loads certificates (and their application/location links) from the
    // CSLM_Plantilla_Carga_Certificados.xlsx template - see CertificateBulkImportService.
    // Either the whole file is imported or nothing is: result.success() is false and
    // result.errors() lists every problem found when the file fails validation.
    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('ADMIN')")
    public BulkImportResult importCertificates(@RequestParam("file") MultipartFile file) {
        return certificateBulkImportService.importWorkbook(file);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','OPERATOR')")
    public CertificateResponse update(@PathVariable Long id, @Valid @RequestBody CertificateRequest request) {
        return certificateService.update(id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('ADMIN')")
    public void delete(@PathVariable Long id) {
        certificateService.delete(id);
    }

    private String applicationNames(List<ApplicationSummary> applications) {
        return applications.stream().map(ApplicationSummary::name).collect(Collectors.joining("; "));
    }
}
