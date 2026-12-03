package com.cslm;

import com.cslm.domain.Role;
import com.cslm.domain.User;
import com.cslm.repository.RoleRepository;
import com.cslm.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Exercises the /export endpoints added for activity 9 (report export): certificates,
 * secrets and the dashboard's "proximos vencimientos" list, each as a downloadable CSV
 * built from the exact same filtered data the regular list endpoints return.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ExportIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private UserRepository userRepository;
    @Autowired
    private RoleRepository roleRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;

    private String token;
    private String viewerToken;
    private String operatorToken;
    private String uniqueSuffix;
    private Long applicationId;
    private Long environmentId;

    @BeforeEach
    void setUp() {
        Role adminRole = roleRepository.findByName("ADMIN")
                .orElseGet(() -> roleRepository.save(Role.builder().name("ADMIN").description("Admin").build()));
        Role viewerRole = roleRepository.findByName("VIEWER")
                .orElseGet(() -> roleRepository.save(Role.builder().name("VIEWER").description("Viewer").build()));
        Role operatorRole = roleRepository.findByName("OPERATOR")
                .orElseGet(() -> roleRepository.save(Role.builder().name("OPERATOR").description("Operator").build()));

        token = ensureUserAndLogin("export-admin", "Export Admin", Set.of(adminRole));
        viewerToken = ensureUserAndLogin("export-viewer", "Export Viewer", Set.of(viewerRole));
        operatorToken = ensureUserAndLogin("export-operator", "Export Operator", Set.of(operatorRole));

        uniqueSuffix = String.valueOf(System.nanoTime());

        Map<String, Object> appPayload = Map.of(
                "name", "Export Test App " + uniqueSuffix, "code", "EXP-APP-" + uniqueSuffix,
                "criticality", "HIGH", "status", "ACTIVE");
        applicationId = ((Number) postJson("/api/applications", appPayload).getBody().get("id")).longValue();

        Map<String, Object> envPayload = Map.of("name", "Export Env " + uniqueSuffix, "code", "EXP-ENV-" + uniqueSuffix);
        environmentId = ((Number) postJson("/api/environments", envPayload).getBody().get("id")).longValue();
    }

    @Test
    void certificatesExportIsAWellFormedCsvWithProperEscaping() {
        String certName = "export-cert-" + uniqueSuffix;
        Map<String, Object> certPayload = Map.of(
                "name", certName,
                "expirationDate", LocalDate.now().plusDays(30).toString(),
                "environmentId", environmentId,
                "notes", "Contains, a comma and a \"quote\"",
                "applicationLinks", List.of(Map.of("applicationId", applicationId)));
        postJson("/api/certificates", certPayload);

        ResponseEntity<byte[]> response = exportWithAdminToken("/api/certificates/export?search=" + certName);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getContentType().toString()).contains("text/csv");
        assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION))
                .contains("attachment").contains("certificates_").contains(".csv");

        byte[] body = response.getBody();
        assertThat(body[0] & 0xFF).isEqualTo(0xEF); // UTF-8 BOM, byte 1/3
        assertThat(body[1] & 0xFF).isEqualTo(0xBB);
        assertThat(body[2] & 0xFF).isEqualTo(0xBF);

        String csv = new String(body, StandardCharsets.UTF_8);
        String[] lines = csv.replace("﻿", "").split("\r\n");
        assertThat(lines[0]).isEqualTo("ID,Nombre,Alias,Tipo,Common Name,Subject,Issuer,Serial Number,Algoritmo,"
                + "Tamaño de clave,Fecha de emisión,Fecha de vencimiento,Días restantes,Semáforo,Estado,Ambiente,"
                + "Equipo responsable,Aplicaciones,Referencia de cambio,Notas,Creado,Actualizado");
        assertThat(lines).hasSize(2); // header + exactly the one certificate matching the search
        assertThat(lines[1]).contains(certName);
        assertThat(lines[1]).contains("Export Test App " + uniqueSuffix);
        assertThat(lines[1]).contains("\"Contains, a comma and a \"\"quote\"\"\"");
    }

    @Test
    void secretsExportNeverLeaksASecretValueAndOnlyContainsMetadataFields() {
        String secretName = "export-secret-" + uniqueSuffix;
        Map<String, Object> secretPayload = Map.of(
                "name", secretName,
                "environmentId", environmentId,
                "secretReference", "vault/path/to/secret",
                "applicationLinks", List.of(Map.of("applicationId", applicationId)));
        postJson("/api/secrets", secretPayload);

        ResponseEntity<byte[]> response = exportWithAdminToken("/api/secrets/export?search=" + secretName);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        String csv = new String(response.getBody(), StandardCharsets.UTF_8).replace("﻿", "");
        String[] lines = csv.split("\r\n");
        assertThat(lines[0]).isEqualTo("ID,Nombre,Tipo,Descripción,Sistema de almacenamiento,Referencia,Ambiente,"
                + "Equipo responsable,Fecha de vencimiento,Días restantes,Semáforo,Estado,Aplicaciones,Notas,Creado,"
                + "Actualizado");
        assertThat(lines[1]).contains(secretName).contains("vault/path/to/secret")
                .contains("Export Test App " + uniqueSuffix);
    }

    @Test
    void dashboardExpiringExportListsAssetsWithinTheRequestedHorizon() {
        String certName = "export-dashboard-cert-" + uniqueSuffix;
        Map<String, Object> certPayload = Map.of(
                "name", certName,
                "expirationDate", LocalDate.now().plusDays(10).toString(),
                "environmentId", environmentId,
                "applicationLinks", List.of(Map.of("applicationId", applicationId)));
        postJson("/api/certificates", certPayload);

        ResponseEntity<byte[]> response = exportWithAdminToken("/api/dashboard/expiring/export?withinDays=365");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).contains("proximos_vencimientos");
        String csv = new String(response.getBody(), StandardCharsets.UTF_8).replace("﻿", "");
        assertThat(csv).contains("Activo,Tipo,Aplicación(es),Ambiente,Equipo responsable,Vencimiento,"
                + "Días restantes,Semáforo");
        assertThat(csv).contains(certName).contains("CERTIFICATE").contains("Export Test App " + uniqueSuffix);
    }

    private String ensureUserAndLogin(String username, String fullName, Set<Role> roles) {
        if (userRepository.findByUsername(username).isEmpty()) {
            userRepository.save(User.builder()
                    .username(username)
                    .email(username + "@cslm.example.com")
                    .fullName(fullName)
                    .passwordHash(passwordEncoder.encode("Test123!"))
                    .active(true)
                    .roles(roles)
                    .build());
        }
        ResponseEntity<Map> loginResponse = restTemplate.postForEntity(
                url("/api/auth/login"), Map.of("username", username, "password", "Test123!"), Map.class);
        assertThat(loginResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        return (String) loginResponse.getBody().get("token");
    }

    @Test
    void exportEndpointsAreRejectedForViewerAndOperatorRoles() {
        for (String nonAdminToken : List.of(viewerToken, operatorToken)) {
            HttpHeaders headers = new HttpHeaders();
            headers.setBearerAuth(nonAdminToken);
            HttpEntity<Void> entity = new HttpEntity<>(headers);

            assertThat(restTemplate.exchange(url("/api/certificates/export"), HttpMethod.GET, entity, String.class)
                    .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(restTemplate.exchange(url("/api/secrets/export"), HttpMethod.GET, entity, String.class)
                    .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(restTemplate.exchange(url("/api/dashboard/expiring/export"), HttpMethod.GET, entity, String.class)
                    .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        }
    }

    private ResponseEntity<Map> postJson(String path, Object payload) {
        HttpHeaders headers = authHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return restTemplate.postForEntity(url(path), new HttpEntity<>(payload, headers), Map.class);
    }

    private ResponseEntity<byte[]> exportWithAdminToken(String path) {
        return restTemplate.exchange(url(path), HttpMethod.GET, new HttpEntity<>(authHeaders()), byte[].class);
    }

    private HttpHeaders authHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return headers;
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
