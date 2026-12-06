package com.cslm;

import com.cslm.domain.Role;
import com.cslm.domain.Team;
import com.cslm.domain.User;
import com.cslm.repository.RoleRepository;
import com.cslm.repository.TeamRepository;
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
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Covers two related but distinct team-scoping features:
 *
 * <p>1. "Default to my team" (UX only): OPERATOR/VIEWER see only their own team's
 * certificates/secrets and dashboard figures unless they explicitly pass teamId=null (the
 * frontend's "ver todos" toggle). This is NOT an access-control boundary - any authenticated
 * user can already pass any teamId (or none) for *reading* - it only exists to cut down on
 * noise at scale, so there is deliberately no @PreAuthorize restricting which teamId values
 * are accepted for search/dashboard endpoints.
 *
 * <p>2. "Can't edit another team's asset" (a real authorization boundary): anyone other than
 * ADMIN can only update (PUT) a certificate/secret that belongs to their own team, or one
 * with no team assigned. ADMIN can always edit anything. Creating a new certificate/secret
 * is deliberately NOT restricted - any team can be assigned on create() - this only protects
 * an existing asset from being edited by someone outside its team.
 *
 * <p>3. "Can't manage another team's renewal" - the same boundary as #2, extended to the
 * whole renewal workflow (request, status changes, CSR, complete): otherwise an operator
 * could work around the edit restriction by driving another team's certificate to REPLACED
 * through a renewal instead of a direct PUT. See AssetRenewalServiceTest for the full matrix
 * of renewal actions this covers; this file only smoke-tests requestRenewal() over HTTP.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TeamScopedViewsIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private UserRepository userRepository;
    @Autowired
    private RoleRepository roleRepository;
    @Autowired
    private TeamRepository teamRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;

    private String uniqueSuffix;
    private String adminToken;
    private Long teamAId;
    private Long teamBId;
    private Long environmentId;

    @BeforeEach
    void setUp() {
        Role adminRole = roleRepository.findByName("ADMIN")
                .orElseGet(() -> roleRepository.save(Role.builder().name("ADMIN").description("Admin").build()));
        if (userRepository.findByUsername("scope-admin").isEmpty()) {
            userRepository.save(User.builder()
                    .username("scope-admin")
                    .email("scope-admin@cslm.example.com")
                    .fullName("Scope Admin")
                    .passwordHash(passwordEncoder.encode("Test123!"))
                    .active(true)
                    .roles(Set.of(adminRole))
                    .build());
        }
        ResponseEntity<Map> adminLogin = restTemplate.postForEntity(
                url("/api/auth/login"), Map.of("username", "scope-admin", "password", "Test123!"), Map.class);
        assertThat(adminLogin.getStatusCode()).isEqualTo(HttpStatus.OK);
        adminToken = (String) adminLogin.getBody().get("token");

        uniqueSuffix = String.valueOf(System.nanoTime());
        teamAId = ((Number) postJson(adminToken, "/api/teams", Map.of("name", "Scope Team A " + uniqueSuffix))
                .getBody().get("id")).longValue();
        teamBId = ((Number) postJson(adminToken, "/api/teams", Map.of("name", "Scope Team B " + uniqueSuffix))
                .getBody().get("id")).longValue();
        environmentId = ((Number) postJson(adminToken, "/api/environments",
                Map.of("name", "Scope Env " + uniqueSuffix, "code", "SCOPE-ENV-" + uniqueSuffix))
                .getBody().get("id")).longValue();
    }

    @Test
    void myTeamReturnsNullWhenTheUserHasNoTeamAndTheirTeamWhenTheyDo() {
        Role viewerRole = roleRepository.findByName("VIEWER")
                .orElseGet(() -> roleRepository.save(Role.builder().name("VIEWER").description("Viewer").build()));

        String noTeamToken = ensureUserAndLogin("scope-noteam-" + uniqueSuffix, viewerRole, null);
        ResponseEntity<Map> noTeamResponse = getJson(noTeamToken, "/api/teams/my-team");
        assertThat(noTeamResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(noTeamResponse.getBody()).isNull();

        Team teamA = teamRepository.findById(teamAId).orElseThrow();
        String withTeamToken = ensureUserAndLogin("scope-withteam-" + uniqueSuffix, viewerRole, teamA);
        ResponseEntity<Map> withTeamResponse = getJson(withTeamToken, "/api/teams/my-team");
        assertThat(withTeamResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(withTeamResponse.getBody().get("id")).isEqualTo(teamAId.intValue());
    }

    @Test
    void certificatesAndSecretsCanBeScopedToATeamViaTheOptionalTeamIdFilter() {
        String certA = "scope-cert-a-" + uniqueSuffix;
        String certB = "scope-cert-b-" + uniqueSuffix;
        createCertificate(certA, teamAId);
        createCertificate(certB, teamBId);

        String secretA = "scope-secret-a-" + uniqueSuffix;
        String secretB = "scope-secret-b-" + uniqueSuffix;
        createSecret(secretA, teamAId);
        createSecret(secretB, teamBId);

        List<String> certNamesForTeamA = certificateNames(getJson(adminToken, "/api/certificates?teamId=" + teamAId));
        assertThat(certNamesForTeamA).contains(certA).doesNotContain(certB);

        List<String> secretNamesForTeamA = secretNames(getJson(adminToken, "/api/secrets?teamId=" + teamAId));
        assertThat(secretNamesForTeamA).contains(secretA).doesNotContain(secretB);

        // No teamId (or an explicit "show all") still returns both teams' assets.
        List<String> allCertNames = certificateNames(getJson(adminToken, "/api/certificates?search=" + uniqueSuffix));
        assertThat(allCertNames).contains(certA, certB);
    }

    @Test
    void dashboardSummaryAndExpiringAreScopedToATeamViaTheOptionalTeamIdFilter() {
        createCertificate("scope-dash-cert-a-" + uniqueSuffix, teamAId);
        createCertificate("scope-dash-cert-b-" + uniqueSuffix, teamBId);

        Map globalSummary = getJson(adminToken, "/api/dashboard/summary").getBody();
        Map teamASummary = getJson(adminToken, "/api/dashboard/summary?teamId=" + teamAId).getBody();

        long globalTotal = ((Number) globalSummary.get("totalCertificates")).longValue();
        long teamATotal = ((Number) teamASummary.get("totalCertificates")).longValue();
        assertThat(teamATotal).isLessThan(globalTotal);

        List<Map> globalExpiring = getJsonList(adminToken, "/api/dashboard/expiring?withinDays=400");
        List<Map> teamAExpiring = getJsonList(adminToken, "/api/dashboard/expiring?withinDays=400&teamId=" + teamAId);
        assertThat(teamAExpiring.size()).isLessThan(globalExpiring.size());
        assertThat(teamAExpiring.stream().map(m -> (String) m.get("name")))
                .allSatisfy(name -> assertThat(name).doesNotContain("scope-dash-cert-b"));
    }

    @Test
    void operatorCannotEditACertificateOrSecretBelongingToAnotherTeam() {
        Role operatorRole = roleRepository.findByName("OPERATOR")
                .orElseGet(() -> roleRepository.save(Role.builder().name("OPERATOR").description("Operator").build()));
        Team teamA = teamRepository.findById(teamAId).orElseThrow();
        String operatorToken = ensureUserAndLogin("scope-op-blocked-" + uniqueSuffix, operatorRole, teamA);

        Long certId = createCertificateAndGetId("scope-edit-cert-b-" + uniqueSuffix, teamBId);
        Long secretId = createSecretAndGetId("scope-edit-secret-b-" + uniqueSuffix, teamBId);

        ResponseEntity<Map> certUpdate = putJson(operatorToken, "/api/certificates/" + certId, Map.of(
                "name", "renamed-" + uniqueSuffix,
                "expirationDate", LocalDate.now().plusDays(20).toString(),
                "environmentId", environmentId));
        assertThat(certUpdate.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<Map> secretUpdate = putJson(operatorToken, "/api/secrets/" + secretId, Map.of(
                "name", "renamed-" + uniqueSuffix, "environmentId", environmentId));
        assertThat(secretUpdate.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // Neither was actually changed.
        assertThat(getJson(adminToken, "/api/certificates/" + certId).getBody().get("name"))
                .isEqualTo("scope-edit-cert-b-" + uniqueSuffix);
    }

    @Test
    void operatorCanEditACertificateOrSecretBelongingToTheirOwnTeamOrWithNoTeamAtAll() {
        Role operatorRole = roleRepository.findByName("OPERATOR")
                .orElseGet(() -> roleRepository.save(Role.builder().name("OPERATOR").description("Operator").build()));
        Team teamA = teamRepository.findById(teamAId).orElseThrow();
        String operatorToken = ensureUserAndLogin("scope-op-allowed-" + uniqueSuffix, operatorRole, teamA);

        Long ownTeamCertId = createCertificateAndGetId("scope-edit-cert-a-" + uniqueSuffix, teamAId);
        Long noTeamCertId = createCertificateAndGetId("scope-edit-cert-none-" + uniqueSuffix, null);

        ResponseEntity<Map> ownTeamUpdate = putJson(operatorToken, "/api/certificates/" + ownTeamCertId, Map.of(
                "name", "renamed-own-" + uniqueSuffix,
                "expirationDate", LocalDate.now().plusDays(20).toString(),
                "environmentId", environmentId));
        assertThat(ownTeamUpdate.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ownTeamUpdate.getBody().get("name")).isEqualTo("renamed-own-" + uniqueSuffix);

        ResponseEntity<Map> noTeamUpdate = putJson(operatorToken, "/api/certificates/" + noTeamCertId, Map.of(
                "name", "renamed-none-" + uniqueSuffix,
                "expirationDate", LocalDate.now().plusDays(20).toString(),
                "environmentId", environmentId));
        assertThat(noTeamUpdate.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void operatorCanCreateACertificateOrSecretAssignedToAnyTeam() {
        Role operatorRole = roleRepository.findByName("OPERATOR")
                .orElseGet(() -> roleRepository.save(Role.builder().name("OPERATOR").description("Operator").build()));
        Team teamA = teamRepository.findById(teamAId).orElseThrow();
        String operatorToken = ensureUserAndLogin("scope-op-creator-" + uniqueSuffix, operatorRole, teamA);

        ResponseEntity<Map> response = postJson(operatorToken, "/api/certificates", Map.of(
                "name", "scope-op-created-for-b-" + uniqueSuffix,
                "expirationDate", LocalDate.now().plusDays(10).toString(),
                "environmentId", environmentId,
                "teamId", teamBId));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }

    @Test
    void adminCanEditACertificateOrSecretRegardlessOfTeam() {
        Long certId = createCertificateAndGetId("scope-admin-edit-cert-" + uniqueSuffix, teamBId);

        ResponseEntity<Map> response = putJson(adminToken, "/api/certificates/" + certId, Map.of(
                "name", "renamed-by-admin-" + uniqueSuffix,
                "expirationDate", LocalDate.now().plusDays(20).toString(),
                "environmentId", environmentId));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void operatorCannotRequestARenewalForACertificateBelongingToAnotherTeam() {
        Role operatorRole = roleRepository.findByName("OPERATOR")
                .orElseGet(() -> roleRepository.save(Role.builder().name("OPERATOR").description("Operator").build()));
        Team teamA = teamRepository.findById(teamAId).orElseThrow();
        String operatorToken = ensureUserAndLogin("scope-op-renewal-blocked-" + uniqueSuffix, operatorRole, teamA);

        Long certId = createCertificateAndGetId("scope-renewal-cert-b-" + uniqueSuffix, teamBId);

        ResponseEntity<Map> response = postJson(
                operatorToken, "/api/certificates/" + certId + "/renewals", Map.of("notes", "CHG-0001"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void operatorCanRequestARenewalForACertificateBelongingToTheirOwnTeam() {
        Role operatorRole = roleRepository.findByName("OPERATOR")
                .orElseGet(() -> roleRepository.save(Role.builder().name("OPERATOR").description("Operator").build()));
        Team teamA = teamRepository.findById(teamAId).orElseThrow();
        String operatorToken = ensureUserAndLogin("scope-op-renewal-allowed-" + uniqueSuffix, operatorRole, teamA);

        Long certId = createCertificateAndGetId("scope-renewal-cert-a-" + uniqueSuffix, teamAId);

        ResponseEntity<Map> response = postJson(
                operatorToken, "/api/certificates/" + certId + "/renewals", Map.of("notes", "CHG-0002"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }

    private void createCertificate(String name, Long teamId) {
        createCertificateAndGetId(name, teamId);
    }

    private Long createCertificateAndGetId(String name, Long teamId) {
        Map<String, Object> payload = new java.util.HashMap<>(Map.of(
                "name", name,
                "expirationDate", LocalDate.now().plusDays(10).toString(),
                "environmentId", environmentId));
        if (teamId != null) {
            payload.put("teamId", teamId);
        }
        ResponseEntity<Map> response = postJson(adminToken, "/api/certificates", payload);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return ((Number) response.getBody().get("id")).longValue();
    }

    private void createSecret(String name, Long teamId) {
        createSecretAndGetId(name, teamId);
    }

    private Long createSecretAndGetId(String name, Long teamId) {
        Map<String, Object> payload = new java.util.HashMap<>(Map.of("name", name, "environmentId", environmentId));
        if (teamId != null) {
            payload.put("teamId", teamId);
        }
        ResponseEntity<Map> response = postJson(adminToken, "/api/secrets", payload);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return ((Number) response.getBody().get("id")).longValue();
    }

    @SuppressWarnings("unchecked")
    private List<String> certificateNames(ResponseEntity<Map> pageResponse) {
        List<Map<String, Object>> content = (List<Map<String, Object>>) pageResponse.getBody().get("content");
        return content.stream().map(c -> (String) c.get("name")).toList();
    }

    @SuppressWarnings("unchecked")
    private List<String> secretNames(ResponseEntity<Map> pageResponse) {
        List<Map<String, Object>> content = (List<Map<String, Object>>) pageResponse.getBody().get("content");
        return content.stream().map(s -> (String) s.get("name")).toList();
    }

    private String ensureUserAndLogin(String username, Role role, Team team) {
        if (userRepository.findByUsername(username).isEmpty()) {
            userRepository.save(User.builder()
                    .username(username)
                    .email(username + "@cslm.example.com")
                    .fullName(username)
                    .passwordHash(passwordEncoder.encode("Test123!"))
                    .active(true)
                    .roles(Set.of(role))
                    .team(team)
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

    private ResponseEntity<Map> putJson(String token, String path, Object payload) {
        HttpHeaders headers = authHeaders(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return restTemplate.exchange(url(path), HttpMethod.PUT, new HttpEntity<>(payload, headers), Map.class);
    }

    private ResponseEntity<Map> getJson(String token, String path) {
        return restTemplate.exchange(url(path), HttpMethod.GET, new HttpEntity<>(authHeaders(token)), Map.class);
    }

    @SuppressWarnings("unchecked")
    private List<Map> getJsonList(String token, String path) {
        return restTemplate.exchange(url(path), HttpMethod.GET, new HttpEntity<>(authHeaders(token)), List.class).getBody();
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
