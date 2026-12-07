package com.cslm.controller;

import com.cslm.dto.CommonDtos.ApplicationSummary;
import com.cslm.dto.GraphDtos.GraphResponse;
import com.cslm.dto.SecretDtos.SecretRequest;
import com.cslm.dto.SecretDtos.SecretResponse;
import com.cslm.export.CsvExporter;
import com.cslm.service.GraphService;
import com.cslm.service.SecretService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.stream.Collectors;

import static com.cslm.export.CsvExporter.cell;

@RestController
@RequestMapping("/api/secrets")
@RequiredArgsConstructor
public class SecretController {

    private final SecretService secretService;
    private final GraphService graphService;

    @GetMapping
    public Page<SecretResponse> search(
            @RequestParam(required = false) Long environmentId,
            @RequestParam(required = false) Boolean production,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Long typeId,
            @RequestParam(required = false) Long applicationId,
            @RequestParam(required = false) Long teamId,
            @RequestParam(required = false) String search,
            Pageable pageable) {
        return secretService.search(environmentId, production, status, typeId, applicationId, teamId, search, pageable);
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
        List<SecretResponse> secrets = secretService
                .search(environmentId, production, status, typeId, applicationId, teamId, search, Pageable.unpaged())
                .getContent();

        List<String> headers = List.of("ID", "Nombre", "Tipo", "Descripción", "Sistema de almacenamiento",
                "Referencia", "Ambiente", "Equipo responsable", "Fecha de vencimiento", "Días restantes",
                "Semáforo", "Estado", "Aplicaciones", "Notas", "Creado", "Actualizado");

        List<List<String>> rows = secrets.stream().map(s -> List.of(
                cell(s.id()), cell(s.name()), cell(s.secretTypeName()), cell(s.description()), cell(s.storageSystem()),
                cell(s.secretReference()), cell(s.environmentName()), cell(s.teamName()), cell(s.expirationDate()),
                cell(s.daysRemaining()), cell(s.semaphoreStatus()), cell(s.status()), applicationNames(s.applications()),
                cell(s.notes()), cell(s.createdAt()), cell(s.updatedAt())
        )).collect(Collectors.toList());

        return CsvExporter.asAttachment(CsvExporter.toCsv(headers, rows), "secrets");
    }

    @GetMapping("/{id}")
    public SecretResponse findById(@PathVariable Long id) {
        return secretService.findById(id);
    }

    @GetMapping("/{id}/dependencies")
    public GraphResponse dependencies(@PathVariable Long id) {
        return graphService.secretDependencies(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN','OPERATOR')")
    public SecretResponse create(@Valid @RequestBody SecretRequest request) {
        return secretService.create(request);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','OPERATOR')")
    public SecretResponse update(@PathVariable Long id, @Valid @RequestBody SecretRequest request) {
        return secretService.update(id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('ADMIN')")
    public void delete(@PathVariable Long id) {
        secretService.delete(id);
    }

    private String applicationNames(List<ApplicationSummary> applications) {
        return applications.stream().map(ApplicationSummary::name).collect(Collectors.joining("; "));
    }
}
