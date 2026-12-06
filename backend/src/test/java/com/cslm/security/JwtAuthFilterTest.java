package com.cslm.security;

import com.cslm.domain.User;
import com.cslm.repository.UserRepository;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * JwtAuthFilter is what makes "a Google SSO user with no roles yet can't call any API"
 * actually hold (see its own comment on why). These tests lock that behavior in using a
 * real JwtUtil, since the interesting part is exactly how the filter reacts to the roles
 * claim a real token carries.
 */
class JwtAuthFilterTest {

    private final JwtProperties jwtProperties = new JwtProperties();
    private final UserRepository userRepository = mock(UserRepository.class);
    private JwtUtil jwtUtil;
    private JwtAuthFilter filter;

    @BeforeEach
    void setUp() {
        jwtProperties.setSecret("unit-test-secret-for-jwtauthfilter-0123456789");
        jwtProperties.setExpirationMinutes(60);
        jwtUtil = new JwtUtil(jwtProperties);
        filter = new JwtAuthFilter(jwtUtil, userRepository);
        SecurityContextHolder.clearContext();
    }

    private User activeUser(String username, int tokenVersion) {
        return User.builder().username(username).active(true).tokenVersion(tokenVersion).build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void authenticatesARequestCarryingRolesInTheToken() throws Exception {
        String token = jwtUtil.generateToken("jsmith", List.of("ADMIN"), 0);
        when(userRepository.findByUsername("jsmith")).thenReturn(Optional.of(activeUser("jsmith", 0)));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getName()).isEqualTo("jsmith");
        assertThat(auth.getAuthorities()).extracting(GrantedAuthority::getAuthority).containsExactly("ROLE_ADMIN");
        verify(chain).doFilter(request, response);
    }

    @Test
    void neverAuthenticatesATokenWithNoRoles() throws Exception {
        // This is the exact shape of a freshly self-provisioned Google SSO user's token.
        String token = jwtUtil.generateToken("pending.user@example.com", List.of(), 0);
        when(userRepository.findByUsername("pending.user@example.com"))
                .thenReturn(Optional.of(activeUser("pending.user@example.com", 0)));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        // The filter still lets the request through - it's the lack of authentication,
        // enforced later by anyRequest().authenticated(), that actually blocks it.
        verify(chain).doFilter(request, response);
    }

    @Test
    void leavesTheRequestUnauthenticatedWhenThereIsNoAuthorizationHeader() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(chain).doFilter(request, response);
    }

    @Test
    void clearsContextAndContinuesWhenTheTokenIsInvalid() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer not-a-real-jwt");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(chain).doFilter(request, response);
    }

    @Test
    void rejectsATokenWhoseVersionNoLongerMatchesTheUserRecord() throws Exception {
        // Simulates a role/password change bumping token_version (see UserService) after
        // this token was issued: still a valid signature, still unexpired, but stale.
        String token = jwtUtil.generateToken("jsmith", List.of("ADMIN"), 0);
        when(userRepository.findByUsername("jsmith")).thenReturn(Optional.of(activeUser("jsmith", 1)));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(chain).doFilter(request, response);
    }

    @Test
    void rejectsATokenForAUserWhoHasBeenDeactivated() throws Exception {
        String token = jwtUtil.generateToken("jsmith", List.of("ADMIN"), 0);
        User deactivated = activeUser("jsmith", 0);
        deactivated.setActive(false);
        when(userRepository.findByUsername("jsmith")).thenReturn(Optional.of(deactivated));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(chain).doFilter(request, response);
    }

    @Test
    void rejectsATokenForAUserThatNoLongerExists() throws Exception {
        String token = jwtUtil.generateToken("deleted.user", List.of("ADMIN"), 0);
        when(userRepository.findByUsername("deleted.user")).thenReturn(Optional.empty());
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(chain).doFilter(request, response);
    }
}
