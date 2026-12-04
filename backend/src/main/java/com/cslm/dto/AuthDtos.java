package com.cslm.dto;

import jakarta.validation.constraints.NotBlank;

import java.time.LocalDateTime;
import java.util.List;

public class AuthDtos {

    public record LoginRequest(
            @NotBlank String username,
            @NotBlank String password
    ) {}

    public record LoginResponse(
            String token,
            String username,
            List<String> roles,
            LocalDateTime expiresAt
    ) {}

    // Tells the frontend whether to offer "Sign in with Google" - driven entirely by
    // cslm.sso.google.enabled, so the UI always matches what the backend will actually do.
    public record AuthConfigResponse(boolean googleSsoEnabled) {}
}
