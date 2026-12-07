package com.ashutosh.airBnbApp.security;

import com.ashutosh.airBnbApp.entity.User;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Date;
import java.util.stream.Collectors;

@Service
public class JWTService {
    private final Clock clock;

    @Value("${jwt.secretKey}")
    private String jwtSecretKey;

    @Value("${jwt.access-token-seconds:600}")
    private long accessTokenSeconds;

    @Value("${jwt.refresh-token-seconds:15552000}")
    private long refreshTokenSeconds;

    public JWTService(Clock clock) {
        this.clock = clock;
    }

    @PostConstruct
    void validateConfiguration() {
        if (jwtSecretKey == null || jwtSecretKey.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException("JWT_SECRET_KEY must contain at least 32 UTF-8 bytes");
        }
        if (accessTokenSeconds < 60 || refreshTokenSeconds < accessTokenSeconds) {
            throw new IllegalStateException("JWT token lifetimes are invalid");
        }
    }

    private SecretKey getSecretKey() {
        return Keys.hmacShaKeyFor(jwtSecretKey.getBytes(StandardCharsets.UTF_8));
    }

    public String generateAccessToken(User user) {
        return generate(user, accessTokenSeconds, "access");
    }

    public String generateRefreshToken(User user) {
        return generate(user, refreshTokenSeconds, "refresh");
    }

    private String generate(User user, long lifetimeSeconds, String tokenType) {
        var now = clock.instant();
        var roles = user.getRoles().stream().map(Enum::name).sorted().collect(Collectors.toList());
        return Jwts.builder()
                .subject(user.getId().toString())
                .claim("email", user.getEmail())
                .claim("roles", roles)
                .claim("token_type", tokenType)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(lifetimeSeconds)))
                .signWith(getSecretKey())
                .compact();
    }

    public Long getUserIdFromAccessToken(String token) {
        return getUserIdFromToken(token, "access");
    }

    public Long getUserIdFromRefreshToken(String token) {
        return getUserIdFromToken(token, "refresh");
    }

    private Long getUserIdFromToken(String token, String expectedType) {
        Claims claims = Jwts.parser().verifyWith(getSecretKey()).build()
                .parseSignedClaims(token).getPayload();
        if (!expectedType.equals(claims.get("token_type", String.class))) {
            throw new io.jsonwebtoken.MalformedJwtException("Unexpected token type");
        }
        return Long.valueOf(claims.getSubject());
    }
}
