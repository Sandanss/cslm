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

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end flow for activity 8 (renewal workflow): request a renewal, walk it
 * through the state machine, complete it with a replacement certificate, and verify
 * the old certificate is marked REPLACED and disappears from the "needs attention"
 * views (dashboard expiring list) instead of only living as a log line.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AssetRenewalIntegrationTest {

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
    private Long environmentId;

    @BeforeEach
    void setUp() {
        Role adminRole = roleRepository.findByName("ADMIN")
                .orElseGet(() -> roleRepository.save(Role.builder().name("ADMIN").description("Admin").build()));

        if (userRepository.findByUsername("renewal-admin").isEmpty()) {
            userRepository.save(User.builder()
                    .username("renewal-admin")
                    .email("renewal-admin@cslm.example.com")
                    .fullName("Renewal Admin")
                    .passwordHash(passwordEncoder.encode("Test123!"))
                    .active(true)
                    .roles(Set.of(adminRole))
                    .build());
        }

        ResponseEntity<Map> loginResponse = restTemplate.postForEntity(
                url("/api/auth/login"), Map.of("username", "renewal-admin", "password", "Test123!"), Map.class);
        assertThat(loginResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        token = (String) loginResponse.getBody().get("token");

        String suffix = String.valueOf(System.nanoTime());
        Map<String, Object> envPayload = Map.of("name", "Renewal Env " + suffix, "code", "REN-ENV-" + suffix);
        environmentId = ((Number) postJson("/api/environments", envPayload).getBody().get("id")).longValue();
    }

    @Test
    void fullRenewalFlowReplacesTheOldCertificateAndRemovesItFromExpiringList() {
        String oldName = "renew-old-" + System.nanoTime();
        Long oldCertId = createCertificate(oldName, LocalDate.now().plusDays(10));

        // Before any renewal, it shows up as "about to expire".
        assertThat(expiringNames()).contains(oldName);

        // 1. Request a renewal.
        ResponseEntity<Map> requested = postJson("/api/certificates/" + oldCertId + "/renewals", notes("CHG-0001"));
        assertThat(requested.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(requested.getBody().get("status")).isEqualTo("REQUESTED");
        Long renewalId = ((Number) requested.getBody().get("id")).longValue();

        // A second renewal request on the same certificate while one is open must be rejected.
        ResponseEntity<Map> duplicate = postJson("/api/certificates/" + oldCertId + "/renewals", notes("dup"));
        assertThat(duplicate.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // 2. Walk it through the state machine.
        assertThat(transition(renewalId, "IN_PROGRESS").getBody().get("status")).isEqualTo("IN_PROGRESS");

        // An invalid jump (IN_PROGRESS -> REQUESTED) must be rejected.
        assertThat(putJson("/api/renewals/" + renewalId + "/status", Map.of("status", "REQUESTED")).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);

        // 3. Complete it with a brand-new certificate.
        String newName = "renew-new-" + System.nanoTime();
        Long newCertId = createCertificate(newName, LocalDate.now().plusDays(400));

        ResponseEntity<Map> completeResponse = putJson("/api/renewals/" + renewalId + "/complete",
                Map.of("newCertificateId", newCertId));
        assertThat(completeResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(completeResponse.getBody().get("status")).isEqualTo("COMPLETED");
        assertThat(((Number) completeResponse.getBody().get("newAssetId")).longValue()).isEqualTo(newCertId);

        // The old certificate is now REPLACED...
        assertThat(getJson("/api/certificates/" + oldCertId).getBody().get("status")).isEqualTo("REPLACED");

        // ...and no longer shows up as "about to expire", even though its own expiration
        // date would still put it there.
        assertThat(expiringNames()).doesNotContain(oldName).contains(newName);

        // The renewal history for the old certificate shows the completed renewal.
        ResponseEntity<List> history = restTemplate.exchange(url("/api/certificates/" + oldCertId + "/renewals"),
                HttpMethod.GET, new HttpEntity<>(authHeaders()), List.class);
        assertThat(history.getBody()).hasSize(1);
        assertThat(((Map) history.getBody().get(0)).get("status")).isEqualTo("COMPLETED");
    }

    @Test
    void completingWhileStillRequestedIsRejected() {
        Long certId = createCertificate("renew-guard-" + System.nanoTime(), LocalDate.now().plusDays(5));
        Long renewalId = ((Number) postJson("/api/certificates/" + certId + "/renewals", notes(null))
                .getBody().get("id")).longValue();

        Long otherCertId = createCertificate("renew-other-" + System.nanoTime(), LocalDate.now().plusDays(300));
        ResponseEntity<Map> response = putJson("/api/renewals/" + renewalId + "/complete",
                Map.of("newCertificateId", otherCertId));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    private Map<String, Object> notes(String notes) {
        Map<String, Object> body = new HashMap<>();
        body.put("notes", notes);
        return body;
    }

    private Long createCertificate(String name, LocalDate expirationDate) {
        Map<String, Object> payload = Map.of(
                "name", name, "expirationDate", expirationDate.toString(), "environmentId", environmentId);
        return ((Number) postJson("/api/certificates", payload).getBody().get("id")).longValue();
    }

    private ResponseEntity<Map> transition(Long renewalId, String status) {
        return putJson("/api/renewals/" + renewalId + "/status", Map.of("status", status));
    }

    private List<String> expiringNames() {
        ResponseEntity<List> response = restTemplate.exchange(
                url("/api/dashboard/expiring?withinDays=400"), HttpMethod.GET, new HttpEntity<>(authHeaders()), List.class);
        return response.getBody().stream().map(o -> (String) ((Map) o).get("name")).toList();
    }

    private ResponseEntity<Map> postJson(String path, Object payload) {
        HttpHeaders headers = authHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return restTemplate.postForEntity(url(path), new HttpEntity<>(payload, headers), Map.class);
    }

    private ResponseEntity<Map> putJson(String path, Object payload) {
        HttpHeaders headers = authHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return restTemplate.exchange(url(path), HttpMethod.PUT, new HttpEntity<>(payload, headers), Map.class);
    }

    private ResponseEntity<Map> getJson(String path) {
        return restTemplate.exchange(url(path), HttpMethod.GET, new HttpEntity<>(authHeaders()), Map.class);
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
