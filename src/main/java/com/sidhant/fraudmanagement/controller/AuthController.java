package com.sidhant.fraudmanagement.controller;

import com.sidhant.fraudmanagement.dto.request.LoginRequest;
import com.sidhant.fraudmanagement.dto.response.LoginResponse;
import com.sidhant.fraudmanagement.security.AuthenticatedUser;
import com.sidhant.fraudmanagement.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final CsrfTokenRepository csrfTokenRepository;

    public AuthController(AuthService authService, CsrfTokenRepository csrfTokenRepository) {
        this.authService = authService;
        this.csrfTokenRepository = csrfTokenRepository;
    }

    public record CsrfResponse(String headerName, String token) {}

    @GetMapping("/csrf")
    public ResponseEntity<CsrfResponse> csrfToken(CsrfToken token) {
        // Accessing the deferred token issues the cookie if necessary. Return the
        // masked token to the same-origin client without allowing it to be cached.
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new CsrfResponse(token.getHeaderName(), token.getToken()));
    }

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request,
                                               HttpServletRequest servletRequest,
                                               HttpServletResponse servletResponse) {
        LoginResponse response = authService.login(request);
        // Custom JWT login does not invoke Spring's interactive login strategy.
        // Explicitly discard the previous CSRF cookie after a successful login.
        csrfTokenRepository.saveToken(null, servletRequest, servletResponse);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/logout")
    public ResponseEntity<String> logout(@AuthenticationPrincipal AuthenticatedUser user,
                                         HttpServletRequest request,
                                         HttpServletResponse response) {
        authService.logout(user.id(), user.sessionId());
        csrfTokenRepository.saveToken(null, request, response);
        return ResponseEntity.ok("Logout successful");
    }
}
