package com.cslm;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The "switch on" half: with cslm.sso.google.enabled=true and credentials configured,
 * the app must start cleanly (proving OAuth2ClientConfig/SecurityConfig's conditional
 * wiring is actually correct, not just "doesn't crash because it's skipped") and wire up
 * the real Spring Security OAuth2 login filter chain. Uses MockMvc (in-process, no real
 * socket) specifically so asserting on the redirect to Google never makes an actual
 * network call.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "cslm.sso.google.enabled=true",
        "cslm.sso.google.client-id=test-client-id",
        "cslm.sso.google.client-secret=test-client-secret"
})
@AutoConfigureMockMvc
class GoogleSsoEnabledIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void authConfigReportsGoogleSsoEnabled() throws Exception {
        mockMvc.perform(get("/api/auth/config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.googleSsoEnabled").value(true));
    }

    @Test
    void googleAuthorizationEndpointRedirectsToGoogleWithOurClientId() throws Exception {
        mockMvc.perform(get("/oauth2/authorization/google"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", startsWith("https://accounts.google.com")))
                .andExpect(header().string("Location", containsString("client_id=test-client-id")));
    }
}
