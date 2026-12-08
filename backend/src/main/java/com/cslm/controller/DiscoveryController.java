package com.cslm.controller;

import com.cslm.domain.DiscoveryStatus;
import com.cslm.dto.DiscoveryDtos.*;
import com.cslm.service.DiscoveryService;
import com.cslm.service.NetworkScanService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * Network certificate discovery (PoC). Reading is open to every authenticated role;
 * configuring targets and launching scans is ADMIN-only; deciding on the approval queue
 * is ADMIN/OPERATOR - see docs/PROMPT_descubrimiento_red.md §5-6.
 */
@RestController
@RequestMapping("/api/discovery")
@RequiredArgsConstructor
@Tag(name = "Descubrimiento", description = "Escaneo de red para descubrir y registrar certificados TLS")
public class DiscoveryController {

    private final DiscoveryService discoveryService;
    private final NetworkScanService networkScanService;

    @GetMapping("/targets")
    @Operation(summary = "Listar objetivos de escaneo")
    public List<ScanTargetResponse> listTargets() {
        return discoveryService.listTargets();
    }

    @GetMapping("/targets/{id}")
    public ScanTargetResponse getTarget(@PathVariable Long id) {
        return discoveryService.getTarget(id);
    }

    @PostMapping("/targets")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Crear objetivo de escaneo (hosts/IPs/CIDR + puertos + clasificación)")
    public ScanTargetResponse createTarget(@Valid @RequestBody ScanTargetRequest request) {
        return discoveryService.createTarget(request);
    }

    @PutMapping("/targets/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ScanTargetResponse updateTarget(@PathVariable Long id, @Valid @RequestBody ScanTargetRequest request) {
        return discoveryService.updateTarget(id, request);
    }

    @DeleteMapping("/targets/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('ADMIN')")
    public void deleteTarget(@PathVariable Long id) {
        discoveryService.deleteTarget(id);
    }

    @PostMapping("/targets/{id}/scan")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Escanear ahora", description = "Inicia el escaneo en segundo plano; consultar /runs/{id} para ver el avance.")
    public ScanRunResponse scan(@PathVariable Long id) {
        return networkScanService.startScan(id);
    }

    @GetMapping("/runs")
    public Page<ScanRunResponse> listRuns(@RequestParam(required = false) Long targetId, Pageable pageable) {
        return discoveryService.listRuns(targetId, pageable);
    }

    @GetMapping("/runs/{id}")
    public ScanRunResponse getRun(@PathVariable Long id) {
        return discoveryService.getRun(id);
    }

    @GetMapping("/findings")
    @Operation(summary = "Certificados descubiertos (la bandeja es status=PENDIENTE)")
    public Page<DiscoveredCertificateResponse> findings(
            @RequestParam(required = false) DiscoveryStatus status,
            @RequestParam(required = false) Long targetId,
            @RequestParam(required = false) String q,
            Pageable pageable) {
        return discoveryService.searchFindings(status, targetId, q, pageable);
    }

    @PostMapping("/findings/approve")
    @PreAuthorize("hasAnyRole('ADMIN','OPERATOR')")
    @Operation(summary = "Aprobar en masa: registra los pendientes seleccionados en el inventario")
    public BulkDecisionResult approve(@Valid @RequestBody ApproveRequest request) {
        return discoveryService.approve(request);
    }

    @PostMapping("/findings/ignore")
    @PreAuthorize("hasAnyRole('ADMIN','OPERATOR')")
    @Operation(summary = "Ignorar en masa: no vuelven a la bandeja en escaneos siguientes")
    public BulkDecisionResult ignore(@Valid @RequestBody IgnoreRequest request) {
        return discoveryService.ignore(request);
    }
}
