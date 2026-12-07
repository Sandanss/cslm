package com.cslm.controller;

import com.cslm.dto.DashboardDtos.DashboardSummaryResponse;
import com.cslm.dto.DashboardDtos.ExpiringAssetResponse;
import com.cslm.export.CsvExporter;
import com.cslm.service.DashboardService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.stream.Collectors;

import static com.cslm.export.CsvExporter.cell;

@RestController
@RequestMapping("/api/dashboard")
@RequiredArgsConstructor
public class DashboardController {

    private final DashboardService dashboardService;

    @GetMapping("/summary")
    public DashboardSummaryResponse summary(@RequestParam(required = false) Long teamId) {
        return dashboardService.summary(teamId);
    }

    @GetMapping("/expiring")
    public List<ExpiringAssetResponse> expiring(@RequestParam(required = false) Integer withinDays,
                                                 @RequestParam(required = false) Long teamId) {
        return dashboardService.expiring(withinDays, teamId);
    }

    @GetMapping(value = "/expiring/export", produces = "text/csv")
    @PreAuthorize("hasAnyRole('ADMIN','AUDITOR')")
    public ResponseEntity<byte[]> exportExpiring(@RequestParam(required = false) Integer withinDays,
                                                  @RequestParam(required = false) Long teamId) {
        List<ExpiringAssetResponse> expiring = dashboardService.expiring(withinDays, teamId);

        List<String> headers = List.of("Activo", "Tipo", "Aplicación(es)", "Ambiente", "Equipo responsable",
                "Vencimiento", "Días restantes", "Semáforo");

        List<List<String>> rows = expiring.stream().map(e -> List.of(
                cell(e.name()), cell(e.assetType()), cell(e.applicationNames()), cell(e.environmentName()),
                cell(e.teamName()), cell(e.expirationDate()), cell(e.daysRemaining()), cell(e.semaphoreStatus())
        )).collect(Collectors.toList());

        return CsvExporter.asAttachment(CsvExporter.toCsv(headers, rows), "proximos_vencimientos");
    }
}
