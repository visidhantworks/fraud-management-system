package com.sidhant.fraudmanagement.service;

import com.sidhant.fraudmanagement.dto.request.LoginRequest;
import com.sidhant.fraudmanagement.dto.response.LoginResponse;
import com.sidhant.fraudmanagement.entity.User;
import com.sidhant.fraudmanagement.exception.ActiveSessionException;
import com.sidhant.fraudmanagement.exception.UserNotFoundException;
import com.sidhant.fraudmanagement.repository.UserRepository;
import com.sidhant.fraudmanagement.repository.ActiveSessionRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import java.time.LocalDateTime;
import java.util.UUID;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final ActiveSessionRepository activeSessionRepository;
    public AuthService(UserRepository userRepository,PasswordEncoder passwordEncoder, JwtService jwtService , ActiveSessionRepository activeSessionRepository) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.activeSessionRepository = activeSessionRepository;
    }

    public LoginResponse login(LoginRequest request) {

        User user = userRepository
                .findByEmail(request.getEmail())
                .orElseThrow(() ->
                        new UserNotFoundException("Invalid email or password")
                );

        boolean passwordValid = passwordEncoder.matches(
                request.getPassword(),
                user.getPasswordHash()
        );

        if (!passwordValid) {
            throw new UserNotFoundException("Invalid email or password");
        }
        String sessionId = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        String token = jwtService.generateToken(user, sessionId);
        if (activeSessionRepository.openSession(user.getId(), sessionId, now,
                now.minus(JwtService.IDLE_TIMEOUT), now.minus(JwtService.TOKEN_LIFETIME)) == 0) {
            throw new ActiveSessionException("This account already has an active session.");
        }
        return new LoginResponse(
                user.getId(),
                user.getName(),
                user.getEmail(),
                user.getRole(),
                token
        );
    }
    public void logout(Long userId, String sessionId) {
        activeSessionRepository.logout(userId, sessionId, LocalDateTime.now());
    }
}
