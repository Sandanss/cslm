package com.cslm.service;

import com.cslm.audit.AuditService;
import com.cslm.discovery.DiscoveryProperties;
import com.cslm.discovery.TargetExpander;
import com.cslm.domain.*;
import com.cslm.dto.CertificateDtos.CertificateParseResponse;
import com.cslm.dto.CertificateDtos.CertificateRequest;
import com.cslm.dto.CertificateDtos.CertificateResponse;
import com.cslm.dto.CommonDtos.ApplicationLinkRequest;
import com.cslm.dto.DiscoveryDtos.*;
import com.cslm.exception.BadRequestException;
import com.cslm.exception.ResourceNotFoundException;
import com.cslm.repository.*;
import com.cslm.security.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.cert.CertificateEncodingException;
import java.security.cert.CertificateParsingException;
import java.security.cert.X509Certificate;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Scan targets, the approval queue and - the core of the PoC - what happens to each
 * certificate a scan finds (see {@link #processFinding}):
 * <ol>
 *   <li>IGNORADO stays ignored.</li>
 *   <li>Already in the inventory (same serial_number + issuer) -> CONOCIDO, never duplicated.</li>
 *   <li>New, target in AUTOMATICO mode with an environment -> registered through
 *       {@link CertificateService#create} (validations, duplicate rule, application links and
 *       audit included) -> REGISTRADO.</li>
 *   <li>Otherwise -> PENDIENTE in the approval queue.</li>
 * </ol>
 */
@Service
@Transactional
public class DiscoveryService {

    public enum Outcome { REGISTERED, PENDING, KNOWN, IGNORED }

    private final ScanTargetRepository scanTargetRepository;
    private final ScanRunRepository scanRunRepository;
    private final DiscoveredCertificateRepository discoveredCertificateRepository;
    private final CertificateRepository certificateRepository;
    private final EnvironmentRepository environmentRepository;
    private final TeamRepository teamRepository;
    private final ApplicationRepository applicationRepository;
    private final LocationTypeRepository locationTypeRepository;
    private final CertificateService certificateService;
    private final CertificateParsingService certificateParsingService;
    private final SemaphoreService semaphoreService;
    private final AuditService auditService;
    private final DiscoveryProperties discoveryProperties;
    private final TransactionTemplate perItemTransaction;

    public DiscoveryService(ScanTargetRepository scanTargetRepository, ScanRunRepository scanRunRepository,
                            DiscoveredCertificateRepository discoveredCertificateRepository,
                            CertificateRepository certificateRepository, EnvironmentRepository environmentRepository,
                            TeamRepository teamRepository, ApplicationRepository applicationRepository,
                            LocationTypeRepository locationTypeRepository, CertificateService certificateService,
                            CertificateParsingService certificateParsingService, SemaphoreService semaphoreService,
                            AuditService auditService, DiscoveryProperties discoveryProperties,
                            PlatformTransactionManager transactionManager) {
        this.scanTargetRepository = scanTargetRepository;
        this.scanRunRepository = scanRunRepository;
        this.discoveredCertificateRepository = discoveredCertificateRepository;
        this.certificateRepository = certificateRepository;
        this.environmentRepository = environmentRepository;
        this.teamRepository = teamRepository;
        this.applicationRepository = applicationRepository;
        this.locationTypeRepository = locationTypeRepository;
        this.certificateService = certificateService;
        this.certificateParsingService = certificateParsingService;
        this.semaphoreService = semaphoreService;
        this.auditService = auditService;
        this.discoveryProperties = discoveryProperties;
        // Bulk approve/ignore: one transaction per item, so one bad row never rolls back the rest.
        this.perItemTransaction = new TransactionTemplate(transactionManager);
        this.perItemTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    // ------------------------------------------------------------------ targets

    @Transactional(readOnly = true)
    public List<ScanTargetResponse> listTargets() {
        return scanTargetRepository.findAllByOrderByNameAsc().stream().map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public ScanTargetResponse getTarget(Long id) {
        return toResponse(getTargetEntity(id));
    }

    public ScanTargetResponse createTarget(ScanTargetRequest request) {
        assertUniqueName(null, request.name());
        ScanTarget target = new ScanTarget();
        target.setCreatedBy(CurrentUser.username());
        applyRequest(target, request);
        target = scanTargetRepository.save(target);
        auditService.logCreate("ScanTarget", target.getId());
        return toResponse(target);
    }

    public ScanTargetResponse updateTarget(Long id, ScanTargetRequest request) {
        ScanTarget target = getTargetEntity(id);
        assertUniqueName(id, request.name());
        auditService.logFieldChange("ScanTarget", id, "hosts", target.getHosts(), request.hosts());
        auditService.logFieldChange("ScanTarget", id, "ports", target.getPorts(), request.ports());
        auditService.logFieldChange("ScanTarget", id, "mode", target.getMode(), request.mode());
        auditService.logFieldChange("ScanTarget", id, "environmentId",
                target.getEnvironment() == null ? null : target.getEnvironment().getId(), request.environmentId());
        auditService.logFieldChange("ScanTarget", id, "enabled", target.getEnabled(),
                request.enabled() == null ? target.getEnabled() : request.enabled());
        applyRequest(target, request);
        return toResponse(scanTargetRepository.save(target));
    }

    public void deleteTarget(Long id) {
        ScanTarget target = getTargetEntity(id);
        if (scanRunRepository.existsByScanTargetIdAndStatus(id, ScanRunStatus.EN_CURSO)) {
            throw new BadRequestException("No se puede eliminar un objetivo mientras tiene un escaneo en curso.");
        }
        discoveredCertificateRepository.deleteAll(discoveredCertificateRepository.findByScanTargetId(id));
        discoveredCertificateRepository.flush();
        scanRunRepository.deleteByScanTargetId(id);
        scanTargetRepository.delete(target);
        auditService.logDelete("ScanTarget", id);
    }

    ScanTarget getTargetEntity(Long id) {
        return scanTargetRepository.findById(id).orElseThrow(() -> ResourceNotFoundException.of("ScanTarget", id));
    }

    private void assertUniqueName(Long currentId, String name) {
        scanTargetRepository.findByNameIgnoreCase(name.trim())
                .filter(t -> !t.getId().equals(currentId))
                .ifPresent(t -> {
                    throw new BadRequestException("Ya existe un objetivo de escaneo llamado '" + name.trim() + "'.");
                });
    }

    private void applyRequest(ScanTarget target, ScanTargetRequest request) {
        // Validates hosts/ports and the safety limits up front, so a bad target is rejected on
        // save instead of failing later when someone presses "Escanear ahora".
        TargetExpander.expand(request.hosts(), request.ports(), discoveryProperties);
        target.setName(request.name().trim());
        target.setHosts(request.hosts().trim());
        target.setPorts(request.ports() == null || request.ports().isBlank() ? "443" : request.ports().trim());
        target.setMode(request.mode());
        target.setEnvironment(request.environmentId() == null ? null : environmentRepository.findById(request.environmentId())
                .orElseThrow(() -> ResourceNotFoundException.of("Environment", request.environmentId())));
        target.setTeam(request.teamId() == null ? null : teamRepository.findById(request.teamId())
                .orElseThrow(() -> ResourceNotFoundException.of("Team", request.teamId())));
        target.setApplication(request.applicationId() == null ? null : applicationRepository.findById(request.applicationId())
                .orElseThrow(() -> ResourceNotFoundException.of("Application", request.applicationId())));
        target.setLocationType(request.locationTypeId() == null ? null : locationTypeRepository.findById(request.locationTypeId())
                .orElseThrow(() -> ResourceNotFoundException.of("LocationType", request.locationTypeId())));
        if (request.enabled() != null) {
            target.setEnabled(request.enabled());
        } else if (target.getEnabled() == null) {
            target.setEnabled(true);
        }
        if (request.mode() == ScanMode.AUTOMATICO && target.getEnvironment() == null) {
            throw new BadRequestException("El modo AUTOMATICO requiere un ambiente: sin él, los certificados "
                    + "no se pueden registrar en el inventario.");
        }
    }

    // ------------------------------------------------------------------ runs

    @Transactional(readOnly = true)
    public Page<ScanRunResponse> listRuns(Long targetId, Pageable pageable) {
        Pageable sorted = pageable.getSort().isSorted() ? pageable
                : PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), Sort.by(Sort.Direction.DESC, "id"));
        Page<ScanRun> page = targetId == null ? scanRunRepository.findAll(sorted)
                : scanRunRepository.findByScanTargetId(targetId, sorted);
        return page.map(DiscoveryService::toResponse);
    }

    @Transactional(readOnly = true)
    public ScanRunResponse getRun(Long id) {
        return toResponse(scanRunRepository.findById(id).orElseThrow(() -> ResourceNotFoundException.of("ScanRun", id)));
    }

    // ------------------------------------------------------------------ findings

    @Transactional(readOnly = true)
    public Page<DiscoveredCertificateResponse> searchFindings(DiscoveryStatus status, Long targetId, String q, Pageable pageable) {
        String query = q == null || q.isBlank() ? null : q.trim();
        Pageable sorted = pageable.getSort().isSorted() ? pageable
                : PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), Sort.by(Sort.Direction.ASC, "notAfter"));
        return discoveredCertificateRepository.search(status, targetId, query, sorted).map(this::toResponse);
    }

    /**
     * Records one certificate found by a run (on one or more host:port of the target) and
     * classifies it. Runs in its own transaction, called once per distinct certificate.
     */
    public Outcome processFinding(Long runId, Long targetId, X509Certificate cert, List<TargetExpander.Endpoint> endpoints) {
        ScanTarget target = getTargetEntity(targetId);
        ScanRun run = scanRunRepository.getReferenceById(runId);
        LocalDateTime now = LocalDateTime.now();
        String fingerprint = sha256(cert);

        DiscoveredCertificate finding = discoveredCertificateRepository
                .findByScanTargetIdAndFingerprintSha256(targetId, fingerprint)
                .orElseGet(() -> newFinding(target, fingerprint, cert));
        DiscoveryStatus previous = finding.getId() == null ? null : finding.getStatus();
        finding.setLastRun(run);
        finding.setLastSeenAt(now);
        upsertEndpoints(finding, endpoints, now);

        Outcome outcome;
        if (previous == DiscoveryStatus.IGNORADO) {
            outcome = Outcome.IGNORED;
        } else {
            Optional<Long> inventoryId = matchInventory(finding);
            if (inventoryId.isPresent()) {
                finding.setStatus(DiscoveryStatus.CONOCIDO);
                finding.setCertificateId(inventoryId.get());
                outcome = Outcome.KNOWN;
            } else if (target.getMode() == ScanMode.AUTOMATICO && target.getEnvironment() != null) {
                finding = discoveredCertificateRepository.save(finding);
                Long certificateId = register(finding, target,
                        target.getEnvironment().getId(),
                        target.getTeam() == null ? null : target.getTeam().getId(),
                        target.getApplication() == null ? null : target.getApplication().getId(),
                        target.getLocationType() == null ? null : target.getLocationType().getId());
                finding.setStatus(DiscoveryStatus.REGISTRADO);
                finding.setCertificateId(certificateId);
                finding.setDecidedBy(CurrentUser.username());
                finding.setDecidedAt(now);
                outcome = Outcome.REGISTERED;
            } else {
                finding.setStatus(DiscoveryStatus.PENDIENTE);
                finding.setCertificateId(null);
                outcome = Outcome.PENDING;
            }
        }

        finding = discoveredCertificateRepository.save(finding);
        if (previous != finding.getStatus()) {
            auditService.logFieldChange("DiscoveredCertificate", finding.getId(), "status", previous, finding.getStatus());
        }
        return outcome;
    }

    /** Bulk approval: registers every selected PENDIENTE finding with the given classification. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public BulkDecisionResult approve(ApproveRequest request) {
        if (!environmentRepository.existsById(request.environmentId())) {
            throw ResourceNotFoundException.of("Environment", request.environmentId());
        }
        int registered = 0;
        int known = 0;
        List<String> errors = new ArrayList<>();
        for (Long id : new LinkedHashSet<>(request.ids())) {
            try {
                Outcome outcome = perItemTransaction.execute(status -> approveOne(id, request));
                if (outcome == Outcome.REGISTERED) {
                    registered++;
                } else if (outcome == Outcome.KNOWN) {
                    known++;
                }
            } catch (RuntimeException e) {
                errors.add("#" + id + ": " + e.getMessage());
            }
        }
        return new BulkDecisionResult(request.ids().size(), registered, known, 0, errors);
    }

    /** Bulk dismissal: later scans keep these ignored. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public BulkDecisionResult ignore(IgnoreRequest request) {
        int ignored = 0;
        List<String> errors = new ArrayList<>();
        for (Long id : new LinkedHashSet<>(request.ids())) {
            try {
                perItemTransaction.executeWithoutResult(status -> {
                    DiscoveredCertificate finding = getFinding(id);
                    assertPending(finding);
                    finding.setStatus(DiscoveryStatus.IGNORADO);
                    finding.setIgnoreReason(request.reason() == null || request.reason().isBlank() ? null : request.reason().trim());
                    finding.setDecidedBy(CurrentUser.username());
                    finding.setDecidedAt(LocalDateTime.now());
                    discoveredCertificateRepository.save(finding);
                    auditService.logFieldChange("DiscoveredCertificate", id, "status",
                            DiscoveryStatus.PENDIENTE, DiscoveryStatus.IGNORADO);
                });
                ignored++;
            } catch (RuntimeException e) {
                errors.add("#" + id + ": " + e.getMessage());
            }
        }
        return new BulkDecisionResult(request.ids().size(), 0, 0, ignored, errors);
    }

    private Outcome approveOne(Long id, ApproveRequest request) {
        DiscoveredCertificate finding = getFinding(id);
        assertPending(finding);
        LocalDateTime now = LocalDateTime.now();
        Outcome outcome;
        Optional<Long> inventoryId = matchInventory(finding);
        if (inventoryId.isPresent()) {
            finding.setStatus(DiscoveryStatus.CONOCIDO);
            finding.setCertificateId(inventoryId.get());
            outcome = Outcome.KNOWN;
        } else {
            finding.setCertificateId(register(finding, finding.getScanTarget(), request.environmentId(),
                    request.teamId(), request.applicationId(), request.locationTypeId()));
            finding.setStatus(DiscoveryStatus.REGISTRADO);
            outcome = Outcome.REGISTERED;
        }
        finding.setDecidedBy(CurrentUser.username());
        finding.setDecidedAt(now);
        discoveredCertificateRepository.save(finding);
        auditService.logFieldChange("DiscoveredCertificate", id, "status", DiscoveryStatus.PENDIENTE, finding.getStatus());
        return outcome;
    }

    private DiscoveredCertificate getFinding(Long id) {
        return discoveredCertificateRepository.findById(id)
                .orElseThrow(() -> ResourceNotFoundException.of("DiscoveredCertificate", id));
    }

    private static void assertPending(DiscoveredCertificate finding) {
        if (finding.getStatus() != DiscoveryStatus.PENDIENTE) {
            throw new BadRequestException("no está pendiente (estado actual: " + finding.getStatus() + ")");
        }
    }

    // ------------------------------------------------------------------ helpers

    private DiscoveredCertificate newFinding(ScanTarget target, String fingerprint, X509Certificate cert) {
        CertificateParseResponse parsed = certificateParsingService.toParseResponse(cert);
        return DiscoveredCertificate.builder()
                .scanTarget(target)
                .fingerprintSha256(fingerprint)
                .commonName(truncate(parsed.commonName(), 255))
                .subject(truncate(parsed.subject(), 500))
                .issuer(truncate(parsed.issuer(), 500))
                .serialNumber(truncate(parsed.serialNumber(), 255))
                .subjectAltNames(truncate(subjectAltNames(cert), 4000))
                .notBefore(parsed.issueDate())
                .notAfter(parsed.expirationDate())
                .algorithm(truncate(parsed.algorithm(), 100))
                .keySize(parsed.keySize())
                .certificatePem(parsed.certificatePem())
                .status(DiscoveryStatus.PENDIENTE)
                .build();
    }

    private void upsertEndpoints(DiscoveredCertificate finding, List<TargetExpander.Endpoint> endpoints, LocalDateTime now) {
        for (TargetExpander.Endpoint endpoint : endpoints) {
            DiscoveredEndpoint existing = finding.getEndpoints().stream()
                    .filter(e -> e.getHost().equals(endpoint.host()) && e.getPort() == endpoint.port())
                    .findFirst().orElse(null);
            if (existing != null) {
                existing.setLastSeenAt(now);
            } else {
                finding.getEndpoints().add(DiscoveredEndpoint.builder()
                        .discoveredCertificate(finding)
                        .host(endpoint.host())
                        .port(endpoint.port())
                        .firstSeenAt(now)
                        .lastSeenAt(now)
                        .build());
            }
        }
    }

    // Same rule as CertificateService.assertNotDuplicate / V10: serial_number + issuer.
    private Optional<Long> matchInventory(DiscoveredCertificate finding) {
        if (finding.getCertificateId() != null && certificateRepository.findById(finding.getCertificateId()).isPresent()) {
            return Optional.of(finding.getCertificateId());
        }
        if (finding.getSerialNumber() == null || finding.getIssuer() == null) {
            return Optional.empty();
        }
        return certificateRepository
                .findBySerialNumberIgnoreCaseAndIssuerIgnoreCase(finding.getSerialNumber(), finding.getIssuer())
                .stream().map(Certificate::getId).findFirst();
    }

    private Long register(DiscoveredCertificate finding, ScanTarget target, Long environmentId, Long teamId,
                          Long applicationId, Long locationTypeId) {
        String firstEndpoint = finding.getEndpoints().isEmpty() ? null
                : finding.getEndpoints().get(0).getHost() + ":" + finding.getEndpoints().get(0).getPort();
        String name = finding.getCommonName() != null && !finding.getCommonName().isBlank()
                ? finding.getCommonName() : (firstEndpoint != null ? firstEndpoint : "certificado-descubierto");
        String where = firstEndpoint == null ? "la red" : firstEndpoint
                + (finding.getEndpoints().size() > 1 ? " (y " + (finding.getEndpoints().size() - 1) + " más)" : "");
        String notes = "Descubierto por escaneo de red en " + where + " el " + LocalDate.now()
                + " (objetivo: " + target.getName() + ").";
        List<ApplicationLinkRequest> links = applicationId == null ? null
                : List.of(new ApplicationLinkRequest(applicationId, locationTypeId, true));

        CertificateResponse created = certificateService.create(new CertificateRequest(
                truncate(name, 200), null, null,
                finding.getCommonName(), finding.getSubject(), finding.getIssuer(), finding.getSerialNumber(),
                finding.getAlgorithm(), finding.getKeySize(),
                finding.getNotBefore(), finding.getNotAfter(),
                environmentId, teamId, truncate(notes, 2000), null, null,
                finding.getCertificatePem(), null, links));
        return created.id();
    }

    private static String subjectAltNames(X509Certificate cert) {
        try {
            Collection<List<?>> sans = cert.getSubjectAlternativeNames();
            if (sans == null) {
                return null;
            }
            // 2 = dNSName, 7 = iPAddress
            return sans.stream()
                    .filter(san -> san.size() >= 2 && (Integer.valueOf(2).equals(san.get(0)) || Integer.valueOf(7).equals(san.get(0))))
                    .map(san -> String.valueOf(san.get(1)))
                    .collect(Collectors.joining(", "));
        } catch (CertificateParsingException e) {
            return null;
        }
    }

    static String sha256(X509Certificate cert) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(cert.getEncoded());
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException | CertificateEncodingException e) {
            throw new IllegalStateException("No se pudo calcular la huella del certificado", e);
        }
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    // ------------------------------------------------------------------ mapping

    private ScanTargetResponse toResponse(ScanTarget t) {
        int endpointCount;
        try {
            endpointCount = TargetExpander.expand(t.getHosts(), t.getPorts(), discoveryProperties).size();
        } catch (BadRequestException e) {
            endpointCount = 0; // limits lowered after the target was saved
        }
        ScanRunResponse lastRun = scanRunRepository
                .findByScanTargetId(t.getId(), PageRequest.of(0, 1, Sort.by(Sort.Direction.DESC, "id")))
                .stream().findFirst().map(DiscoveryService::toResponse).orElse(null);
        return new ScanTargetResponse(
                t.getId(), t.getName(), t.getHosts(), t.getPorts(), t.getMode().name(),
                t.getEnvironment() == null ? null : t.getEnvironment().getId(),
                t.getEnvironment() == null ? null : t.getEnvironment().getName(),
                t.getTeam() == null ? null : t.getTeam().getId(),
                t.getTeam() == null ? null : t.getTeam().getName(),
                t.getApplication() == null ? null : t.getApplication().getId(),
                t.getApplication() == null ? null : t.getApplication().getName(),
                t.getLocationType() == null ? null : t.getLocationType().getId(),
                t.getLocationType() == null ? null : t.getLocationType().getName(),
                Boolean.TRUE.equals(t.getEnabled()), endpointCount,
                t.getCreatedBy(), t.getCreatedAt(), t.getUpdatedAt(), lastRun);
    }

    static ScanRunResponse toResponse(ScanRun r) {
        return new ScanRunResponse(
                r.getId(), r.getScanTarget().getId(), r.getScanTarget().getName(), r.getStatus().name(), r.getTriggeredBy(),
                r.getStartedAt(), r.getFinishedAt(),
                r.getEndpointsTotal(), r.getEndpointsScanned(), r.getEndpointsTls(),
                r.getFoundRegistered(), r.getFoundPending(), r.getFoundKnown(), r.getFoundIgnored(),
                r.getErrorsCount(), r.getErrorSummary());
    }

    private DiscoveredCertificateResponse toResponse(DiscoveredCertificate d) {
        return new DiscoveredCertificateResponse(
                d.getId(), d.getScanTarget().getId(), d.getScanTarget().getName(), d.getStatus().name(),
                d.getCommonName(), d.getSubject(), d.getIssuer(), d.getSerialNumber(), d.getSubjectAltNames(),
                d.getNotBefore(), d.getNotAfter(),
                semaphoreService.daysRemaining(d.getNotAfter()),
                semaphoreService.statusFor(d.getNotAfter()).name(),
                d.getAlgorithm(), d.getKeySize(),
                d.getEndpoints().stream().map(e -> e.getHost() + ":" + e.getPort()).toList(),
                d.getCertificateId(),
                d.getFirstSeenAt(), d.getLastSeenAt(),
                d.getDecidedBy(), d.getDecidedAt(), d.getIgnoreReason());
    }
}
