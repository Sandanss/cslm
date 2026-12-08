package com.cslm;

import com.cslm.domain.Role;
import com.cslm.domain.User;
import com.cslm.repository.RoleRepository;
import com.cslm.repository.UserRepository;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;
import org.springframework.security.crypto.password.PasswordEncoder;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import java.math.BigInteger;
import java.net.InetAddress;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end proof of concept (docs/PROMPT_descubrimiento_red.md §8): real TLS servers on
 * localhost with freshly generated self-signed certificates, scanned through the API.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class NetworkDiscoveryIntegrationTest {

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

    private final List<LocalTlsServer> servers = new ArrayList<>();
    private String adminToken;
    private Long environmentId;
    private Long teamId;
    private Long applicationId;

    @BeforeEach
    void setUp() {
        adminToken = login(ensureUser("discovery-admin", "ADMIN"));
        String suffix = String.valueOf(System.nanoTime());
        environmentId = id(post(adminToken, "/api/environments", Map.of("name", "Disc Env " + suffix, "code", "DISC-" + suffix)));
        teamId = id(post(adminToken, "/api/teams", Map.of("name", "Disc Team " + suffix)));
        applicationId = id(post(adminToken, "/api/applications", Map.of("name", "Disc App " + suffix, "code", "DISC-APP-" + suffix)));
    }

    @AfterEach
    void stopServers() {
        servers.forEach(LocalTlsServer::close);
    }

    @Test
    void automaticModeRegistersFoundCertificatesAndRescanDoesNotDuplicate() throws Exception {
        String cn = "auto-" + System.nanoTime() + ".cslm.test";
        LocalTlsServer server = startServer(cn);

        Long targetId = id(post(adminToken, "/api/discovery/targets", target("Auto " + cn, server.port(), "AUTOMATICO")));

        Map<String, Object> run = scanAndWait(targetId);
        assertThat(run.get("status")).isEqualTo("COMPLETADO");
        assertThat(run.get("endpointsTls")).isEqualTo(1);
        assertThat(run.get("foundRegistered")).isEqualTo(1);

        // The certificate is in the inventory with the target's classification - nobody typed it in.
        List<Map<String, Object>> certs = certificatesNamed(cn);
        assertThat(certs).hasSize(1);
        Map<String, Object> cert = certs.get(0);
        assertThat(((Number) cert.get("environmentId")).longValue()).isEqualTo(environmentId);
        assertThat(((Number) cert.get("teamId")).longValue()).isEqualTo(teamId);
        assertThat((List<?>) cert.get("applications")).hasSize(1);
        assertThat(cert.get("certificateFilePresent")).isEqualTo(true);
        assertThat((String) cert.get("notes")).contains("Descubierto por escaneo de red");

        // Audited: the certificate creation and the scan run.
        assertThat(auditEntries("Certificate", cert.get("id"))).isNotEmpty();
        assertThat(auditEntries("ScanRun", run.get("id"))).isNotEmpty();

        // Re-scan: CONOCIDO, no duplicate.
        Map<String, Object> second = scanAndWait(targetId);
        assertThat(second.get("foundKnown")).isEqualTo(1);
        assertThat(second.get("foundRegistered")).isEqualTo(0);
        assertThat(certificatesNamed(cn)).hasSize(1);
        assertThat(findings("CONOCIDO", targetId)).hasSize(1);
    }

    @Test
    void reviewModeQueuesFindingsAndBulkApprovalRegistersThem() throws Exception {
        String cnA = "review-a-" + System.nanoTime() + ".cslm.test";
        String cnB = "review-b-" + System.nanoTime() + ".cslm.test";
        LocalTlsServer a = startServer(cnA);
        LocalTlsServer b = startServer(cnB);

        Map<String, Object> payload = target("Review " + cnA, a.port(), "REVISION");
        payload.put("ports", a.port() + "," + b.port());
        Long targetId = id(post(adminToken, "/api/discovery/targets", payload));

        Map<String, Object> run = scanAndWait(targetId);
        assertThat(run.get("foundPending")).isEqualTo(2);
        assertThat(certificatesNamed(cnA)).isEmpty();

        List<Map<String, Object>> pending = findings("PENDIENTE", targetId);
        assertThat(pending).hasSize(2);

        ResponseEntity<Map> approved = post(adminToken, "/api/discovery/findings/approve", Map.of(
                "ids", pending.stream().map(f -> f.get("id")).toList(),
                "environmentId", environmentId, "applicationId", applicationId));
        assertThat(approved.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(approved.getBody().get("registered")).isEqualTo(2);

        assertThat(certificatesNamed(cnA)).hasSize(1);
        assertThat(certificatesNamed(cnB)).hasSize(1);
        assertThat(findings("PENDIENTE", targetId)).isEmpty();
        assertThat(findings("REGISTRADO", targetId)).hasSize(2);
    }

    @Test
    void ignoredFindingsStayOutOfTheQueueOnLaterScans() throws Exception {
        String cn = "ignore-" + System.nanoTime() + ".cslm.test";
        LocalTlsServer server = startServer(cn);
        Long targetId = id(post(adminToken, "/api/discovery/targets", target("Ignore " + cn, server.port(), "REVISION")));

        scanAndWait(targetId);
        List<Map<String, Object>> pending = findings("PENDIENTE", targetId);
        assertThat(pending).hasSize(1);

        ResponseEntity<Map> ignored = post(adminToken, "/api/discovery/findings/ignore",
                Map.of("ids", List.of(pending.get(0).get("id")), "reason", "Servidor de laboratorio"));
        assertThat(ignored.getBody().get("ignored")).isEqualTo(1);

        Map<String, Object> rescan = scanAndWait(targetId);
        assertThat(rescan.get("foundIgnored")).isEqualTo(1);
        assertThat(findings("PENDIENTE", targetId)).isEmpty();
        assertThat(certificatesNamed(cn)).isEmpty();
    }

    @Test
    void unreachableEndpointsAreCountedAsErrorsWithoutFailingTheRun() throws Exception {
        int closedPort;
        try (var socket = new java.net.ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closedPort = socket.getLocalPort();
        }
        Long targetId = id(post(adminToken, "/api/discovery/targets", target("Closed " + System.nanoTime(), closedPort, "REVISION")));

        Map<String, Object> run = scanAndWait(targetId);
        assertThat(run.get("status")).isEqualTo("COMPLETADO");
        assertThat(run.get("errorsCount")).isEqualTo(1);
        assertThat((String) run.get("errorSummary")).contains("127.0.0.1:" + closedPort);
    }

    @Test
    void rejectsRangesAboveTheSafetyLimit() {
        Map<String, Object> payload = target("Too big " + System.nanoTime(), 443, "REVISION");
        payload.put("hosts", "0.0.0.0/0");
        assertThat(post(adminToken, "/api/discovery/targets", payload).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void readOnlyRolesCannotConfigureScanOrDecide() {
        Long targetId = id(post(adminToken, "/api/discovery/targets", target("Perm " + System.nanoTime(), 443, "REVISION")));
        for (String role : List.of("VIEWER", "AUDITOR")) {
            String token = login(ensureUser("discovery-" + role.toLowerCase(), role));
            assertThat(post(token, "/api/discovery/targets", target("X " + System.nanoTime(), 443, "REVISION"))
                    .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(post(token, "/api/discovery/targets/" + targetId + "/scan", Map.of())
                    .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(post(token, "/api/discovery/findings/approve", Map.of("ids", List.of(1), "environmentId", environmentId))
                    .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            // ...but they can read.
            assertThat(get(token, "/api/discovery/targets", List.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        }
    }

    // ------------------------------------------------------------------ helpers

    private Map<String, Object> target(String name, int tlsPort, String mode) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("name", name);
        payload.put("hosts", "127.0.0.1");
        payload.put("ports", String.valueOf(tlsPort));
        payload.put("mode", mode);
        payload.put("environmentId", environmentId);
        payload.put("teamId", teamId);
        payload.put("applicationId", applicationId);
        return payload;
    }

    private Map<String, Object> scanAndWait(Long targetId) throws InterruptedException {
        ResponseEntity<Map> started = post(adminToken, "/api/discovery/targets/" + targetId + "/scan", Map.of());
        assertThat(started.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        Object runId = started.getBody().get("id");
        Instant deadline = Instant.now().plus(Duration.ofSeconds(30));
        while (Instant.now().isBefore(deadline)) {
            Map<String, Object> run = get(adminToken, "/api/discovery/runs/" + runId, Map.class).getBody();
            if (!"EN_CURSO".equals(run.get("status"))) {
                return run;
            }
            Thread.sleep(200);
        }
        throw new AssertionError("Scan run " + runId + " did not finish in time");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> findings(String status, Long targetId) {
        Map<String, Object> page = get(adminToken, "/api/discovery/findings?size=100&status=" + status + "&targetId=" + targetId, Map.class).getBody();
        return (List<Map<String, Object>>) page.get("content");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> certificatesNamed(String name) {
        Map<String, Object> page = get(adminToken, "/api/certificates?size=100&search=" + name, Map.class).getBody();
        return ((List<Map<String, Object>>) page.get("content")).stream().filter(c -> name.equals(c.get("name"))).toList();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> auditEntries(String entity, Object entityId) {
        Map<String, Object> page = get(adminToken, "/api/audit-log?entityName=" + entity + "&entityId=" + entityId, Map.class).getBody();
        return (List<Map<String, Object>>) page.get("content");
    }

    private String ensureUser(String username, String roleName) {
        Role role = roleRepository.findByName(roleName)
                .orElseGet(() -> roleRepository.save(Role.builder().name(roleName).description(roleName).build()));
        if (userRepository.findByUsername(username).isEmpty()) {
            userRepository.save(User.builder().username(username).email(username + "@cslm.example.com").fullName(username)
                    .passwordHash(passwordEncoder.encode("Test123!")).active(true).roles(Set.of(role)).build());
        }
        return username;
    }

    private String login(String username) {
        ResponseEntity<Map> response = restTemplate.postForEntity(url("/api/auth/login"),
                Map.of("username", username, "password", "Test123!"), Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return (String) response.getBody().get("token");
    }

    private ResponseEntity<Map> post(String token, String path, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return restTemplate.postForEntity(url(path), new HttpEntity<>(body, headers), Map.class);
    }

    private <T> ResponseEntity<T> get(String token, String path, Class<T> type) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return restTemplate.exchange(url(path), HttpMethod.GET, new HttpEntity<>(headers), type);
    }

    private static Long id(ResponseEntity<Map> response) {
        assertThat(response.getStatusCode().is2xxSuccessful()).as("response %s", response.getBody()).isTrue();
        return ((Number) response.getBody().get("id")).longValue();
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    private LocalTlsServer startServer(String commonName) throws Exception {
        LocalTlsServer server = LocalTlsServer.start(commonName);
        servers.add(server);
        return server;
    }

    /** Minimal TLS server on 127.0.0.1 presenting a fresh self-signed certificate for commonName. */
    record LocalTlsServer(SSLServerSocket socket, Thread acceptor) {

        static LocalTlsServer start(String commonName) throws Exception {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair keyPair = generator.generateKeyPair();
            X500Name name = new X500Name("CN=" + commonName + ",O=CSLM Test");
            Date notBefore = new Date(System.currentTimeMillis() - 60_000);
            Date notAfter = new Date(System.currentTimeMillis() + 200L * 24 * 3600 * 1000);
            X509Certificate certificate = new JcaX509CertificateConverter().getCertificate(
                    new JcaX509v3CertificateBuilder(name, BigInteger.valueOf(System.nanoTime()), notBefore, notAfter,
                            name, keyPair.getPublic())
                            .build(new JcaContentSignerBuilder("SHA256withRSA").build(keyPair.getPrivate())));

            KeyStore keyStore = KeyStore.getInstance("PKCS12");
            keyStore.load(null, null);
            char[] password = "changeit".toCharArray();
            keyStore.setKeyEntry("server", keyPair.getPrivate(), password, new java.security.cert.Certificate[]{certificate});
            KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            kmf.init(keyStore, password);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(kmf.getKeyManagers(), null, null);

            SSLServerSocket serverSocket = (SSLServerSocket) context.getServerSocketFactory()
                    .createServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
            Thread acceptor = new Thread(() -> {
                while (!serverSocket.isClosed()) {
                    try (SSLSocket client = (SSLSocket) serverSocket.accept()) {
                        client.setSoTimeout(5000);
                        client.startHandshake();
                    } catch (Exception ignored) {
                        // client hung up right after the handshake - expected
                    }
                }
            }, "test-tls-" + commonName);
            acceptor.setDaemon(true);
            acceptor.start();
            return new LocalTlsServer(serverSocket, acceptor);
        }

        int port() {
            return socket.getLocalPort();
        }

        void close() {
            try {
                socket.close();
            } catch (Exception ignored) {
                // already closed
            }
        }
    }
}
