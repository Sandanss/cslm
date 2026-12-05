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
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.*;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import java.nio.charset.StandardCharsets;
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

    // Generated once with: openssl req -new -newkey rsa:2048 -nodes -keyout test.key
    // -subj "/CN=test.example.com" -out test.csr
    private static final String CSR_PEM = """
            -----BEGIN CERTIFICATE REQUEST-----
            MIICYDCCAUgCAQAwGzEZMBcGA1UEAwwQdGVzdC5leGFtcGxlLmNvbTCCASIwDQYJ
            KoZIhvcNAQEBBQADggEPADCCAQoCggEBANTzzqI3aC5fUynZQjglTm/YqhrA/g+Y
            TKGRVb4+LwzdHmpISnKZySGXgQwGGiFhuMbu9501PEywLUDeqvn2pyYRVLKTOSWP
            jPLQNDy8QwlvxRg9C/jBn9YwJPFGk9sj7+x93ZnbTpejUckLJZxLTUZK9A70A3qA
            rjyL4MfqAN3EZDplk1U0RS2K2WK6bCGZO2AXoKBUPIeDIK4/m5VHUly0Pt86WPHC
            YV1Y6QsyYoddGEHaJq7v75wu/a8Em9zWSBnDaH5qgQT2JsmRtyS+o8tk1pqV9Soe
            SbV1zlIua2GP3UOFe4pde6A4xDVMVDon/UaKjYlIJDJiZUdr+nqHs+ECAwEAAaAA
            MA0GCSqGSIb3DQEBCwUAA4IBAQC3nviXCA/dViI8xoEhKz8KaOcrGiot9c07OorN
            6Bt9JZ6WDsAM13C6ZWXr/5ewK6n7IMK18FdENAyafU9/w07AsFrASnNUqL6b8O3E
            UvTTQK8cvYJqEB39ylOn0/cFeLZu7kG4xSUMhdkZqjBdrfsPlMV0cXrcTWlrz96y
            uytTjSD9aPaJyompa5F/BQV67lvf+SunBuUsXhZ69n98Qt7GcKH+6TtzhKSF/onb
            Rai8JL2VgLM6bU6u9DpNGxFN+4/6c187N+qiGDhrLe2fTsujidYmVKaplm/S1ccE
            eEXP8n2MxBI3UtU1cQAkAk2+3H8LqJ5b3AzdROItoyEXK/qz
            -----END CERTIFICATE REQUEST-----
            """;

    // Self-signed certificate issued from the exact same key pair as CSR_PEM above.
    private static final String MATCHING_CERT_PEM = """
            -----BEGIN CERTIFICATE-----
            MIIDFzCCAf+gAwIBAgIUVwd8KPvwmAxCJm5RswMrj19EbYEwDQYJKoZIhvcNAQEL
            BQAwGzEZMBcGA1UEAwwQdGVzdC5leGFtcGxlLmNvbTAeFw0yNjEyMDUyMTI1NTJa
            Fw0yNzEyMDUyMTI1NTJaMBsxGTAXBgNVBAMMEHRlc3QuZXhhbXBsZS5jb20wggEi
            MA0GCSqGSIb3DQEBAQUAA4IBDwAwggEKAoIBAQDU886iN2guX1Mp2UI4JU5v2Koa
            wP4PmEyhkVW+Pi8M3R5qSEpymckhl4EMBhohYbjG7vedNTxMsC1A3qr59qcmEVSy
            kzklj4zy0DQ8vEMJb8UYPQv4wZ/WMCTxRpPbI+/sfd2Z206Xo1HJCyWcS01GSvQO
            9AN6gK48i+DH6gDdxGQ6ZZNVNEUtitliumwhmTtgF6CgVDyHgyCuP5uVR1JctD7f
            OljxwmFdWOkLMmKHXRhB2iau7++cLv2vBJvc1kgZw2h+aoEE9ibJkbckvqPLZNaa
            lfUqHkm1dc5SLmthj91DhXuKXXugOMQ1TFQ6J/1Gio2JSCQyYmVHa/p6h7PhAgMB
            AAGjUzBRMB0GA1UdDgQWBBQMUXd7CWBGpAZMx6OAw3ERmTnGsTAfBgNVHSMEGDAW
            gBQMUXd7CWBGpAZMx6OAw3ERmTnGsTAPBgNVHRMBAf8EBTADAQH/MA0GCSqGSIb3
            DQEBCwUAA4IBAQDOoRwRg/XIPeRjZja116Mg0+V19WWBdmldB1SWSdZBEAQZ8/jg
            uO7m3D3AEB/Ur11f2H4e88OtNiKBrQyOUUiCtszC235j4v8AfYdkJrAwXooX0GGc
            F6rZDSOpnTcMlOXTVkvYw9c3RshBJlfjPHTi9TslvwhIzK3YfwPmnLgpCzgShEpG
            WnNgiumEBcuUbj536uREBmLmNeT7Q/R68zIEwKWNn6I9yfwZn/baqaB/5NSzoSMG
            sq1NfMbA5QzBLEWpsPNQRf3R82OTiXeFwrlmdvcXxGrkP5RHl+K6HeoaPi+166p3
            rhcBuCMX/5Ro8m7tGx9ehKLa96zZ+OOGOWGs
            -----END CERTIFICATE-----
            """;

    // Unrelated certificate, different key pair entirely.
    private static final String OTHER_CERT_PEM = """
            -----BEGIN CERTIFICATE-----
            MIIDGTCCAgGgAwIBAgIUWOpv7/UYrwXrWSPtivhMhVqljTIwDQYJKoZIhvcNAQEL
            BQAwHDEaMBgGA1UEAwwRb3RoZXIuZXhhbXBsZS5jb20wHhcNMjYxMjA1MjEyNTUy
            WhcNMjcxMjA1MjEyNTUyWjAcMRowGAYDVQQDDBFvdGhlci5leGFtcGxlLmNvbTCC
            ASIwDQYJKoZIhvcNAQEBBQADggEPADCCAQoCggEBAKFBuiwH0q74UZX13vRxpTvu
            Pvd8jcjl5YEjcZrNlgaqorSp93O8H+nQqQHOg7QjpBN7lqa1q3WbwXpxX3ia4ka2
            pN9lONPG0zMULk9m3IAQ64UDFik8Ed/nerOWN3fy2b9X2EBftFebWMMZ65ZV6AHk
            QlXEtakRbPa7d+Vnb6+REQ4zwxcam39+C8hbyzb5xf3g5yf+UchwIWClvqVSE3AV
            RFO7AXJg+wRKIzT2N0OxwX4l252f+xWfyO1ojefg2R2ickpWOUrU8QrQD1RJEV07
            W+4CoKBq0JWUGqUsgN59z8ieaKj5ooIBA77xcZtSetwJuPfIlAP9/oQ6n3Z6c7EC
            AwEAAaNTMFEwHQYDVR0OBBYEFM/hVaGyPEGyaHzQiW2k6E5kyfAaMB8GA1UdIwQY
            MBaAFM/hVaGyPEGyaHzQiW2k6E5kyfAaMA8GA1UdEwEB/wQFMAMBAf8wDQYJKoZI
            hvcNAQELBQADggEBAIUjTmVhqU4N8mFExYv31T61g7D+OJgHSdR/GKezAcvrUSkb
            szNJrvx+rONAlU3vTKhP1iWrSclbhMFmZfwf8O88xMfOCEOrBn2NvuTN5UmHUkFk
            96Ch+mdlAfFQAibsRhFIJJbwEpxrzUkC8TYfK4OODBNHy+ozW6mMj58PsaKFa/C6
            Oie8CZenXJM0nNJICVdcFKhN5tG5eKLAB+cJdeVnSpIxQdfM3mktlKHJFxR8Ri0T
            ddkRGKg72poEGmtcxT2TxEzojggtunumoJRdKb7TPvZ43VbqowX3t2iGv9AbbXTI
            TKAa9qvGAqjhBCSI66OlJlCGbX1Vxjuz7VDYLUs=
            -----END CERTIFICATE-----
            """;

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
    void csrBasedRenewalFlowValidatesAndCompletesFromASignedCertificate() {
        String oldName = "renew-csr-" + System.nanoTime();
        Long oldCertId = createCertificate(oldName, LocalDate.now().plusDays(10));
        Long renewalId = ((Number) postJson("/api/certificates/" + oldCertId + "/renewals", notes(null))
                .getBody().get("id")).longValue();

        // Attaching the CSR alone bumps REQUESTED -> IN_PROGRESS.
        ResponseEntity<Map> attached = putJson("/api/renewals/" + renewalId + "/csr", Map.of("csrPem", CSR_PEM));
        assertThat(attached.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(attached.getBody().get("status")).isEqualTo("IN_PROGRESS");
        assertThat(attached.getBody().get("csrPem")).isEqualTo(CSR_PEM);

        // A certificate that was NOT issued from that CSR (different key pair) is rejected.
        ResponseEntity<Map> mismatch = postMultipart(
                "/api/renewals/" + renewalId + "/complete-with-certificate", "other.crt", OTHER_CERT_PEM);
        assertThat(mismatch.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // The certificate that WAS issued from that exact CSR completes the renewal and
        // auto-creates the replacement certificate from its parsed content.
        ResponseEntity<Map> completed = postMultipart(
                "/api/renewals/" + renewalId + "/complete-with-certificate", "signed.crt", MATCHING_CERT_PEM);
        assertThat(completed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(completed.getBody().get("status")).isEqualTo("COMPLETED");
        Long newCertId = ((Number) completed.getBody().get("newAssetId")).longValue();

        assertThat(getJson("/api/certificates/" + oldCertId).getBody().get("status")).isEqualTo("REPLACED");
        assertThat(getJson("/api/certificates/" + newCertId).getBody().get("commonName")).isEqualTo("test.example.com");
    }

    @Test
    void completeWithCertificateRejectsWhenNoCsrWasGeneratedYet() {
        Long certId = createCertificate("renew-nocsr-" + System.nanoTime(), LocalDate.now().plusDays(5));
        Long renewalId = ((Number) postJson("/api/certificates/" + certId + "/renewals", notes(null))
                .getBody().get("id")).longValue();
        transition(renewalId, "IN_PROGRESS");

        ResponseEntity<Map> response = postMultipart(
                "/api/renewals/" + renewalId + "/complete-with-certificate", "signed.crt", MATCHING_CERT_PEM);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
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

    private ResponseEntity<Map> postMultipart(String path, String filename, String fileContent) {
        HttpHeaders headers = authHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource(fileContent.getBytes(StandardCharsets.UTF_8)) {
            @Override
            public String getFilename() {
                return filename;
            }
        });
        return restTemplate.postForEntity(url(path), new HttpEntity<>(body, headers), Map.class);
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
