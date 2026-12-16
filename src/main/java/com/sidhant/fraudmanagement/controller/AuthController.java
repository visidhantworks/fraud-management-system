package com.sidhant.fraudmanagement.controller;

import com.sidhant.fraudmanagement.dto.request.LoginRequest;
import com.sidhant.fraudmanagement.dto.response.LoginResponse;
import com.sidhant.fraudmanagement.security.AuthenticatedUser;
import com.sidhant.fraudmanagement.service.AuthService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(
            @Valid @RequestBody LoginRequest request
    ) {
        LoginResponse response = authService.login(request);
        return ResponseEntity.ok(response);
    }
    @PostMapping("/logout")
    public ResponseEntity<String> logout(@AuthenticationPrincipal AuthenticatedUser user) {

        authService.logout(user.id(), user.sessionId());

        return ResponseEntity.ok("Logout successful");
    }
}
