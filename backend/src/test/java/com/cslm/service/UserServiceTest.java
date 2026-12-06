package com.cslm.service;

import com.cslm.audit.AuditService;
import com.cslm.domain.Role;
import com.cslm.domain.User;
import com.cslm.dto.UserDtos.CreateUserRequest;
import com.cslm.dto.UserDtos.UpdateUserRequest;
import com.cslm.dto.UserDtos.UserResponse;
import com.cslm.exception.BadRequestException;
import com.cslm.repository.RoleRepository;
import com.cslm.repository.TeamRepository;
import com.cslm.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class UserServiceTest {

    private final UserRepository userRepository = mock(UserRepository.class);
    private final RoleRepository roleRepository = mock(RoleRepository.class);
    private final TeamRepository teamRepository = mock(TeamRepository.class);
    private final PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
    private final AuditService auditService = mock(AuditService.class);

    private final UserService service =
            new UserService(userRepository, roleRepository, teamRepository, passwordEncoder, auditService);

    private final Role viewerRole = Role.builder().id(1L).name("VIEWER").build();
    private final Role operatorRole = Role.builder().id(2L).name("OPERATOR").build();

    @Test
    void createRejectsMoreThanOneRole() {
        CreateUserRequest request = new CreateUserRequest(
                "jdoe", "jdoe@cslm.example.com", "John Doe", "Secret123!",
                List.of("VIEWER", "OPERATOR"), null);

        assertThatThrownBy(() -> service.create(request))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("only have one role");
        verify(userRepository, never()).save(any());
    }

    @Test
    void createAcceptsExactlyOneRole() {
        when(userRepository.existsByUsername("jdoe")).thenReturn(false);
        when(userRepository.existsByEmail("jdoe@cslm.example.com")).thenReturn(false);
        when(roleRepository.findByName("VIEWER")).thenReturn(Optional.of(viewerRole));
        when(passwordEncoder.encode(any())).thenReturn("hashed");
        when(userRepository.save(any())).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setId(1L);
            return u;
        });

        CreateUserRequest request = new CreateUserRequest(
                "jdoe", "jdoe@cslm.example.com", "John Doe", "Secret123!", List.of("VIEWER"), null);

        UserResponse response = service.create(request);

        assertThat(response.roles()).containsExactly("VIEWER");
        verify(auditService).logCreate("User", 1L);
    }

    @Test
    void updateRejectsMoreThanOneRole() {
        User existing = User.builder().id(1L).username("jdoe").email("jdoe@cslm.example.com")
                .passwordHash("hashed").roles(Set.of(viewerRole)).build();
        when(userRepository.findById(1L)).thenReturn(Optional.of(existing));

        UpdateUserRequest request = new UpdateUserRequest(null, null, null, null, List.of("VIEWER", "OPERATOR"), null);

        assertThatThrownBy(() -> service.update(1L, request))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("only have one role");
        verify(userRepository, never()).save(any());
    }

    @Test
    void updateAllowsClearingToZeroRolesToSuspendAnAccount() {
        User existing = User.builder().id(1L).username("jdoe").email("jdoe@cslm.example.com")
                .passwordHash("hashed").roles(Set.of(viewerRole)).build();
        when(userRepository.findById(1L)).thenReturn(Optional.of(existing));
        when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        UpdateUserRequest request = new UpdateUserRequest(null, null, null, null, List.of(), null);

        UserResponse response = service.update(1L, request);

        assertThat(response.roles()).isEmpty();
    }

    @Test
    void updateSwapsOneRoleForAnother() {
        User existing = User.builder().id(1L).username("jdoe").email("jdoe@cslm.example.com")
                .passwordHash("hashed").roles(Set.of(viewerRole)).build();
        when(userRepository.findById(1L)).thenReturn(Optional.of(existing));
        when(roleRepository.findByName("OPERATOR")).thenReturn(Optional.of(operatorRole));
        when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        UpdateUserRequest request = new UpdateUserRequest(null, null, null, null, List.of("OPERATOR"), null);

        UserResponse response = service.update(1L, request);

        assertThat(response.roles()).containsExactly("OPERATOR");
    }

    @Test
    void updateLeavesRolesUntouchedWhenRolesFieldIsOmitted() {
        User existing = User.builder().id(1L).username("jdoe").email("jdoe@cslm.example.com")
                .passwordHash("hashed").roles(Set.of(viewerRole)).build();
        when(userRepository.findById(1L)).thenReturn(Optional.of(existing));
        when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        UpdateUserRequest request = new UpdateUserRequest(null, null, null, null, null, null);

        UserResponse response = service.update(1L, request);

        assertThat(response.roles()).containsExactly("VIEWER");
        verify(roleRepository, never()).findByName(any());
    }

    @Test
    void updateBumpsTokenVersionWhenRolesChangeSoOldTokensStopWorking() {
        User existing = User.builder().id(1L).username("jdoe").email("jdoe@cslm.example.com")
                .passwordHash("hashed").roles(Set.of(viewerRole)).tokenVersion(5).build();
        when(userRepository.findById(1L)).thenReturn(Optional.of(existing));
        when(roleRepository.findByName("OPERATOR")).thenReturn(Optional.of(operatorRole));
        when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        UpdateUserRequest request = new UpdateUserRequest(null, null, null, null, List.of("OPERATOR"), null);

        service.update(1L, request);

        assertThat(existing.getTokenVersion()).isEqualTo(6);
    }

    @Test
    void updateBumpsTokenVersionWhenPasswordChangesSoOldTokensStopWorking() {
        User existing = User.builder().id(1L).username("jdoe").email("jdoe@cslm.example.com")
                .passwordHash("hashed").roles(Set.of(viewerRole)).tokenVersion(0).build();
        when(userRepository.findById(1L)).thenReturn(Optional.of(existing));
        when(passwordEncoder.encode("NewSecret123!")).thenReturn("new-hash");
        when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        UpdateUserRequest request = new UpdateUserRequest(null, null, null, "NewSecret123!", null, null);

        service.update(1L, request);

        assertThat(existing.getTokenVersion()).isEqualTo(1);
    }

    @Test
    void updateLeavesTokenVersionUntouchedWhenOnlyProfileFieldsChange() {
        User existing = User.builder().id(1L).username("jdoe").email("jdoe@cslm.example.com")
                .passwordHash("hashed").roles(Set.of(viewerRole)).tokenVersion(3).build();
        when(userRepository.findById(1L)).thenReturn(Optional.of(existing));
        when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        UpdateUserRequest request = new UpdateUserRequest(null, "New Name", null, null, null, null);

        service.update(1L, request);

        assertThat(existing.getTokenVersion()).isEqualTo(3);
    }
}
