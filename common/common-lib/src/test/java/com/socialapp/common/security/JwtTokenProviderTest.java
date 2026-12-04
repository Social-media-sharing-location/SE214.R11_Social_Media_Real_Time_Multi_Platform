package com.socialapp.common.security;

import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class JwtTokenProviderTest {

    private static final String SECRET = "test-secret-that-is-at-least-256-bits-long-for-hmac-sha-256";
    private final JwtTokenProvider provider = new JwtTokenProvider(SECRET, 60_000, 60_000);

    @Test
    void validatesOnlyAccessTokensForApiAuthorization() {
        String access = provider.generateAccessToken("user-1", List.of("USER"));
        String refresh = provider.generateRefreshToken("user-1");

        assertThat(provider.validateAccessToken(access)).isTrue();
        assertThat(provider.validateAccessToken(refresh)).isFalse();
        assertThat(provider.validateToken(refresh)).isTrue();
    }

    @Test
    void rejectsMalformedToken() {
        assertThat(provider.validateAccessToken("not-a-jwt")).isFalse();
    }

    @Test
    void rejectsUnsignedAccessClaims() {
        String unsigned = Jwts.builder()
                .subject("user-1")
                .claim("type", "access")
                .compact();

        assertThat(provider.validateAccessToken(unsigned)).isFalse();
        assertThat(provider.validateToken(unsigned)).isFalse();
    }

    @Test
    void rejectsAccessTokenSignedByAnotherIssuerKey() {
        var otherIssuer = new JwtTokenProvider(
                "demo-secret-that-is-at-least-256-bits-long-for-hmac-sha-256", 60_000, 60_000);
        String token = otherIssuer.generateAccessToken("user-2", List.of("USER"));

        assertThat(otherIssuer.validateAccessToken(token)).isTrue();
        assertThat(provider.validateAccessToken(token)).isFalse();
        assertThat(provider.validateToken(token)).isFalse();
    }

    @Test
    void rejectsExpiredAccessTokenEvenWithValidSignature() {
        var expiredIssuer = new JwtTokenProvider(SECRET, -60_000, 60_000);
        String expired = expiredIssuer.generateAccessToken("user-1", List.of("USER"));

        assertThat(provider.validateAccessToken(expired)).isFalse();
        assertThat(provider.validateToken(expired)).isFalse();
    }
}
