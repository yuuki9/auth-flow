package com.auth.practice.application.auth;

import com.auth.practice.domain.user.User;
import com.auth.practice.domain.user.UserRepository;
import com.auth.practice.domain.user.UserRole;
import com.auth.practice.infrastructure.security.jwt.JwtProperties;
import com.auth.practice.infrastructure.security.jwt.JwtProvider;
import com.auth.practice.presentation.dto.TokenResponse;
import com.auth.practice.support.InMemoryRefreshTokenRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.*;

// [왜?] Mockito mock 대신 인메모리 저장소를 쓴다.
//        RTR의 핵심은 "소비된 토큰이 다시 통과하지 못하는가"라는 상태 변화이므로,
//        호출 횟수(verify)보다 실제 저장소 상태로 검증해야 의미가 있다.
class AuthServiceTest {

    private InMemoryRefreshTokenRepository tokenRepository;
    private UserRepository userRepository;
    private JwtProvider jwtProvider;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        JwtProperties props = new JwtProperties();
        props.setSecret("test-secret-key-must-be-at-least-256-bits-long-for-hs256");
        props.setAccessTokenExpiryMs(900000L);
        props.setRefreshTokenExpiryMs(604800000L);
        jwtProvider = new JwtProvider(props);

        tokenRepository = new InMemoryRefreshTokenRepository();
        userRepository = org.mockito.Mockito.mock(UserRepository.class);

        User user = User.create("test@example.com", "hash", "홍길동");
        org.mockito.Mockito.when(userRepository.findById(1L)).thenReturn(Optional.of(user));

        authService = new AuthService(jwtProvider, tokenRepository, props, userRepository);
    }

    @Test
    void issueTokens_saves_refresh_token_by_jti() {
        TokenResponse tokens = authService.issueTokens(1L, "USER");

        assertThat(tokens.accessToken()).isNotEmpty();
        assertThat(tokens.refreshToken()).isNotEmpty();

        String jti = jwtProvider.getJti(tokens.refreshToken());
        assertThat(tokenRepository.findUserIdByJti(jti)).contains(1L);
        assertThat(tokenRepository.activeSessionCount(1L)).isEqualTo(1);
    }

    @Test
    void each_login_creates_independent_session() {
        TokenResponse first = authService.issueTokens(1L, "USER");
        TokenResponse second = authService.issueTokens(1L, "USER");

        String firstJti = jwtProvider.getJti(first.refreshToken());
        String secondJti = jwtProvider.getJti(second.refreshToken());

        assertThat(firstJti).isNotEqualTo(secondJti);
        // 두 세션이 동시에 살아 있어야 한다(멀티 세션의 핵심)
        assertThat(tokenRepository.findUserIdByJti(firstJti)).contains(1L);
        assertThat(tokenRepository.findUserIdByJti(secondJti)).contains(1L);
        assertThat(tokenRepository.activeSessionCount(1L)).isEqualTo(2);
    }

    @Test
    void refresh_rotates_token_and_invalidates_previous_one() {
        TokenResponse initial = authService.issueTokens(1L, "USER");
        String oldJti = jwtProvider.getJti(initial.refreshToken());

        TokenResponse rotated = authService.refresh(initial.refreshToken());

        assertThat(rotated.refreshToken()).isNotEqualTo(initial.refreshToken());
        assertThat(tokenRepository.findUserIdByJti(oldJti)).isEmpty();
        assertThat(tokenRepository.findUserIdByJti(jwtProvider.getJti(rotated.refreshToken())))
                .contains(1L);
    }

    @Test
    void refresh_does_not_touch_other_sessions() {
        TokenResponse browserA = authService.issueTokens(1L, "USER");
        TokenResponse browserB = authService.issueTokens(1L, "USER");

        authService.refresh(browserA.refreshToken());

        // A는 새 토큰으로 교체, B 세션은 그대로
        assertThat(tokenRepository.findUserIdByJti(jwtProvider.getJti(browserB.refreshToken())))
                .contains(1L);
        assertThat(tokenRepository.activeSessionCount(1L)).isEqualTo(2);
    }

    @Test
    void refresh_rejects_token_with_unknown_jti() {
        String forged = jwtProvider.generateRefreshToken(1L);

        assertThatThrownBy(() -> authService.refresh(forged))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("만료되었거나 이미 사용된");
    }

    @Test
    void reusing_rotated_token_invalidates_all_sessions() {
        TokenResponse browserA = authService.issueTokens(1L, "USER");
        TokenResponse browserB = authService.issueTokens(1L, "USER");
        TokenResponse rotated = authService.refresh(browserA.refreshToken());

        // 공격자가 이미 사용된(A의 이전) 토큰을 다시 보낸 상황
        assertThatThrownBy(() -> authService.refresh(browserA.refreshToken()))
                .isInstanceOf(IllegalArgumentException.class);

        // 재사용 감지 → A(새 토큰)와 B 모두 무효화
        assertThat(tokenRepository.findUserIdByJti(jwtProvider.getJti(rotated.refreshToken())))
                .isEmpty();
        assertThat(tokenRepository.findUserIdByJti(jwtProvider.getJti(browserB.refreshToken())))
                .isEmpty();
        assertThat(tokenRepository.activeSessionCount(1L)).isZero();
    }

    @Test
    void refresh_rejects_access_token() {
        TokenResponse tokens = authService.issueTokens(1L, "USER");

        // [보안] Access Token(15분)을 갱신 요청에 넣어 수명을 늘리려는 시도
        assertThatThrownBy(() -> authService.refresh(tokens.accessToken()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("유효하지 않은 Refresh Token");
    }

    @Test
    void refresh_uses_current_role_from_database() {
        User admin = User.create("admin@example.com", "hash", "관리자");
        org.springframework.test.util.ReflectionTestUtils.setField(admin, "role", UserRole.ADMIN);
        org.mockito.Mockito.when(userRepository.findById(99L)).thenReturn(Optional.of(admin));

        TokenResponse tokens = authService.issueTokens(99L, "USER");
        TokenResponse rotated = authService.refresh(tokens.refreshToken());

        // [보안] 갱신된 Access Token은 토큰에 박제된 role이 아니라 DB의 최신 role을 쓴다.
        assertThat(jwtProvider.getRole(rotated.accessToken())).isEqualTo(UserRole.ADMIN.name());
    }

    @Test
    void logout_deletes_only_given_session() {
        TokenResponse browserA = authService.issueTokens(1L, "USER");
        TokenResponse browserB = authService.issueTokens(1L, "USER");

        authService.logout(browserA.refreshToken());

        assertThat(tokenRepository.findUserIdByJti(jwtProvider.getJti(browserA.refreshToken())))
                .isEmpty();
        assertThat(tokenRepository.findUserIdByJti(jwtProvider.getJti(browserB.refreshToken())))
                .contains(1L);
    }

    @Test
    void logout_ignores_access_token() {
        TokenResponse tokens = authService.issueTokens(1L, "USER");

        authService.logout(tokens.accessToken());

        // Access Token을 보내도 세션은 삭제되지 않는다(jti가 없으므로)
        assertThat(tokenRepository.findUserIdByJti(jwtProvider.getJti(tokens.refreshToken())))
                .contains(1L);
    }

    @Test
    void logout_does_not_throw_for_garbage_token() {
        assertThatCode(() -> authService.logout("not-a-jwt")).doesNotThrowAnyException();
    }
}
