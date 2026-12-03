package com.cslm;

import com.cslm.domain.Role;
import com.cslm.domain.User;
import com.cslm.repository.RoleRepository;
import com.cslm.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Exercises the observability wiring added for /actuator: health must be reachable
 * without credentials (for load balancers/orchestrator probes) but without leaking
 * details, while metrics/prometheus/full health details require an ADMIN token - see
 * SecurityConfig and management.endpoint.health.show-details in application.yml.
 */
// Every @SpringBootTest gets its metrics/tracing export force-disabled by Spring Boot's
// own DisableObservabilityContextCustomizer, to stop tests from accidentally exporting
// to a real external system. @AutoConfigureObservability opts back in, which is what
// makes /actuator/prometheus actually reachable here - nothing disables it in a
// normally running app, so production is unaffected either way.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureObservability
class ActuatorEndpointsIntegrationTest {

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

    private String adminToken;

    @BeforeEach
    void setUp() {
        Role adminRole = roleRepository.findByName("ADMIN")
                .orElseGet(() -> roleRepository.save(Role.builder().name("ADMIN").description("Admin").build()));

        if (userRepository.findByUsername("actuator-admin").isEmpty()) {
            userRepository.save(User.builder()
                    .username("actuator-admin")
                    .email("actuator-admin@cslm.example.com")
                    .fullName("Actuator Admin")
                    .passwordHash(passwordEncoder.encode("Test123!"))
                    .active(true)
                    .roles(Set.of(adminRole))
                    .build());
        }

        ResponseEntity<Map> loginResponse = restTemplate.postForEntity(
                url("/api/auth/login"), Map.of("username", "actuator-admin", "password", "Test123!"), Map.class);
        assertThat(loginResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        adminToken = (String) loginResponse.getBody().get("token");
    }

    @Test
    void healthIsPubliclyReachableButHidesDetailsWithoutAuthentication() {
        ResponseEntity<Map> response = restTemplate.getForEntity(url("/actuator/health"), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().get("status")).isEqualTo("UP");
        assertThat(response.getBody()).doesNotContainKey("components");
    }

    @Test
    void healthShowsComponentDetailsIncludingTheNotificationJobForAnAdmin() {
        ResponseEntity<Map> response = exchangeWithAdminToken("/actuator/health");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsKey("components");
        Map<String, Object> components = (Map<String, Object>) response.getBody().get("components");
        assertThat(components).containsKey("notificationJob");
    }

    @Test
    void metricsAndPrometheusAreRejectedWithoutAnAdminToken() {
        ResponseEntity<String> metrics = restTemplate.getForEntity(url("/actuator/metrics"), String.class);
        ResponseEntity<String> prometheus = restTemplate.getForEntity(url("/actuator/prometheus"), String.class);

        assertThat(metrics.getStatusCode().is4xxClientError()).isTrue();
        assertThat(prometheus.getStatusCode().is4xxClientError()).isTrue();
    }

    @Test
    void metricsAndPrometheusAreReachableWithAnAdminToken() {
        ResponseEntity<Map> metrics = exchangeWithAdminToken("/actuator/metrics");
        ResponseEntity<String> prometheus = exchangeStringWithAdminToken("/actuator/prometheus");

        assertThat(metrics.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(metrics.getBody()).containsKey("names");

        assertThat(prometheus.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(prometheus.getBody()).contains("jvm_memory"); // a built-in Micrometer metric, always present
    }

    private ResponseEntity<Map> exchangeWithAdminToken(String path) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(adminToken);
        return restTemplate.exchange(url(path), HttpMethod.GET, new HttpEntity<>(headers), Map.class);
    }

    private ResponseEntity<String> exchangeStringWithAdminToken(String path) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(adminToken);
        return restTemplate.exchange(url(path), HttpMethod.GET, new HttpEntity<>(headers), String.class);
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
