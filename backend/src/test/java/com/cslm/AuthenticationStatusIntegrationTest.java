package com.cslm;

import com.cslm.domain.Role;
import com.cslm.domain.User;
import com.cslm.repository.RoleRepository;
import com.cslm.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 401 vs 403: a request without a usable token (missing, malformed, expired or revoked)
 * must get 401 so the frontend sends the user back to /login; a valid token whose role
 * isn't allowed must keep getting 403 so the user stays logged in.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AuthenticationStatusIntegrationTest {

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

    @Test
    void requestWithoutTokenGets401() {
        ResponseEntity<String> response = restTemplate.getForEntity(url("/api/certificates"), String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void requestWithInvalidTokenGets401() {
        assertThat(get("not.a.valid-token", "/api/dashboard/summary").getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void revokedTokenGets401() {
        String token = loginAs("auth-status-revoked");
        User user = userRepository.findByUsername("auth-status-revoked").orElseThrow();
        user.setTokenVersion(user.getTokenVersion() + 1);
        userRepository.save(user);

        assertThat(get(token, "/api/certificates").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void validTokenWithoutPermissionStillGets403() {
        String token = loginAs("auth-status-viewer");

        assertThat(get(token, "/api/certificates").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(get(token, "/api/admin/users").getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    private String loginAs(String username) {
        Role viewerRole = roleRepository.findByName("VIEWER")
                .orElseGet(() -> roleRepository.save(Role.builder().name("VIEWER").description("Viewer").build()));
        if (userRepository.findByUsername(username).isEmpty()) {
            userRepository.save(User.builder()
                    .username(username)
                    .email(username + "@cslm.example.com")
                    .fullName(username)
                    .passwordHash(passwordEncoder.encode("Test123!"))
                    .active(true)
                    .roles(Set.of(viewerRole))
                    .build());
        }
        ResponseEntity<Map> login = restTemplate.postForEntity(
                url("/api/auth/login"), Map.of("username", username, "password", "Test123!"), Map.class);
        assertThat(login.getStatusCode()).isEqualTo(HttpStatus.OK);
        return (String) login.getBody().get("token");
    }

    private ResponseEntity<String> get(String token, String path) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return restTemplate.exchange(url(path), HttpMethod.GET, new HttpEntity<>(headers), String.class);
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
