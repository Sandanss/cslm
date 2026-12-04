package com.cslm;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * cslm.sso.google.enabled defaults to false (see src/test/resources/application.yml,
 * matching the shipped default) - this is the "switch off" half of activity: with it
 * off, the app must behave exactly as it did before Google SSO existed.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GoogleSsoDisabledIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Test
    void authConfigReportsGoogleSsoDisabled() {
        ResponseEntity<Map> response = restTemplate.getForEntity(url("/api/auth/config"), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().get("googleSsoEnabled")).isEqualTo(false);
    }

    @Test
    void googleAuthorizationEndpointDoesNotRedirectToGoogleWhenDisabled() {
        // permitAll but unmapped (no oauth2Login() configured): this app's
        // GlobalExceptionHandler turns any unmapped path into a generic 500 rather than a
        // clean 404 (a pre-existing, unrelated quirk), so the one thing actually worth
        // locking in here is that it's definitely not a redirect to Google.
        ResponseEntity<String> response = restTemplate.getForEntity(url("/oauth2/authorization/google"), String.class);

        assertThat(response.getStatusCode().is3xxRedirection()).isFalse();
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
