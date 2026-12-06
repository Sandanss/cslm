package com.cslm.service;

import com.cslm.audit.AuditService;
import com.cslm.domain.*;
import com.cslm.dto.BulkImportDtos.BulkImportError;
import com.cslm.dto.BulkImportDtos.BulkImportResult;
import com.cslm.exception.BadRequestException;
import com.cslm.repository.*;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * Bulk-loads certificates (and the applications they're deployed in) from the
 * CSLM_Plantilla_Carga_Certificados.xlsx template - see docs/import-template. The template
 * has two sheets that reference each other by certificate name:
 *
 * <p>- "Certificados": one row per certificate (its own data - CN, issuer, dates, environment...).
 * <p>- "Certificados_Aplicaciones": one row per (certificate, application) pairing, since a
 * certificate can be deployed in several applications, each with its own location.
 *
 * <p>The whole file is validated before anything is written: either every row is valid and
 * the whole batch is imported, or nothing is, and every problem found is returned at once so
 * the user can fix the spreadsheet in one pass instead of re-uploading repeatedly.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class CertificateBulkImportService {

    private static final String CERTIFICATES_SHEET = "Certificados";
    private static final String LINKS_SHEET = "Certificados_Aplicaciones";

    // Mirrors CertificateService.VALID_STATUSES - a bulk-imported certificate goes through
    // the same "operator-set lifecycle status" as one created by hand.
    private static final Set<String> VALID_STATUSES = Set.of("ACTIVE", "REVOKED");

    private final AssetTypeRepository assetTypeRepository;
    private final EnvironmentRepository environmentRepository;
    private final TeamRepository teamRepository;
    private final ApplicationRepository applicationRepository;
    private final LocationTypeRepository locationTypeRepository;
    private final CertificateRepository certificateRepository;
    private final ApplicationAssetRepository applicationAssetRepository;
    private final AuditService auditService;

    public BulkImportResult importWorkbook(MultipartFile file) {
        Workbook workbook = openWorkbook(file);

        Sheet certSheet = workbook.getSheet(CERTIFICATES_SHEET);
        if (certSheet == null) {
            throw new BadRequestException("El archivo no tiene una hoja llamada '" + CERTIFICATES_SHEET + "'. " +
                    "Use la plantilla CSLM_Plantilla_Carga_Certificados.xlsx sin renombrar sus hojas.");
        }

        List<BulkImportError> errors = new ArrayList<>();
        List<CertRow> certRows = parseCertificates(certSheet, errors);

        Map<String, CertRow> certByName = indexByName(certRows);
        validateIssuerReferences(certRows, certByName, errors);
        validateNotAlreadyRegistered(certRows, errors);

        Sheet linkSheet = workbook.getSheet(LINKS_SHEET);
        List<LinkRow> linkRows = linkSheet == null ? List.of() : parseLinks(linkSheet, certByName, errors);

        if (!errors.isEmpty()) {
            return new BulkImportResult(false, 0, 0, errors);
        }

        return persist(certRows, linkRows);
    }

    private Workbook openWorkbook(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BadRequestException("Debe adjuntar el archivo de carga masiva.");
        }
        try {
            return WorkbookFactory.create(file.getInputStream());
        } catch (IOException | RuntimeException e) {
            throw new BadRequestException("No se pudo leer el archivo. Verifique que sea un .xlsx " +
                    "basado en la plantilla CSLM_Plantilla_Carga_Certificados.");
        }
    }

    // ---- Sheet "Certificados" --------------------------------------------------------------

    private static final List<String> CERT_REQUIRED_HEADERS =
            List.of("nombre", "fecha_vencimiento", "ambiente", "estado_operativo");

    private List<CertRow> parseCertificates(Sheet sheet, List<BulkImportError> errors) {
        Map<String, Integer> headers = headerIndex(sheet);
        List<String> missing = CERT_REQUIRED_HEADERS.stream().filter(h -> !headers.containsKey(h)).toList();
        if (!missing.isEmpty()) {
            errors.add(new BulkImportError(CERTIFICATES_SHEET, 1,
                    "Faltan columnas obligatorias: " + String.join(", ", missing)));
            return List.of();
        }

        List<CertRow> rows = new ArrayList<>();
        Set<String> seenNames = new HashSet<>();
        Map<String, Integer> seenSerialIssuer = new HashMap<>();
        for (int r = 1; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            int excelRow = r + 1;
            if (isBlankRow(row, headers)) {
                continue;
            }
            try {
                CertRow certRow = parseCertRow(row, headers, excelRow);
                if (!seenNames.add(certRow.nombre().toLowerCase(Locale.ROOT))) {
                    errors.add(new BulkImportError(CERTIFICATES_SHEET, excelRow,
                            "El nombre '" + certRow.nombre() + "' está repetido en esta hoja."));
                    continue;
                }
                String serialIssuerKey = serialIssuerKey(certRow.serialNumber(), certRow.issuer());
                if (serialIssuerKey != null) {
                    Integer firstRow = seenSerialIssuer.putIfAbsent(serialIssuerKey, excelRow);
                    if (firstRow != null) {
                        errors.add(new BulkImportError(CERTIFICATES_SHEET, excelRow,
                                "Tiene el mismo serial_number + issuer que la fila " + firstRow +
                                        " de esta hoja: es el mismo certificado."));
                        continue;
                    }
                }
                rows.add(certRow);
            } catch (RowValidationException e) {
                errors.add(new BulkImportError(CERTIFICATES_SHEET, excelRow, e.getMessage()));
            }
        }
        return rows;
    }

    // Null when serialNumber or issuer is blank - a certificate missing either can't be
    // compared for duplication (see CertificateService.assertNotDuplicate, same rule).
    private String serialIssuerKey(String serialNumber, String issuer) {
        if (serialNumber == null || issuer == null) {
            return null;
        }
        return serialNumber.toLowerCase(Locale.ROOT) + "||" + issuer.toLowerCase(Locale.ROOT);
    }

    private CertRow parseCertRow(Row row, Map<String, Integer> h, int excelRow) {
        String nombre = required(str(row, h, "nombre"), "nombre");
        String alias = str(row, h, "alias");
        AssetType certificateType = optionalLookup(str(row, h, "tipo_certificado"), code ->
                        assetTypeRepository.findByCategoryAndCodeIgnoreCase(AssetCategory.CERTIFICATE, code),
                "tipo_certificado", "No existe un tipo de certificado con código");
        String commonName = str(row, h, "common_name");
        String subject = str(row, h, "subject");
        String issuer = str(row, h, "issuer");
        String issuerCertificateName = str(row, h, "certificado_emisor");
        String serialNumber = str(row, h, "serial_number");
        String algorithm = str(row, h, "algoritmo");
        Integer keySize = intCell(row, h, "tamano_clave");
        LocalDate issueDate = dateCell(row, h, "fecha_emision");
        LocalDate expirationDate = requiredDate(row, h, "fecha_vencimiento");
        Environment environment = requiredLookup(str(row, h, "ambiente"), "ambiente", code ->
                environmentRepository.findByCodeIgnoreCase(code), "No existe un ambiente con código");
        Team team = optionalLookup(str(row, h, "equipo"), name ->
                        teamRepository.findByNameIgnoreCase(name),
                "equipo", "No existe un equipo responsable llamado");
        String status = required(str(row, h, "estado_operativo"), "estado_operativo");
        if (!VALID_STATUSES.contains(status)) {
            throw new RowValidationException("estado_operativo inválido '" + status + "'. Valores válidos: " + VALID_STATUSES);
        }
        String lastChangeReference = str(row, h, "referencia_cambio");
        String notes = str(row, h, "notas");

        if (issuerCertificateName != null && issuerCertificateName.equalsIgnoreCase(nombre)) {
            throw new RowValidationException("Un certificado no puede ser su propio emisor (certificado_emisor).");
        }

        return new CertRow(excelRow, nombre, alias, certificateType, commonName, subject, issuer,
                issuerCertificateName, serialNumber, algorithm, keySize, issueDate, expirationDate,
                environment, team, status, lastChangeReference, notes);
    }

    private void validateIssuerReferences(List<CertRow> rows, Map<String, CertRow> byName, List<BulkImportError> errors) {
        for (CertRow row : rows) {
            if (row.issuerCertificateName() != null && !byName.containsKey(row.issuerCertificateName().toLowerCase(Locale.ROOT))) {
                errors.add(new BulkImportError(CERTIFICATES_SHEET, row.excelRow(),
                        "certificado_emisor '" + row.issuerCertificateName() + "' no existe como 'nombre' en esta misma hoja."));
            }
        }
    }

    // Duplicates WITHIN this file are already caught while parsing (see serialIssuerKey); this
    // catches a row that duplicates a certificate ALREADY in CSLM - same rule as
    // CertificateService.assertNotDuplicate() and the uq_certificates_serial_issuer constraint.
    private void validateNotAlreadyRegistered(List<CertRow> rows, List<BulkImportError> errors) {
        for (CertRow row : rows) {
            if (row.serialNumber() == null || row.issuer() == null) {
                continue;
            }
            if (!certificateRepository.findBySerialNumberIgnoreCaseAndIssuerIgnoreCase(row.serialNumber(), row.issuer()).isEmpty()) {
                errors.add(new BulkImportError(CERTIFICATES_SHEET, row.excelRow(),
                        "Ya existe en CSLM un certificado con el mismo serial_number ('" + row.serialNumber() +
                                "') e issuer ('" + row.issuer() + "')."));
            }
        }
    }

    // ---- Sheet "Certificados_Aplicaciones" ---------------------------------------------------

    private static final List<String> LINK_REQUIRED_HEADERS =
            List.of("nombre_certificado", "aplicacion", "es_primaria");

    private List<LinkRow> parseLinks(Sheet sheet, Map<String, CertRow> certByName, List<BulkImportError> errors) {
        Map<String, Integer> headers = headerIndex(sheet);
        List<String> missing = LINK_REQUIRED_HEADERS.stream().filter(h -> !headers.containsKey(h)).toList();
        if (!missing.isEmpty()) {
            errors.add(new BulkImportError(LINKS_SHEET, 1,
                    "Faltan columnas obligatorias: " + String.join(", ", missing)));
            return List.of();
        }

        List<LinkRow> rows = new ArrayList<>();
        Set<String> seenPairs = new HashSet<>();
        for (int r = 1; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            int excelRow = r + 1;
            if (isBlankRow(row, headers)) {
                continue;
            }
            try {
                LinkRow linkRow = parseLinkRow(row, headers, excelRow, certByName);
                String pairKey = linkRow.certificateName().toLowerCase(Locale.ROOT) + "|" + linkRow.application().getCode();
                if (!seenPairs.add(pairKey)) {
                    errors.add(new BulkImportError(LINKS_SHEET, excelRow,
                            "El certificado '" + linkRow.certificateName() + "' ya está asociado a la aplicación '" +
                                    linkRow.application().getCode() + "' en otra fila de esta hoja."));
                    continue;
                }
                rows.add(linkRow);
            } catch (RowValidationException e) {
                errors.add(new BulkImportError(LINKS_SHEET, excelRow, e.getMessage()));
            }
        }
        return rows;
    }

    private LinkRow parseLinkRow(Row row, Map<String, Integer> h, int excelRow, Map<String, CertRow> certByName) {
        String certificateName = required(str(row, h, "nombre_certificado"), "nombre_certificado");
        if (!certByName.containsKey(certificateName.toLowerCase(Locale.ROOT))) {
            throw new RowValidationException("nombre_certificado '" + certificateName +
                    "' no existe como 'nombre' en la hoja '" + CERTIFICATES_SHEET + "'.");
        }
        Application application = requiredLookup(str(row, h, "aplicacion"), "aplicacion", code ->
                applicationRepository.findByCodeIgnoreCase(code), "No existe una aplicación con código");
        LocationType locationType = optionalLookup(str(row, h, "ubicacion"), code ->
                        locationTypeRepository.findByCodeIgnoreCase(code),
                "ubicacion", "No existe un tipo de ubicación con código");
        boolean isPrimary = requiredBoolean(str(row, h, "es_primaria"), "es_primaria");

        return new LinkRow(excelRow, certificateName, application, locationType, isPrimary);
    }

    // ---- Persist (only reached once the whole file passed validation) -----------------------

    private BulkImportResult persist(List<CertRow> certRows, List<LinkRow> linkRows) {
        Map<String, Long> idByName = new HashMap<>();
        for (CertRow row : certRows) {
            Certificate cert = Certificate.builder()
                    .name(row.nombre())
                    .alias(row.alias())
                    .certificateType(row.certificateType())
                    .commonName(row.commonName())
                    .subject(row.subject())
                    .issuer(row.issuer())
                    .serialNumber(row.serialNumber())
                    .algorithm(row.algorithm())
                    .keySize(row.keySize())
                    .issueDate(row.issueDate())
                    .expirationDate(row.expirationDate())
                    .environment(row.environment())
                    .team(row.team())
                    .status(row.status())
                    .lastChangeReference(row.lastChangeReference())
                    .notes(row.notes())
                    .build();
            cert = certificateRepository.save(cert);
            auditService.logCreate("Certificate", cert.getId());
            idByName.put(row.nombre().toLowerCase(Locale.ROOT), cert.getId());
        }

        // Second pass: issuer references need every certificate in the batch to already have
        // an id, including one that appears later in the sheet than the one that points to it.
        for (CertRow row : certRows) {
            if (row.issuerCertificateName() == null) {
                continue;
            }
            Long certId = idByName.get(row.nombre().toLowerCase(Locale.ROOT));
            Long issuerId = idByName.get(row.issuerCertificateName().toLowerCase(Locale.ROOT));
            Certificate cert = certificateRepository.findById(certId).orElseThrow();
            cert.setIssuerCertificateId(issuerId);
            certificateRepository.save(cert);
        }

        for (LinkRow link : linkRows) {
            Long certId = idByName.get(link.certificateName().toLowerCase(Locale.ROOT));
            applicationAssetRepository.save(ApplicationAsset.builder()
                    .application(link.application())
                    .assetType(AssetCategory.CERTIFICATE)
                    .assetId(certId)
                    .locationType(link.locationType())
                    .isPrimary(link.isPrimary())
                    .build());
        }

        return new BulkImportResult(true, certRows.size(), linkRows.size(), List.of());
    }

    // ---- Small parsing helpers --------------------------------------------------------------

    private record CertRow(int excelRow, String nombre, String alias, AssetType certificateType,
                            String commonName, String subject, String issuer, String issuerCertificateName,
                            String serialNumber, String algorithm, Integer keySize, LocalDate issueDate,
                            LocalDate expirationDate, Environment environment, Team team, String status,
                            String lastChangeReference, String notes) {}

    private record LinkRow(int excelRow, String certificateName, Application application,
                            LocationType locationType, boolean isPrimary) {}

    // Carries a human-readable message up to the row's catch block; never escapes this class.
    private static class RowValidationException extends RuntimeException {
        RowValidationException(String message) {
            super(message);
        }
    }

    private Map<String, CertRow> indexByName(List<CertRow> rows) {
        Map<String, CertRow> map = new HashMap<>();
        for (CertRow row : rows) {
            map.put(row.nombre().toLowerCase(Locale.ROOT), row);
        }
        return map;
    }

    /** Header name (trimmed, "*" stripped, lower-cased) -&gt; column index, read from row 0. */
    private Map<String, Integer> headerIndex(Sheet sheet) {
        Map<String, Integer> map = new LinkedHashMap<>();
        Row header = sheet.getRow(0);
        if (header == null) {
            return map;
        }
        for (Cell cell : header) {
            String raw = rawString(cell);
            if (raw == null || raw.isBlank()) {
                continue;
            }
            map.put(raw.trim().replace("*", "").toLowerCase(Locale.ROOT), cell.getColumnIndex());
        }
        return map;
    }

    private boolean isBlankRow(Row row, Map<String, Integer> headers) {
        if (row == null) {
            return true;
        }
        for (Integer col : headers.values()) {
            if (str(row, col) != null) {
                return false;
            }
        }
        return true;
    }

    private String str(Row row, Map<String, Integer> headers, String column) {
        Integer col = headers.get(column);
        return col == null ? null : str(row, col);
    }

    private String str(Row row, int col) {
        return rawString(row.getCell(col));
    }

    private String rawString(Cell cell) {
        if (cell == null) {
            return null;
        }
        String value = switch (cell.getCellType()) {
            case STRING -> cell.getStringCellValue();
            case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
            case NUMERIC -> {
                if (DateUtil.isCellDateFormatted(cell)) {
                    yield cell.getLocalDateTimeCellValue().toLocalDate().toString();
                }
                double d = cell.getNumericCellValue();
                yield d == Math.floor(d) && !Double.isInfinite(d) ? String.valueOf((long) d) : String.valueOf(d);
            }
            case FORMULA -> cell.getStringCellValue();
            default -> null;
        };
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private Integer intCell(Row row, Map<String, Integer> headers, String column) {
        String value = str(row, headers, column);
        if (value == null) {
            return null;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new RowValidationException("'" + column + "' debe ser un número entero, se recibió '" + value + "'.");
        }
    }

    private LocalDate dateCell(Row row, Map<String, Integer> headers, String column) {
        String value = str(row, headers, column);
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw new RowValidationException("'" + column + "' debe ser una fecha válida (AAAA-MM-DD), se recibió '" + value + "'.");
        }
    }

    private LocalDate requiredDate(Row row, Map<String, Integer> headers, String column) {
        LocalDate date = dateCell(row, headers, column);
        if (date == null) {
            throw new RowValidationException("'" + column + "' es obligatorio.");
        }
        return date;
    }

    private boolean requiredBoolean(String value, String column) {
        if (value == null) {
            throw new RowValidationException("'" + column + "' es obligatorio (TRUE o FALSE).");
        }
        if (value.equalsIgnoreCase("TRUE")) {
            return true;
        }
        if (value.equalsIgnoreCase("FALSE")) {
            return false;
        }
        throw new RowValidationException("'" + column + "' debe ser TRUE o FALSE, se recibió '" + value + "'.");
    }

    private String required(String value, String column) {
        if (value == null) {
            throw new RowValidationException("'" + column + "' es obligatorio.");
        }
        return value;
    }

    private interface Lookup<T> {
        Optional<T> find(String key);
    }

    private <T> T optionalLookup(String value, Lookup<T> lookup, String column, String notFoundMessage) {
        if (value == null) {
            return null;
        }
        return lookup.find(value).orElseThrow(() ->
                new RowValidationException(notFoundMessage + " '" + value + "' (columna '" + column + "')."));
    }

    private <T> T requiredLookup(String value, String column, Lookup<T> lookup, String notFoundMessage) {
        if (value == null) {
            throw new RowValidationException("'" + column + "' es obligatorio.");
        }
        return lookup.find(value).orElseThrow(() ->
                new RowValidationException(notFoundMessage + " '" + value + "' (columna '" + column + "')."));
    }
}
