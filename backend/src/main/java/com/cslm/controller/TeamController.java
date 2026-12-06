package com.cslm.controller;

import com.cslm.dto.TeamDtos.TeamMemberResponse;
import com.cslm.dto.TeamDtos.TeamRequest;
import com.cslm.dto.TeamDtos.TeamResponse;
import com.cslm.service.TeamService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/teams")
@RequiredArgsConstructor
public class TeamController {

    private final TeamService teamService;

    @GetMapping
    public List<TeamResponse> findAll() {
        return teamService.findAll();
    }

    @GetMapping("/{id}")
    public TeamResponse findById(@PathVariable Long id) {
        return teamService.findById(id);
    }

    // Members of the signed-in user's own team: open to any authenticated role
    // (ADMIN/OPERATOR/VIEWER) so a non-admin can see their teammates.
    @GetMapping("/my-members")
    public List<TeamMemberResponse> myMembers() {
        return teamService.myTeamMembers();
    }

    // The signed-in user's own team (null if unassigned) - lets OPERATOR/VIEWER default
    // certificate/secret lists and the dashboard to "my team only" with an opt-out toggle.
    @GetMapping("/my-team")
    public TeamResponse myTeam() {
        return teamService.myTeam();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    public TeamResponse create(@Valid @RequestBody TeamRequest request) {
        return teamService.create(request);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public TeamResponse update(@PathVariable Long id, @Valid @RequestBody TeamRequest request) {
        return teamService.update(id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('ADMIN')")
    public void delete(@PathVariable Long id) {
        teamService.delete(id);
    }
}
