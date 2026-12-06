package com.cslm.service;

import com.cslm.audit.AuditService;
import com.cslm.domain.*;
import com.cslm.dto.BulkImportDtos.BulkImportResult;
import com.cslm.exception.BadRequestException;
import com.cslm.repository.*;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Builds the two-sheet workbook shape of CSLM_Plantilla_Carga_Certificados.xlsx in memory
 * (see docs/import-template) and feeds it straight to the service, with every lookup
 * repository mocked - the interesting behavior here is the file parsing/validation/linking,
 * not JPA.
 */
class CertificateBulkImportServiceTest {

    private final AssetTypeRepository assetTypeRepository = mock(AssetTypeRepository.class);
    private final EnvironmentRepository environmentRepository = mock(EnvironmentRepository.class);
    private final TeamRepository teamRepository = mock(TeamRepository.class);
    private final ApplicationRepository applicationRepository = mock(ApplicationRepository.class);
    private final LocationTypeRepository locationTypeRepository = mock(LocationTypeRepository.class);
    private final CertificateRepository certificateRepository = mock(CertificateRepository.class);
    private final ApplicationAssetRepository applicationAssetRepository = mock(ApplicationAssetRepository.class);
    private final AuditService auditService = mock(AuditService.class);

    private final CertificateBulkImportService service = new CertificateBulkImportService(
            assetTypeRepository, environmentRepository, teamRepository, applicationRepository,
            locationTypeRepository, certificateRepository, applicationAssetRepository, auditService);

    private final Environment production = Environment.builder().id(1L).name("Production").code("PRODUCCION").build();
    private final Application corpBank = Application.builder().id(10L).name("Corporate Banking").code("CORP-BANK").build();
    private final LocationType openshift = LocationType.builder().id(100L).code("OPENSHIFT").name("OpenShift").build();

    @Test
    void importsCertificatesAndApplicationLinksFromBothSheets() throws IOException {
        when(environmentRepository.findByCodeIgnoreCase("PRODUCCION")).thenReturn(Optional.of(production));
        when(applicationRepository.findByCodeIgnoreCase("CORP-BANK")).thenReturn(Optional.of(corpBank));
        when(locationTypeRepository.findByCodeIgnoreCase("OPENSHIFT")).thenReturn(Optional.of(openshift));
        when(certificateRepository.save(any(Certificate.class))).thenAnswer(inv -> {
            Certificate c = inv.getArgument(0);
            if (c.getId() == null) {
                c.setId(c.getName().equals("api-prod") ? 500L : 501L);
            }
            return c;
        });
        when(certificateRepository.findById(500L)).thenReturn(Optional.of(
                Certificate.builder().id(500L).name("api-prod").build()));

        MockMultipartFile file = buildWorkbook(
                List.of(certRow("api-prod", "PRODUCCION", "2027-04-20", "ACTIVE", null)),
                List.of(linkRow("api-prod", "CORP-BANK", "OPENSHIFT", "TRUE")));

        BulkImportResult result = service.importWorkbook(file);

        assertThat(result.success()).isTrue();
        assertThat(result.certificatesCreated()).isEqualTo(1);
        assertThat(result.applicationLinksCreated()).isEqualTo(1);
        assertThat(result.errors()).isEmpty();

        verify(certificateRepository, times(1)).save(argThat(c -> "api-prod".equals(c.getName())));
        verify(auditService).logCreate("Certificate", 500L);
        verify(applicationAssetRepository).save(argThat(aa ->
                aa.getAssetId().equals(500L) && aa.getApplication() == corpBank &&
                        aa.getLocationType() == openshift && aa.getIsPrimary()));
    }

    @Test
    void resolvesIssuerCertificateReferenceWithinTheSameFile() throws IOException {
        when(environmentRepository.findByCodeIgnoreCase("PRODUCCION")).thenReturn(Optional.of(production));
        when(certificateRepository.save(any(Certificate.class))).thenAnswer(inv -> {
            Certificate c = inv.getArgument(0);
            if (c.getId() == null) {
                c.setId(c.getName().equals("internal-intermediate-ca") ? 600L : 601L);
            }
            return c;
        });
        when(certificateRepository.findById(601L)).thenReturn(Optional.of(
                Certificate.builder().id(601L).name("leaf-cert").build()));

        // The issuer row is listed AFTER the certificate it issues, mirroring the template's
        // own example (mobile-qa issued by internal-intermediate-ca) - resolution must not
        // depend on sheet order.
        MockMultipartFile file = buildWorkbook(
                List.of(
                        certRow("leaf-cert", "PRODUCCION", "2027-01-01", "ACTIVE", "internal-intermediate-ca"),
                        certRow("internal-intermediate-ca", "PRODUCCION", "2026-12-25", "ACTIVE", null)),
                List.of());

        BulkImportResult result = service.importWorkbook(file);

        assertThat(result.success()).isTrue();
        assertThat(result.certificatesCreated()).isEqualTo(2);

        verify(certificateRepository).save(argThat(c -> c.getId() != null && c.getId().equals(601L)
                && Long.valueOf(600L).equals(c.getIssuerCertificateId())));
    }

    @Test
    void rejectsTheWholeFileWhenARequiredColumnIsMissing() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("Certificados");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("nombre*");
            // "fecha_vencimiento*", "ambiente*" and "estado_operativo*" are missing entirely.
            Row data = sheet.createRow(1);
            data.createCell(0).setCellValue("api-prod");

            MockMultipartFile file = toMultipartFile(workbook);
            BulkImportResult result = service.importWorkbook(file);

            assertThat(result.success()).isFalse();
            assertThat(result.errors()).hasSize(1);
            assertThat(result.errors().get(0).message()).contains("fecha_vencimiento", "ambiente", "estado_operativo");
            verify(certificateRepository, never()).save(any());
        }
    }

    @Test
    void rejectsTheWholeFileAndListsEveryRowProblemWithoutPersistingAnything() throws IOException {
        when(environmentRepository.findByCodeIgnoreCase("PRODUCCION")).thenReturn(Optional.of(production));
        when(environmentRepository.findByCodeIgnoreCase("NOPE")).thenReturn(Optional.empty());

        MockMultipartFile file = buildWorkbook(
                List.of(
                        certRow("good-cert", "PRODUCCION", "2027-01-01", "ACTIVE", null),
                        certRow("bad-env-cert", "NOPE", "2027-01-01", "ACTIVE", null),
                        certRow("bad-status-cert", "PRODUCCION", "2027-01-01", "WRONG_STATUS", null)),
                List.of(linkRow("missing-cert", "CORP-BANK", "", "TRUE")));

        BulkImportResult result = service.importWorkbook(file);

        assertThat(result.success()).isFalse();
        assertThat(result.certificatesCreated()).isZero();
        assertThat(result.errors()).hasSize(3);
        assertThat(result.errors()).anyMatch(e -> e.message().contains("NOPE"));
        assertThat(result.errors()).anyMatch(e -> e.message().contains("WRONG_STATUS"));
        assertThat(result.errors()).anyMatch(e -> e.message().contains("missing-cert"));
        verify(certificateRepository, never()).save(any());
        verify(applicationAssetRepository, never()).save(any());
    }

    @Test
    void rejectsADuplicateCertificateNameWithinTheSheet() throws IOException {
        when(environmentRepository.findByCodeIgnoreCase("PRODUCCION")).thenReturn(Optional.of(production));

        MockMultipartFile file = buildWorkbook(
                List.of(
                        certRow("dup-cert", "PRODUCCION", "2027-01-01", "ACTIVE", null),
                        certRow("dup-cert", "PRODUCCION", "2027-06-01", "ACTIVE", null)),
                List.of());

        BulkImportResult result = service.importWorkbook(file);

        assertThat(result.success()).isFalse();
        assertThat(result.errors()).anyMatch(e -> e.message().contains("repetido"));
    }

    @Test
    void rejectsTwoRowsInTheSameFileSharingSerialNumberAndIssuer() throws IOException {
        when(environmentRepository.findByCodeIgnoreCase("PRODUCCION")).thenReturn(Optional.of(production));

        // Different name, different case on issuer, but same serial_number + issuer -
        // it's the same physical certificate.
        MockMultipartFile file = buildWorkbook(
                List.of(
                        certRow("cert-a", "PRODUCCION", "2027-01-01", "ACTIVE", null, "DigiCert Global CA", "SN-123"),
                        certRow("cert-b", "PRODUCCION", "2027-06-01", "ACTIVE", null, "digicert global ca", "sn-123")),
                List.of());

        BulkImportResult result = service.importWorkbook(file);

        assertThat(result.success()).isFalse();
        assertThat(result.errors()).anyMatch(e -> e.rowNumber() == 3 && e.message().contains("fila 2"));
        verify(certificateRepository, never()).save(any());
    }

    @Test
    void rejectsARowThatDuplicatesACertificateAlreadyInCslm() throws IOException {
        when(environmentRepository.findByCodeIgnoreCase("PRODUCCION")).thenReturn(Optional.of(production));
        when(certificateRepository.findBySerialNumberIgnoreCaseAndIssuerIgnoreCase("SN-999", "Existing CA"))
                .thenReturn(List.of(Certificate.builder().id(42L).name("already-here").build()));

        MockMultipartFile file = buildWorkbook(
                List.of(certRow("new-cert", "PRODUCCION", "2027-01-01", "ACTIVE", null, "Existing CA", "SN-999")),
                List.of());

        BulkImportResult result = service.importWorkbook(file);

        assertThat(result.success()).isFalse();
        assertThat(result.errors()).anyMatch(e -> e.message().contains("Ya existe en CSLM"));
        verify(certificateRepository, never()).save(any());
    }

    @Test
    void rejectsAFileMissingTheCertificatesSheetEntirely() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            workbook.createSheet("OtraHoja");
            MockMultipartFile file = toMultipartFile(workbook);

            assertThatThrownBy(() -> service.importWorkbook(file))
                    .isInstanceOf(BadRequestException.class)
                    .hasMessageContaining("Certificados");
        }
    }

    // Guards docs/import-template/CSLM_Ejemplo_Carga_Certificados.xlsx against drift: it
    // must always import cleanly against a database that only has the seed data from
    // V2__seed_data.sql (the environments/teams/applications/location types stubbed below
    // mirror that seed exactly), since that's the whole point of a ready-to-try example file.
    @Test
    void theShippedExampleFileImportsCleanlyAgainstSeedData() throws IOException {
        when(environmentRepository.findByCodeIgnoreCase("PRODUCCION"))
                .thenReturn(Optional.of(Environment.builder().id(1L).code("PRODUCCION").build()));
        when(environmentRepository.findByCodeIgnoreCase("LAB_PROYECTOS"))
                .thenReturn(Optional.of(Environment.builder().id(2L).code("LAB_PROYECTOS").build()));

        when(teamRepository.findByNameIgnoreCase("Core Banking"))
                .thenReturn(Optional.of(Team.builder().id(1L).name("Core Banking").build()));
        when(teamRepository.findByNameIgnoreCase("Payments Engineering"))
                .thenReturn(Optional.of(Team.builder().id(2L).name("Payments Engineering").build()));
        when(teamRepository.findByNameIgnoreCase("Platform Security"))
                .thenReturn(Optional.of(Team.builder().id(3L).name("Platform Security").build()));
        when(teamRepository.findByNameIgnoreCase("Treasury IT"))
                .thenReturn(Optional.of(Team.builder().id(4L).name("Treasury IT").build()));

        when(applicationRepository.findByCodeIgnoreCase("CORP-BANK"))
                .thenReturn(Optional.of(Application.builder().id(1L).code("CORP-BANK").build()));
        when(applicationRepository.findByCodeIgnoreCase("MOB-BANK"))
                .thenReturn(Optional.of(Application.builder().id(2L).code("MOB-BANK").build()));
        when(applicationRepository.findByCodeIgnoreCase("PAYMENTS"))
                .thenReturn(Optional.of(Application.builder().id(3L).code("PAYMENTS").build()));
        when(applicationRepository.findByCodeIgnoreCase("TREASURY"))
                .thenReturn(Optional.of(Application.builder().id(4L).code("TREASURY").build()));

        when(locationTypeRepository.findByCodeIgnoreCase("OPENSHIFT"))
                .thenReturn(Optional.of(LocationType.builder().id(1L).code("OPENSHIFT").build()));
        when(locationTypeRepository.findByCodeIgnoreCase("F5"))
                .thenReturn(Optional.of(LocationType.builder().id(2L).code("F5").build()));
        when(locationTypeRepository.findByCodeIgnoreCase("LOAD_BALANCER"))
                .thenReturn(Optional.of(LocationType.builder().id(3L).code("LOAD_BALANCER").build()));
        when(locationTypeRepository.findByCodeIgnoreCase("API_GATEWAY"))
                .thenReturn(Optional.of(LocationType.builder().id(4L).code("API_GATEWAY").build()));
        when(locationTypeRepository.findByCodeIgnoreCase("VM"))
                .thenReturn(Optional.of(LocationType.builder().id(5L).code("VM").build()));

        when(assetTypeRepository.findByCategoryAndCodeIgnoreCase(AssetCategory.CERTIFICATE, "TLS_SERVER"))
                .thenReturn(Optional.of(AssetType.builder().id(1L).category(AssetCategory.CERTIFICATE).code("TLS_SERVER").build()));
        when(assetTypeRepository.findByCategoryAndCodeIgnoreCase(AssetCategory.CERTIFICATE, "CA_INTERMEDIATE"))
                .thenReturn(Optional.of(AssetType.builder().id(2L).category(AssetCategory.CERTIFICATE).code("CA_INTERMEDIATE").build()));

        AtomicLong nextId = new AtomicLong(1000L);
        when(certificateRepository.save(any(Certificate.class))).thenAnswer(inv -> {
            Certificate c = inv.getArgument(0);
            if (c.getId() == null) {
                c.setId(nextId.getAndIncrement());
            }
            return c;
        });
        when(certificateRepository.findById(any()))
                .thenAnswer(inv -> Optional.of(Certificate.builder().id(inv.getArgument(0)).build()));

        // Relies on Gradle's default test working directory (the module dir, "backend/").
        byte[] bytes = Files.readAllBytes(Path.of("..", "docs", "import-template", "CSLM_Ejemplo_Carga_Certificados.xlsx"));
        MockMultipartFile file = new MockMultipartFile("file", "CSLM_Ejemplo_Carga_Certificados.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes);

        BulkImportResult result = service.importWorkbook(file);

        assertThat(result.errors()).isEmpty();
        assertThat(result.success()).isTrue();
        assertThat(result.certificatesCreated()).isEqualTo(5);
        assertThat(result.applicationLinksCreated()).isEqualTo(5);
    }

    @Test
    void rejectsAnEmptyUpload() {
        MockMultipartFile empty = new MockMultipartFile("file", "plantilla.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[0]);

        assertThatThrownBy(() -> service.importWorkbook(empty))
                .isInstanceOf(BadRequestException.class);
    }

    // ---- Helpers to build a workbook shaped like the template -------------------------------

    private record TemplateRow(String[] values) {}

    private TemplateRow certRow(String nombre, String ambiente, String fechaVencimiento, String estado, String certificadoEmisor) {
        return certRow(nombre, ambiente, fechaVencimiento, estado, certificadoEmisor, null, null);
    }

    private TemplateRow certRow(String nombre, String ambiente, String fechaVencimiento, String estado,
                                 String certificadoEmisor, String issuer, String serialNumber) {
        return new TemplateRow(new String[]{nombre, "", "", "", "", issuer, certificadoEmisor, serialNumber, "", "", "",
                fechaVencimiento, ambiente, "", estado, "", ""});
    }

    private TemplateRow linkRow(String nombreCertificado, String aplicacion, String ubicacion, String esPrimaria) {
        return new TemplateRow(new String[]{nombreCertificado, aplicacion, ubicacion, esPrimaria});
    }

    private MockMultipartFile buildWorkbook(List<TemplateRow> certRows, List<TemplateRow> linkRows) throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            writeSheet(workbook, "Certificados", new String[]{
                    "nombre*", "alias", "tipo_certificado", "common_name", "subject", "issuer",
                    "certificado_emisor", "serial_number", "algoritmo", "tamano_clave", "fecha_emision",
                    "fecha_vencimiento*", "ambiente*", "equipo", "estado_operativo*", "referencia_cambio", "notas"
            }, certRows);
            writeSheet(workbook, "Certificados_Aplicaciones", new String[]{
                    "nombre_certificado*", "aplicacion*", "ubicacion", "es_primaria*"
            }, linkRows);
            return toMultipartFile(workbook);
        }
    }

    private void writeSheet(XSSFWorkbook workbook, String name, String[] headers, List<TemplateRow> rows) {
        Sheet sheet = workbook.createSheet(name);
        Row header = sheet.createRow(0);
        for (int i = 0; i < headers.length; i++) {
            header.createCell(i).setCellValue(headers[i]);
        }
        for (int r = 0; r < rows.size(); r++) {
            Row row = sheet.createRow(r + 1);
            String[] values = rows.get(r).values();
            for (int i = 0; i < values.length; i++) {
                if (values[i] != null && !values[i].isEmpty()) {
                    row.createCell(i).setCellValue(values[i]);
                }
            }
        }
    }

    private MockMultipartFile toMultipartFile(XSSFWorkbook workbook) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        workbook.write(out);
        return new MockMultipartFile("file", "plantilla.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", out.toByteArray());
    }
}
