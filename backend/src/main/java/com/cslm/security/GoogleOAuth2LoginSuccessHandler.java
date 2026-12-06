package com.cslm.security;

import com.cslm.audit.AuditService;
import com.cslm.domain.Role;
import com.cslm.domain.User;
import com.cslm.repository.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Runs once Spring Security has confirmed the user's identity with Google. Looks up (or
 * self-provisions) the local User by email, issues the same JWT the regular username/
 * password login would, and hands it back to the browser via a redirect - the frontend
 * is an SPA, not a server-rendered app, so it can't receive the token any other way.
 *
 * <p>A brand-new Google user gets zero roles: every @PreAuthorize check already rejects
 * that, and JwtAuthFilter additionally refuses to authenticate a zero-role token at all
 * (see its comment), so such an account can do nothing until an admin assigns a role
 * from Administracion &gt; Usuarios - matching the "self-signup, admin approves" flow.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class GoogleOAuth2LoginSuccessHandler implements AuthenticationSuccessHandler {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil;
    private final AuditService auditService;

    @Value("${cslm.frontend.base-url}")
    private String frontendBaseUrl;

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
                                         Authentication authentication) throws IOException {
        OAuth2User oauthUser = (OAuth2User) authentication.getPrincipal();
        String email = oauthUser.getAttribute("email");
        String name = oauthUser.getAttribute("name");

        User user = userRepository.findByEmail(email).orElseGet(() -> provisionUser(email, name));

        List<String> roles = user.getRoles().stream().map(Role::getName).toList();
        String token = jwtUtil.generateToken(user.getUsername(), roles, user.getTokenVersion());
        log.info("Google SSO login for {} ({} role(s))", user.getUsername(), roles.size());

        String redirectUrl = UriComponentsBuilder.fromUriString(frontendBaseUrl + "/oauth2/callback")
                .queryParam("token", token)
                .build().toUriString();
        response.sendRedirect(redirectUrl);
    }

    private User provisionUser(String email, String name) {
        // No password will ever be checked for a GOOGLE user (JwtAuthFilter/AuthService
        // never look at passwordHash for them), but the column is NOT NULL - a random,
        // immediately-discarded value satisfies that without creating a usable credential.
        User user = User.builder()
                .username(email)
                .email(email)
                .fullName(name)
                .passwordHash(passwordEncoder.encode(UUID.randomUUID().toString()))
                .active(true)
                .authProvider("GOOGLE")
                .roles(Set.of())
                .build();
        user = userRepository.save(user);
        auditService.logCreate("User", user.getId());
        log.info("Provisioned new Google SSO user {} - pending role assignment", email);
        return user;
    }
}
