package com.cslm.dto;

import jakarta.validation.constraints.NotBlank;

import java.time.LocalDateTime;
import java.util.Set;

public class TeamDtos {
    public record TeamResponse(Long id, String name, String description, Boolean active,
                                LocalDateTime createdAt, LocalDateTime updatedAt) {}

    public record TeamRequest(@NotBlank String name, String description, Boolean active) {}

    public record TeamMemberResponse(Long id, String username, String email, String fullName,
                                      Boolean active, Set<String> roles) {}
}
