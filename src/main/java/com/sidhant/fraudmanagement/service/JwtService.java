package com.sidhant.fraudmanagement.service;

import com.sidhant.fraudmanagement.entity.User;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;

@Service
public class JwtService {

    public static final Duration IDLE_TIMEOUT = Duration.ofMinutes(30);
    public static final Duration TOKEN_LIFETIME = Duration.ofHours(1);

    private final SecretKey signingKey;
    private final JwtParser parser;

    public JwtService(@Value("${jwt.secret}") String secret) {
        signingKey = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        parser = Jwts.parser().verifyWith(signingKey).build();
    }

    public String generateToken(User user, String sessionId) {
        Instant now = Instant.now();
        return Jwts.builder()
                .id(sessionId)
                .subject(user.getEmail())
                .claim("userId", user.getId())
                .claim("role", user.getRole().name())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(TOKEN_LIFETIME)))
                .signWith(signingKey)
                .compact();
    }

    public Claims verifiedClaims(String token) {
        return parser.parseSignedClaims(token).getPayload();
    }
}
