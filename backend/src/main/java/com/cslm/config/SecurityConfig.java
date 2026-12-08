package com.cslm.config;

import com.cslm.security.GoogleOAuth2LoginSuccessHandler;
import com.cslm.security.GoogleSsoProperties;
import com.cslm.security.JwtAuthFilter;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

@Configuration
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthFilter jwtAuthFilter;
    private final UserDetailsService userDetailsService;
    private final PasswordEncoder passwordEncoder;
    private final GoogleSsoProperties googleSsoProperties;
    private final GoogleOAuth2LoginSuccessHandler googleOAuth2LoginSuccessHandler;

    @Value("${cslm.frontend.base-url}")
    private String frontendBaseUrl;

    @Bean
    public DaoAuthenticationProvider authenticationProvider() {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider();
        provider.setUserDetailsService(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder);
        return provider;
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration config) throws Exception {
        return config.getAuthenticationManager();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        // PoC: CORS left wide open on purpose. setAllowedOriginPatterns (not
        // setAllowedOrigins) is required so that "*" is accepted together with
        // allowCredentials(true) - revisit before any non-PoC deployment.
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOriginPatterns(List.of("*"));
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("*"));
        configuration.setExposedHeaders(List.of("*"));
        configuration.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // Missing/expired/revoked token -> 401 (Spring's default here would be 403), so
                // the frontend can tell "log in again" apart from "your role can't do this",
                // which stays 403 via the default AccessDeniedHandler.
                .exceptionHandling(ex -> ex.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/auth/login", "/api/auth/config").permitAll()
                        // Google's redirect dance - harmless to leave public when SSO is off:
                        // with no oauth2Login() configured below, nothing maps these paths and
                        // they just 404 instead of a confusing 401.
                        .requestMatchers("/oauth2/**", "/login/oauth2/**").permitAll()
                        .requestMatchers("/swagger-ui/**", "/v3/api-docs/**", "/swagger-ui.html").permitAll()
                        // Health is public (no details - see management.endpoint.health.show-details)
                        // so load balancers/orchestrators can probe it without credentials.
                        // Everything else under /actuator (metrics, prometheus, info, scheduledtasks,
                        // full health details) is operational data and requires an ADMIN token.
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers("/actuator/**").hasRole("ADMIN")
                        .anyRequest().authenticated()
                )
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class);

        // Toggle: cslm.sso.google.enabled (SSO_GOOGLE_ENABLED). Off -> this block never runs,
        // ClientRegistrationRepository doesn't even exist (see OAuth2ClientConfig), and the
        // app behaves exactly as it did before Google SSO existed.
        if (googleSsoProperties.isEnabled()) {
            http.oauth2Login(oauth2 -> oauth2
                    .successHandler(googleOAuth2LoginSuccessHandler)
                    .failureHandler((request, response, exception) ->
                            response.sendRedirect(frontendBaseUrl + "/login?ssoError=1"))
            );
        }

        return http.build();
    }
}
