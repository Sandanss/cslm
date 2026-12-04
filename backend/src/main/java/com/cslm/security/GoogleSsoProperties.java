package com.cslm.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The single on/off switch for Google SSO (cslm.sso.google.enabled) plus its OAuth2
 * client credentials. Deliberately NOT under the reserved spring.security.oauth2.client.*
 * namespace: that would make Spring Boot try to build a ClientRegistration eagerly at
 * startup (failing if client-id/secret are blank), even when SSO is turned off. Keeping
 * these under our own prefix means nothing OAuth2-related is even attempted unless
 * enabled=true - see OAuth2ClientConfig.
 */
@ConfigurationProperties(prefix = "cslm.sso.google")
public class GoogleSsoProperties {
    private boolean enabled = false;
    private String clientId;
    private String clientSecret;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getClientId() {
        return clientId;
    }

    public void setClientId(String clientId) {
        this.clientId = clientId;
    }

    public String getClientSecret() {
        return clientSecret;
    }

    public void setClientSecret(String clientSecret) {
        this.clientSecret = clientSecret;
    }
}
