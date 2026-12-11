package com.auth.practice.infrastructure.security.jwt;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import java.nio.charset.StandardCharsets;
import java.util.Date;

import static org.assertj.core.api.Assertions.*;

class JwtProviderTest {

    private static final String SECRET = "test-secret-key-must-be-at-least-256-bits-long-for-hs256";

    private JwtProvider jwtProvider;

    @BeforeEach
    void setUp() {
        jwtProvider = new JwtProvider(props(SECRET));
    }

    private static JwtProperties props(String secret) {
        JwtProperties props = new JwtProperties();
        props.setSecret(secret);
        props.setAccessTokenExpiryMs(900000L);
        props.setRefreshTokenExpiryMs(604800000L);
        return props;
    }

    @Test
    void generateAccessToken_returns_valid_token() {
        String token = jwtProvider.generateAccessToken(1L, "USER");
        assertThat(jwtProvider.validateToken(token)).isTrue();
        assertThat(jwtProvider.getUserId(token)).isEqualTo(1L);
        assertThat(jwtProvider.getRole(token)).isEqualTo("USER");
    }

    @Test
    void generateRefreshToken_returns_valid_token_with_jti() {
        String token = jwtProvider.generateRefreshToken(1L);
        assertThat(jwtProvider.validateToken(token)).isTrue();
        assertThat(jwtProvider.getUserId(token)).isEqualTo(1L);
        assertThat(jwtProvider.getJti(token)).isNotEmpty();
    }

    @Test
    void each_refreshToken_has_unique_jti() {
        String token1 = jwtProvider.generateRefreshToken(1L);
        String token2 = jwtProvider.generateRefreshToken(1L);
        assertThat(jwtProvider.getJti(token1)).isNotEqualTo(jwtProvider.getJti(token2));
    }

    @Test
    void validateToken_returns_false_for_tampered_token() {
        String token = jwtProvider.generateAccessToken(1L, "USER");
        assertThat(jwtProvider.validateToken(token + "tampered")).isFalse();
    }

    // [왜?] 만료 토큰을 sleep으로 만들면 느리고 흔들린다. 만료 시간이 과거인 토큰을 직접 만들어 검증한다.
    @Test
    void validateToken_returns_false_for_expired_token() {
        String expired = Jwts.builder()
                .subject("1")
                .claim("type", "access")
                .expiration(new Date(System.currentTimeMillis() - 1000))
                .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)))
                .compact();

        assertThat(jwtProvider.validateToken(expired)).isFalse();
        assertThat(jwtProvider.isAccessToken(expired)).isFalse();
    }

    // [보안] 토큰 종류 구분: 같은 키로 서명되므로 type claim이 없으면 서로 대체 사용이 가능하다.
    @Test
    void access_token_is_not_a_refresh_token() {
        String accessToken = jwtProvider.generateAccessToken(1L, "USER");

        assertThat(jwtProvider.isAccessToken(accessToken)).isTrue();
        assertThat(jwtProvider.isRefreshToken(accessToken)).isFalse();
    }

    @Test
    void refresh_token_is_not_an_access_token() {
        String refreshToken = jwtProvider.generateRefreshToken(1L);

        assertThat(jwtProvider.isRefreshToken(refreshToken)).isTrue();
        assertThat(jwtProvider.isAccessToken(refreshToken)).isFalse();
    }

    @Test
    void token_without_type_claim_is_neither_access_nor_refresh() {
        // type claim이 없는 예전 토큰(이 프로젝트 초기 버전)을 흉내 낸다.
        String legacy = io.jsonwebtoken.Jwts.builder()
                .subject("1")
                .claim("role", "USER")
                .expiration(new java.util.Date(System.currentTimeMillis() + 60000))
                .signWith(io.jsonwebtoken.security.Keys.hmacShaKeyFor(
                        "test-secret-key-must-be-at-least-256-bits-long-for-hs256".getBytes()))
                .compact();

        assertThat(jwtProvider.validateToken(legacy)).isTrue();
        assertThat(jwtProvider.isAccessToken(legacy)).isFalse();
        assertThat(jwtProvider.isRefreshToken(legacy)).isFalse();
    }

    @Test
    void blank_secret_fails_fast_with_clear_message() {
        assertThatThrownBy(() -> new JwtProvider(props(" ")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jwt.secret");
    }

    @Test
    void short_secret_fails_fast_with_clear_message() {
        assertThatThrownBy(() -> new JwtProvider(props("too-short")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("최소 32바이트");
    }
}
