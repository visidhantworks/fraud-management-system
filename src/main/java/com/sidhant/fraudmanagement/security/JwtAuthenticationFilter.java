package com.sidhant.fraudmanagement.security;

import com.sidhant.fraudmanagement.repository.ActiveSessionRepository;
import com.sidhant.fraudmanagement.service.JwtService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final ActiveSessionRepository activeSessionRepository;

    public JwtAuthenticationFilter(JwtService jwtService, ActiveSessionRepository activeSessionRepository) {
        this.jwtService = jwtService;
        this.activeSessionRepository = activeSessionRepository;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return "/api/auth/login".equals(request.getServletPath())
                || ("GET".equals(request.getMethod()) && "/api/auth/csrf".equals(request.getServletPath()));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            filterChain.doFilter(request, response);
            return;
        }

        Claims claims;
        try {
            claims = jwtService.verifiedClaims(header.substring(7));
        } catch (ExpiredJwtException expired) {
            rejectSession(response, true);
            return;
        } catch (JwtException | IllegalArgumentException invalid) {
            rejectSession(response, false);
            return;
        }
        String sessionId = claims.getId();
        if (sessionId == null || sessionId.isBlank() || claims.getSubject() == null) {
            rejectSession(response, false);
            return;
        }
        var user = activeSessionRepository.findActiveIdentity(sessionId, claims.getSubject()).orElse(null);
        if (user == null) {
            rejectSession(response, false);
            return;
        }

        var session = refreshSession(user, sessionId, claims.getSubject(), LocalDateTime.now());
        if (session.identity() == null) {
            rejectSession(response, session.expired());
            return;
        }
        user = session.identity();

        var principal = new AuthenticatedUser(user.getId(), user.getEmail(), sessionId);
        var authorities = List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name()));
        var authentication = UsernamePasswordAuthenticationToken.authenticated(principal, null, authorities);
        authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
        SecurityContextHolder.getContext().setAuthentication(authentication);
        filterChain.doFilter(request, response);
    }

    private record SessionCheck(ActiveSessionRepository.SessionIdentity identity, boolean expired) {}

    private SessionCheck refreshSession(ActiveSessionRepository.SessionIdentity identity, String sessionId,
                                        String email, LocalDateTime now) {
        LocalDateTime cutoff = now.minus(JwtService.IDLE_TIMEOUT);
        LocalDateTime writeCutoff = now.minusSeconds(5);
        var user = identity;
        if (!recentlyActive(user, cutoff)) {
            boolean expired = activeSessionRepository.expireIdleSession(user.getId(), sessionId, now, cutoff) > 0;
            if (expired) {
                return new SessionCheck(null, true);
            }
            // A concurrent request may have refreshed the session just before expiry.
            user = activeSessionRepository.findActiveIdentity(sessionId, email).orElse(null);
            if (!recentlyActive(user, cutoff)) {
                return new SessionCheck(null, false);
            }
        }

        if (!user.getLastActivityAt().isAfter(writeCutoff)
                && activeSessionRepository.touchIfDue(user.getId(), sessionId, now, cutoff, writeCutoff) == 0) {
            // A zero update can mean a concurrent touch, logout or replacement.
            user = activeSessionRepository.findActiveIdentity(sessionId, email).orElse(null);
        }
        return new SessionCheck(recentlyActive(user, cutoff) ? user : null, false);
    }

    private static boolean recentlyActive(ActiveSessionRepository.SessionIdentity user, LocalDateTime cutoff) {
        return user != null && user.getLastActivityAt() != null && user.getLastActivityAt().isAfter(cutoff);
    }

    private void rejectSession(HttpServletResponse response, boolean expired) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/json");
        response.getWriter().write(expired
                ? "{\"code\":\"SESSION_EXPIRED\",\"error\":\"Your session has expired. Please sign in again.\"}"
                : "{\"code\":\"SESSION_INVALID\",\"error\":\"Your session is no longer active. Please sign in again.\"}");
    }
}
