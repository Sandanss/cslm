package com.cslm.security;

import com.cslm.audit.AuditService;
import com.cslm.domain.Role;
import com.cslm.domain.User;
import com.cslm.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GoogleOAuth2LoginSuccessHandlerTest {

    private final UserRepository userRepository = mock(UserRepository.class);
    private final PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
    private final JwtUtil jwtUtil = mock(JwtUtil.class);
    private final AuditService auditService = mock(AuditService.class);

    private final GoogleOAuth2LoginSuccessHandler handler =
            new GoogleOAuth2LoginSuccessHandler(userRepository, passwordEncoder, jwtUtil, auditService);

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(handler, "frontendBaseUrl", "http://localhost:5173");
    }

    @Test
    void provisionsANewUserWithNoRolesOnFirstGoogleLogin() throws Exception {
        Authentication authentication = new TestingAuthenticationToken(
                oauthUser("new.user@example.com", "New User"), null);
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        when(userRepository.findByEmail("new.user@example.com")).thenReturn(Optional.empty());
        when(passwordEncoder.encode(any())).thenReturn("irrelevant-random-hash");
        when(userRepository.save(any())).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setId(42L);
            return u;
        });
        when(jwtUtil.generateToken("new.user@example.com", List.of(), 0)).thenReturn("signed-jwt");

        handler.onAuthenticationSuccess(request, response, authentication);

        ArgumentCaptor<User> savedCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(savedCaptor.capture());
        User saved = savedCaptor.getValue();
        assertThat(saved.getUsername()).isEqualTo("new.user@example.com");
        assertThat(saved.getEmail()).isEqualTo("new.user@example.com");
        assertThat(saved.getFullName()).isEqualTo("New User");
        assertThat(saved.getAuthProvider()).isEqualTo("GOOGLE");
        assertThat(saved.getRoles()).isEmpty();
        assertThat(saved.getActive()).isTrue();

        verify(auditService).logCreate("User", 42L);
        assertThat(response.getRedirectedUrl()).isEqualTo("http://localhost:5173/oauth2/callback?token=signed-jwt");
    }

    @Test
    void reusesAnExistingAccountMatchedByEmailInsteadOfCreatingADuplicate() throws Exception {
        User existing = User.builder().id(7L).username("admin").email("admin@cslm.example.com")
                .fullName("Admin").authProvider("LOCAL")
                .roles(Set.of(Role.builder().id(1L).name("ADMIN").build()))
                .build();
        Authentication authentication = new TestingAuthenticationToken(
                oauthUser("admin@cslm.example.com", "Admin User"), null);
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        when(userRepository.findByEmail("admin@cslm.example.com")).thenReturn(Optional.of(existing));
        when(jwtUtil.generateToken("admin", List.of("ADMIN"), 0)).thenReturn("signed-jwt-admin");

        handler.onAuthenticationSuccess(request, response, authentication);

        verify(userRepository, never()).save(any());
        verify(auditService, never()).logCreate(any(), any());
        assertThat(response.getRedirectedUrl()).isEqualTo("http://localhost:5173/oauth2/callback?token=signed-jwt-admin");
    }

    private OAuth2User oauthUser(String email, String name) {
        Map<String, Object> attributes = Map.of("email", email, "name", name, "sub", "google-subject-id");
        return new DefaultOAuth2User(List.of(new SimpleGrantedAuthority("ROLE_USER")), attributes, "sub");
    }
}
