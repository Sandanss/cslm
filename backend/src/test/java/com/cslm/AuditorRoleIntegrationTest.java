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
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * AUDITOR: read access to everything in CSLM - including the audit log and the user list,
 * both normally ADMIN-only to read - but never any create/update/delete, anywhere. See the
 * @PreAuthorize changes on AuditLogController, UserController and the three CSV export
 * endpoints (certificates, secrets, dashboard).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AuditorRoleIntegrationTest {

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

    private String auditorToken;
    private String viewerToken;
    private Long environmentId;
    private Long certificateId;

    @BeforeEach
    void setUp() {
        Role auditorRole = roleRepository.findByName("AUDITOR")
                .orElseGet(() -> roleRepository.save(Role.builder().name("AUDITOR").description("Auditor").build()));
        Role viewerRole = roleRepository.findByName("VIEWER")
                .orElseGet(() -> roleRepository.save(Role.builder().name("VIEWER").description("Viewer").build()));
        Role adminRole = roleRepository.findByName("ADMIN")
                .orElseGet(() -> roleRepository.save(Role.builder().name("ADMIN").description("Admin").build()));

        auditorToken = ensureUserAndLogin("auditor-role-user", "Auditor User", Set.of(auditorRole));
        viewerToken = ensureUserAndLogin("auditor-role-viewer", "Viewer User", Set.of(viewerRole));
        String adminToken = ensureUserAndLogin("auditor-role-admin", "Admin User", Set.of(adminRole));

        String suffix = String.valueOf(System.nanoTime());
        Map<String, Object> envPayload = Map.of("name", "Auditor Env " + suffix, "code", "AUD-ENV-" + suffix);
        environmentId = ((Number) postJson(adminToken, "/api/environments", envPayload).getBody().get("id")).longValue();

        Map<String, Object> certPayload = Map.of(
                "name", "auditor-role-cert-" + suffix,
                "expirationDate", LocalDate.now().plusDays(30).toString(),
                "environmentId", environmentId);
        certificateId = ((Number) postJson(adminToken, "/api/certificates", certPayload).getBody().get("id")).longValue();
    }

    @Test
    void auditorCanReadTheAuditLogThatPlainViewerCannot() {
        assertThat(get(auditorToken, "/api/audit-log").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(get(viewerToken, "/api/audit-log").getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void auditorCanReadTheUserListThatPlainViewerCannot() {
        assertThat(get(auditorToken, "/api/admin/users").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(get(viewerToken, "/api/admin/users").getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void auditorCanExportCertificatesSecretsAndDashboardCsv() {
        assertThat(get(auditorToken, "/api/certificates/export").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(get(auditorToken, "/api/secrets/export").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(get(auditorToken, "/api/dashboard/expiring/export").getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void auditorCanReadOrdinaryDataLikeAnyAuthenticatedRole() {
        assertThat(get(auditorToken, "/api/certificates").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(get(auditorToken, "/api/certificates/" + certificateId).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(get(auditorToken, "/api/dashboard/summary").getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void auditorCannotCreateUpdateOrDeleteAnything() {
        HttpHeaders headers = authHeaders(auditorToken);
        headers.setContentType(MediaType.APPLICATION_JSON);

        // Create a user
        assertThat(restTemplate.postForEntity(url("/api/admin/users"),
                new HttpEntity<>(Map.of("username", "should-not-exist", "email", "x@example.com",
                        "password", "Secret123!", "roles", java.util.List.of("VIEWER")), headers), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // Update the certificate created in setUp()
        assertThat(restTemplate.exchange(url("/api/certificates/" + certificateId), HttpMethod.PUT,
                        new HttpEntity<>(Map.of("name", "renamed", "expirationDate", LocalDate.now().plusDays(60).toString(),
                                "environmentId", environmentId), headers), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // Delete the certificate created in setUp()
        assertThat(restTemplate.exchange(url("/api/certificates/" + certificateId), HttpMethod.DELETE,
                        new HttpEntity<>(authHeaders(auditorToken)), Void.class)
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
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

    private ResponseEntity<Map> postJson(String token, String path, Object payload) {
        HttpHeaders headers = authHeaders(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return restTemplate.postForEntity(url(path), new HttpEntity<>(payload, headers), Map.class);
    }

    private ResponseEntity<String> get(String token, String path) {
        return restTemplate.exchange(url(path), HttpMethod.GET, new HttpEntity<>(authHeaders(token)), String.class);
    }

    private HttpHeaders authHeaders(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return headers;
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
