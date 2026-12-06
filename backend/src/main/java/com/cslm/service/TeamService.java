package com.cslm.service;

import com.cslm.audit.AuditService;
import com.cslm.domain.Role;
import com.cslm.domain.Team;
import com.cslm.domain.User;
import com.cslm.dto.TeamDtos.TeamMemberResponse;
import com.cslm.dto.TeamDtos.TeamRequest;
import com.cslm.dto.TeamDtos.TeamResponse;
import com.cslm.exception.ResourceNotFoundException;
import com.cslm.repository.TeamRepository;
import com.cslm.repository.UserRepository;
import com.cslm.security.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional
public class TeamService {

    private final TeamRepository teamRepository;
    private final UserRepository userRepository;
    private final AuditService auditService;

    public List<TeamResponse> findAll() {
        return teamRepository.findAll().stream().map(this::toResponse).toList();
    }

    /**
     * Members of the signed-in user's own team, so a non-admin (e.g. OPERATOR) can see who
     * they work with without needing the admin-only /admin/users endpoint.
     */
    public List<TeamMemberResponse> myTeamMembers() {
        User me = userRepository.findByUsername(CurrentUser.username()).orElse(null);
        if (me == null || me.getTeam() == null) {
            return List.of();
        }
        return userRepository.findByTeam_Id(me.getTeam().getId()).stream()
                .map(u -> new TeamMemberResponse(u.getId(), u.getUsername(), u.getEmail(), u.getFullName(),
                        u.getActive(), u.getRoles().stream().map(Role::getName).collect(Collectors.toSet())))
                .toList();
    }

    /**
     * The signed-in user's own team, or null if they have none assigned yet. Lets the
     * frontend default certificate/secret lists and the dashboard to "my team only"
     * without needing the admin-only /admin/users lookup.
     */
    public TeamResponse myTeam() {
        User me = userRepository.findByUsername(CurrentUser.username()).orElse(null);
        return (me == null || me.getTeam() == null) ? null : toResponse(me.getTeam());
    }

    public TeamResponse findById(Long id) {
        return toResponse(getEntity(id));
    }

    public TeamResponse create(TeamRequest request) {
        Team team = Team.builder()
                .name(request.name())
                .description(request.description())
                .active(request.active() == null || request.active())
                .build();
        team = teamRepository.save(team);
        auditService.logCreate("Team", team.getId());
        return toResponse(team);
    }

    public TeamResponse update(Long id, TeamRequest request) {
        Team team = getEntity(id);
        auditService.logFieldChange("Team", id, "name", team.getName(), request.name());
        auditService.logFieldChange("Team", id, "description", team.getDescription(), request.description());
        auditService.logFieldChange("Team", id, "active", team.getActive(), request.active());
        team.setName(request.name());
        team.setDescription(request.description());
        if (request.active() != null) {
            team.setActive(request.active());
        }
        return toResponse(teamRepository.save(team));
    }

    public void delete(Long id) {
        Team team = getEntity(id);
        teamRepository.delete(team);
        auditService.logDelete("Team", id);
    }

    private Team getEntity(Long id) {
        return teamRepository.findById(id).orElseThrow(() -> ResourceNotFoundException.of("Team", id));
    }

    private TeamResponse toResponse(Team t) {
        return new TeamResponse(t.getId(), t.getName(), t.getDescription(), t.getActive(), t.getCreatedAt(), t.getUpdatedAt());
    }
}
