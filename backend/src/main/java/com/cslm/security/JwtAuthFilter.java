package com.cslm.security;

import com.cslm.domain.User;
import com.cslm.repository.UserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class JwtAuthFilter extends OncePerRequestFilter {

    private static final String MDC_USER_KEY = "user";

    private final JwtUtil jwtUtil;
    private final UserRepository userRepository;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            String token = header.substring(7);
            try {
                if (jwtUtil.isValid(token) && SecurityContextHolder.getContext().getAuthentication() == null) {
                    String username = jwtUtil.getUsername(token);

                    // Revocation check: a role/password change (see UserService) bumps
                    // token_version, and deactivating a user flips active to false. Either
                    // one makes an already-issued token - still cryptographically valid and
                    // unexpired - stop being accepted here, instead of staying usable for up
                    // to cslm.jwt.expiration-minutes after the change.
                    Optional<User> currentUser = userRepository.findByUsername(username);
                    boolean stillValid = currentUser.isPresent()
                            && Boolean.TRUE.equals(currentUser.get().getActive())
                            && currentUser.get().getTokenVersion() == jwtUtil.getTokenVersion(token);

                    if (stillValid) {
                        List<String> roles = jwtUtil.getRoles(token);
                        List<GrantedAuthority> authorities = roles == null ? List.of() :
                                roles.stream().map(r -> (GrantedAuthority) new SimpleGrantedAuthority("ROLE_" + r)).toList();

                        // A token with no roles (a Google SSO user an admin hasn't assigned one
                        // to yet - see GoogleOAuth2LoginSuccessHandler) never gets authenticated
                        // here, not even as a plain "authenticated but no role" principal: every
                        // business endpoint only checks roles, never bare authentication, so
                        // leaving this unauthenticated is what makes "no role = no API access at
                        // all" actually hold, instead of only blocking the write endpoints that
                        // happen to carry an explicit @PreAuthorize.
                        if (!authorities.isEmpty()) {
                            var authToken = new UsernamePasswordAuthenticationToken(username, null, authorities);
                            authToken.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                            SecurityContextHolder.getContext().setAuthentication(authToken);
                            MDC.put(MDC_USER_KEY, username);
                        }
                    }
                }
            } catch (Exception ignored) {
                SecurityContextHolder.clearContext();
            }
        }
        try {
            filterChain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_USER_KEY);
        }
    }
}
