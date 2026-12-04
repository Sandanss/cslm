package com.cslm.controller;

import com.cslm.dto.AuthDtos.AuthConfigResponse;
import com.cslm.dto.AuthDtos.LoginRequest;
import com.cslm.dto.AuthDtos.LoginResponse;
import com.cslm.security.GoogleSsoProperties;
import com.cslm.service.AuthService;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final GoogleSsoProperties googleSsoProperties;

    @PostMapping("/login")
    @SecurityRequirements
    public LoginResponse login(@Valid @RequestBody LoginRequest request) {
        return authService.login(request);
    }

    @GetMapping("/config")
    @SecurityRequirements
    public AuthConfigResponse config() {
        return new AuthConfigResponse(googleSsoProperties.isEnabled());
    }
}
