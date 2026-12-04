package com.cslm.config;

import com.cslm.security.GoogleSsoProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;

/**
 * Builds the Google OAuth2 client registration by hand, from cslm.sso.google.* rather
 * than Spring Boot's spring.security.oauth2.client.registration.* properties - see
 * GoogleSsoProperties for why. The bean (and everything downstream that depends on it,
 * including SecurityConfig's .oauth2Login()) simply doesn't exist when SSO is disabled.
 */
@Configuration
@RequiredArgsConstructor
public class OAuth2ClientConfig {

    private final GoogleSsoProperties googleSsoProperties;

    @Bean
    @ConditionalOnProperty(prefix = "cslm.sso.google", name = "enabled", havingValue = "true")
    public ClientRegistrationRepository clientRegistrationRepository() {
        String clientId = googleSsoProperties.getClientId();
        String clientSecret = googleSsoProperties.getClientSecret();
        if (clientId == null || clientId.isBlank() || clientSecret == null || clientSecret.isBlank()) {
            throw new IllegalStateException(
                    "cslm.sso.google.enabled=true requires GOOGLE_CLIENT_ID and GOOGLE_CLIENT_SECRET to be set");
        }

        ClientRegistration google = CommonOAuth2Provider.GOOGLE.getBuilder("google")
                .clientId(clientId)
                .clientSecret(clientSecret)
                .scope("openid", "profile", "email")
                .build();
        return new InMemoryClientRegistrationRepository(google);
    }
}
