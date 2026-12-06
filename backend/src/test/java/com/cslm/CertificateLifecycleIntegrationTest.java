package com.cslm;

import com.cslm.domain.*;
import com.cslm.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Exercises the acceptance flow from CLAUDE.md section 26: create application, environment,
 * certificate, link them, read it back, update its expiration and confirm the change is audited.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CertificateLifecycleIntegrationTest {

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
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private String token;

    @BeforeEach
    void setUp() {
        Role adminRole = roleRepository.findByName("ADMIN")
                .orElseGet(() -> roleRepository.save(Role.builder().name("ADMIN").description("Admin").build()));

        if (userRepository.findByUsername("it-admin").isEmpty()) {
            userRepository.save(User.builder()
                    .username("it-admin")
                    .email("it-admin@cslm.example.com")
                    .fullName("IT Admin")
                    .passwordHash(passwordEncoder.encode("Test123!"))
                    .active(true)
                    .roles(Set.of(adminRole))
                    .build());
        }

        ResponseEntity<Map> loginResponse = restTemplate.postForEntity(
                url("/api/auth/login"),
                Map.of("username", "it-admin", "password", "Test123!"),
                Map.class);
        assertThat(loginResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        token = (String) loginResponse.getBody().get("token");
        assertThat(token).isNotBlank();
    }

    @Test
    void fullLifecycleFlow() {
        // 1. Create application
        Map<String, Object> appPayload = Map.of(
                "name", "Test Banking App", "code", "TEST-APP-" + System.nanoTime(),
                "criticality", "HIGH", "status", "ACTIVE");
        ResponseEntity<Map> appResponse = postJson("/api/applications", appPayload);
        assertThat(appResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Long applicationId = ((Number) appResponse.getBody().get("id")).longValue();

        // 2. Create environment
        Map<String, Object> envPayload = Map.of("name", "Production IT", "code", "PROD-IT-" + System.nanoTime());
        ResponseEntity<Map> envResponse = postJson("/api/environments", envPayload);
        assertThat(envResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Long environmentId = ((Number) envResponse.getBody().get("id")).longValue();

        // 3. Register certificate
        Map<String, Object> certPayload = Map.of(
                "name", "it-test-cert",
                "expirationDate", LocalDate.now().plusDays(15).toString(),
                "environmentId", environmentId,
                "applicationLinks", List.of(Map.of("applicationId", applicationId)));
        ResponseEntity<Map> certResponse = postJson("/api/certificates", certPayload);
        assertThat(certResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Long certificateId = ((Number) certResponse.getBody().get("id")).longValue();

        // 4/5. Certificate should already be associated to the application and environment
        assertThat((List) certResponse.getBody().get("applications")).hasSize(1);
        assertThat(certResponse.getBody().get("semaphoreStatus")).isEqualTo("ORANGE"); // 15 days remaining

        // 7/8/9. Consult it from Certificates and verify expiration + semaphore
        ResponseEntity<Map> getResponse = getJson("/api/certificates/" + certificateId);
        assertThat(getResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(getResponse.getBody().get("daysRemaining")).isEqualTo(15);

        // 10/11. Open the dependency graph: Certificate -> Application
        ResponseEntity<Map> graphResponse = getJson("/api/certificates/" + certificateId + "/dependencies");
        assertThat(graphResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<Map<String, Object>> nodes = (List<Map<String, Object>>) graphResponse.getBody().get("nodes");
        assertThat(nodes).anyMatch(n -> "APPLICATION".equals(n.get("type")));

        // 12/13. Open the application and see Certificates + Secrets grouped by environment
        ResponseEntity<Map> assetsResponse = getJson("/api/applications/" + applicationId + "/assets");
        assertThat(assetsResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<Map<String, Object>> environments = (List<Map<String, Object>>) assetsResponse.getBody().get("environments");
        assertThat(environments).hasSize(1);

        // 14. Modify the expiration date
        Map<String, Object> updatePayload = Map.of(
                "name", "it-test-cert",
                "expirationDate", LocalDate.now().plusDays(200).toString(),
                "environmentId", environmentId);
        HttpHeaders headers = authHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<Map> updateResponse = restTemplate.exchange(
                url("/api/certificates/" + certificateId), HttpMethod.PUT,
                new HttpEntity<>(updatePayload, headers), Map.class);
        assertThat(updateResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(updateResponse.getBody().get("semaphoreStatus")).isEqualTo("GREEN");

        // 15. Registered in audit log
        ResponseEntity<Map> auditResponse = getJson("/api/audit-log?entityName=Certificate&entityId=" + certificateId);
        assertThat(auditResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<Map<String, Object>> auditEntries = (List<Map<String, Object>>) auditResponse.getBody().get("content");
        assertThat(auditEntries).anyMatch(e -> "expirationDate".equals(e.get("fieldName")));

        // 16/17/18. Trigger a manual test notification and confirm it is recorded in history
        Map<String, Object> testNotificationPayload = Map.of("assetType", "CERTIFICATE", "assetId", certificateId);
        ResponseEntity<Map> notificationResponse = postJson("/api/notifications/test", testNotificationPayload);
        assertThat(notificationResponse.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<Map> historyResponse = getJson("/api/notifications");
        assertThat(historyResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<Map<String, Object>> historyEntries = (List<Map<String, Object>>) historyResponse.getBody().get("content");
        assertThat(historyEntries).anyMatch(e -> certificateId.equals(((Number) e.get("assetId")).longValue()));
    }

    @Test
    void updatingCertificateKeepingSameApplicationDoesNotThrowDuplicateKey() {
        Map<String, Object> appPayload = Map.of(
                "name", "Dup Key App", "code", "DUP-APP-" + System.nanoTime(),
                "criticality", "HIGH", "status", "ACTIVE");
        Long applicationId = ((Number) postJson("/api/applications", appPayload).getBody().get("id")).longValue();

        Map<String, Object> envPayload = Map.of("name", "Dup Env", "code", "DUP-ENV-" + System.nanoTime());
        Long environmentId = ((Number) postJson("/api/environments", envPayload).getBody().get("id")).longValue();

        Map<String, Object> certPayload = Map.of(
                "name", "dup-key-cert",
                "expirationDate", LocalDate.now().plusDays(15).toString(),
                "environmentId", environmentId,
                "applicationLinks", List.of(Map.of("applicationId", applicationId)));
        Long certificateId = ((Number) postJson("/api/certificates", certPayload).getBody().get("id")).longValue();

        // Re-sending the same application link on update used to fail with a duplicate-key
        // error, because the old link was deleted and the identical new link re-inserted in
        // the same transaction without an intervening flush.
        Map<String, Object> updatePayload = Map.of(
                "name", "dup-key-cert",
                "expirationDate", LocalDate.now().plusDays(200).toString(),
                "environmentId", environmentId,
                "applicationLinks", List.of(Map.of("applicationId", applicationId)));
        HttpHeaders headers = authHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<Map> updateResponse = restTemplate.exchange(
                url("/api/certificates/" + certificateId), HttpMethod.PUT,
                new HttpEntity<>(updatePayload, headers), Map.class);

        assertThat(updateResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat((List) updateResponse.getBody().get("applications")).hasSize(1);
    }

    @Test
    void creatingACertificateWithTheSameSerialNumberAndIssuerAsAnExistingOneIsRejected() {
        Map<String, Object> envPayload = Map.of("name", "Dup Serial Env", "code", "DUP-SERIAL-ENV-" + System.nanoTime());
        Long environmentId = ((Number) postJson("/api/environments", envPayload).getBody().get("id")).longValue();

        Map<String, Object> firstPayload = Map.of(
                "name", "original-cert",
                "serialNumber", "AA:BB:CC:11",
                "issuer", "Example Issuing CA",
                "expirationDate", LocalDate.now().plusDays(90).toString(),
                "environmentId", environmentId);
        ResponseEntity<Map> firstResponse = postJson("/api/certificates", firstPayload);
        assertThat(firstResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        // Same serial_number + issuer (different case, different name) - it's the same
        // physical certificate, so this must be rejected rather than creating a duplicate.
        Map<String, Object> duplicatePayload = Map.of(
                "name", "duplicate-cert",
                "serialNumber", "aa:bb:cc:11",
                "issuer", "example issuing ca",
                "expirationDate", LocalDate.now().plusDays(120).toString(),
                "environmentId", environmentId);
        ResponseEntity<Map> duplicateResponse = postJson("/api/certificates", duplicatePayload);

        assertThat(duplicateResponse.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat((String) duplicateResponse.getBody().get("error")).contains("serial_number").contains("issuer");
    }

    @Test
    void deletingCertificateIsLogicalNotPhysical() {
        Map<String, Object> envPayload = Map.of("name", "Delete Env", "code", "DEL-ENV-" + System.nanoTime());
        Long environmentId = ((Number) postJson("/api/environments", envPayload).getBody().get("id")).longValue();

        String certName = "delete-test-cert-" + System.nanoTime();
        Map<String, Object> certPayload = Map.of(
                "name", certName,
                "expirationDate", LocalDate.now().plusDays(30).toString(),
                "environmentId", environmentId);
        Long certificateId = ((Number) postJson("/api/certificates", certPayload).getBody().get("id")).longValue();

        HttpHeaders headers = authHeaders();
        ResponseEntity<Void> deleteResponse = restTemplate.exchange(
                url("/api/certificates/" + certificateId), HttpMethod.DELETE, new HttpEntity<>(headers), Void.class);
        assertThat(deleteResponse.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        // The API treats it as gone...
        assertThat(getJson("/api/certificates/" + certificateId).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        ResponseEntity<Map> searchResponse = getJson("/api/certificates?search=" + certName);
        assertThat((List) searchResponse.getBody().get("content")).isEmpty();

        // ...but the row is still physically in the table, just flagged as deleted.
        Boolean deletedFlag = jdbcTemplate.queryForObject(
                "SELECT deleted FROM certificates WHERE id = ?", Boolean.class, certificateId);
        assertThat(deletedFlag).isTrue();
    }

    private ResponseEntity<Map> postJson(String path, Object payload) {
        HttpHeaders headers = authHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return restTemplate.postForEntity(url(path), new HttpEntity<>(payload, headers), Map.class);
    }

    private ResponseEntity<Map> getJson(String path) {
        HttpHeaders headers = authHeaders();
        return restTemplate.exchange(url(path), HttpMethod.GET, new HttpEntity<>(headers), Map.class);
    }

    private HttpHeaders authHeaders() {
        HttpHeaders headers = new HttpHeaders();
        if (token != null) {
            headers.setBearerAuth(token);
        }
        return headers;
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
