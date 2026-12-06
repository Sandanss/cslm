package com.cslm.service;

import com.cslm.domain.Role;
import com.cslm.domain.User;
import com.cslm.dto.AuthDtos.LoginRequest;
import com.cslm.dto.AuthDtos.LoginResponse;
import com.cslm.repository.UserRepository;
import com.cslm.security.JwtProperties;
import com.cslm.security.JwtUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AuthServiceTest {

    private final AuthenticationManager authenticationManager = mock(AuthenticationManager.class);
    private final UserRepository userRepository = mock(UserRepository.class);
    private final JwtUtil jwtUtil = mock(JwtUtil.class);
    private final JwtProperties jwtProperties = new JwtProperties();

    private final AuthService authService =
            new AuthService(authenticationManager, userRepository, jwtUtil, jwtProperties);

    @BeforeEach
    void setUp() {
        jwtProperties.setSecret("unit-test-secret");
        jwtProperties.setExpirationMinutes(480);
    }

    @Test
    void loginReturnsTokenAndRolesOnSuccess() {
        Role adminRole = Role.builder().name("ADMIN").build();
        User user = User.builder()
                .username("jsmith")
                .email("jsmith@cslm.example.com")
                .active(true)
                .roles(Set.of(adminRole))
                .tokenVersion(0)
                .build();

        when(userRepository.findByUsername("jsmith")).thenReturn(Optional.of(user));
        when(jwtUtil.generateToken("jsmith", List.of("ADMIN"), 0)).thenReturn("signed-jwt-token");

        LoginResponse response = authService.login(new LoginRequest("jsmith", "Secret123!"));

        assertThat(response.token()).isEqualTo("signed-jwt-token");
        assertThat(response.username()).isEqualTo("jsmith");
        assertThat(response.roles()).containsExactly("ADMIN");
        assertThat(response.expiresAt()).isNotNull();

        verify(authenticationManager).authenticate(
                org.mockito.ArgumentMatchers.argThat(auth ->
                        auth instanceof UsernamePasswordAuthenticationToken && "jsmith".equals(auth.getName())));
    }

    @Test
    void loginPropagatesBadCredentialsFromAuthenticationManager() {
        when(authenticationManager.authenticate(any()))
                .thenThrow(new BadCredentialsException("Invalid username or password"));

        assertThatThrownBy(() -> authService.login(new LoginRequest("jsmith", "wrong")))
                .isInstanceOf(BadCredentialsException.class);

        verifyNoInteractions(userRepository);
        verifyNoInteractions(jwtUtil);
    }

    @Test
    void loginThrowsWhenAuthenticatedUserDisappearedFromRepository() {
        // The AuthenticationManager succeeded (credentials matched) but the user row is gone -
        // this is the defensive branch in AuthService guarding against that inconsistency.
        when(userRepository.findByUsername("ghost")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.login(new LoginRequest("ghost", "whatever")))
                .isInstanceOf(BadCredentialsException.class);

        verifyNoInteractions(jwtUtil);
    }
}
