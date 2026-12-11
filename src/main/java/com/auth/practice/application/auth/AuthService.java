package com.auth.practice.application.auth;

import com.auth.practice.domain.token.RefreshTokenRepository;
import com.auth.practice.domain.user.UserRepository;
import com.auth.practice.infrastructure.security.jwt.JwtProperties;
import com.auth.practice.infrastructure.security.jwt.JwtProvider;
import com.auth.practice.presentation.dto.TokenResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Optional;

// [왜?] 두 트랙(jwt-only, oauth2-foundation)의 로그인 결과를 동일한 방식으로 처리하는 오케스트레이터.
//       로그인 방식(ID/PW vs OAuth2)이 달라도 "토큰 발급 → Redis 저장" 로직은 동일하다.
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final JwtProvider jwtProvider;
    private final RefreshTokenRepository tokenRepository;
    private final JwtProperties jwtProperties;
    private final UserRepository userRepository;

    public AuthService(JwtProvider jwtProvider,
                       RefreshTokenRepository tokenRepository,
                       JwtProperties jwtProperties,
                       UserRepository userRepository) {
        this.jwtProvider = jwtProvider;
        this.tokenRepository = tokenRepository;
        this.jwtProperties = jwtProperties;
        this.userRepository = userRepository;
    }

    // [현업패턴] Access Token(단명) + Refresh Token(장명) 이중 발급.
    //            Access Token은 짧게(15분) → 탈취 피해 최소화.
    //            Refresh Token은 길게(7일) → 자동 재발급으로 UX 유지.
    // [멀티세션] jti를 Redis key로 사용 → 같은 userId로 발급해도 세션마다 독립적인 key.
    //            브라우저 A 로그인: Redis["refresh:jti-aaa"] = userId
    //            브라우저 B 로그인: Redis["refresh:jti-bbb"] = userId  ← 덮어쓰지 않음
    public TokenResponse issueTokens(Long userId, String role) {
        String accessToken = jwtProvider.generateAccessToken(userId, role);
        String refreshToken = jwtProvider.generateRefreshToken(userId);
        String jti = jwtProvider.getJti(refreshToken);

        long ttlSeconds = jwtProperties.getRefreshTokenExpiryMs() / 1000;
        tokenRepository.save(jti, userId, ttlSeconds);

        return new TokenResponse(accessToken, refreshToken, jwtProperties.getAccessTokenExpiryMs());
    }

    // [보안] Refresh Token Rotation (RTR):
    //        갱신마다 기존 Refresh Token을 폐기하고 새 토큰을 발급한다.
    //        탈취된 토큰이 재사용되면 Redis에 해당 jti가 없음 → 즉시 감지.
    // [멀티세션] jti 단위로 삭제하므로 갱신한 세션(브라우저 A)만 새 토큰을 받고,
    //            다른 세션(브라우저 B)의 Redis key는 그대로 유지된다.
    //
    // [보안] 재사용 감지 시 "해당 사용자의 모든 세션"을 무효화한다.
    //        이미 회전된(old) 토큰이 다시 들어왔다는 것은
    //        (1) 공격자가 먼저 갱신해 새 토큰을 쥐고 있거나 (2) 정상 사용자가 이전 토큰을 재전송한 경우다.
    //        어느 쪽이든 남은 세션을 끊는 것이 안전하다(fail-safe). OAuth 2.0 Security BCP의 권고와 같은 방향.
    public TokenResponse refresh(String refreshToken) {
        // [보안] type=refresh 확인: Access Token을 갱신 요청에 넣는 우회를 막는다.
        if (!jwtProvider.isRefreshToken(refreshToken)) {
            throw new IllegalArgumentException("유효하지 않은 Refresh Token");
        }

        Long userId = jwtProvider.getUserId(refreshToken);
        String jti = jwtProvider.getJti(refreshToken);
        long ttlSeconds = jwtProperties.getRefreshTokenExpiryMs() / 1000;

        // [보안] 소비는 원자적(consume). 조회 후 삭제로 나누면 동시 요청 둘이 모두 통과한다.
        Optional<Long> owner = tokenRepository.consumeByJti(jti);

        if (owner.isEmpty()) {
            // [보안] 회전 흔적이 있으면 "이미 사용된 토큰의 재사용" → 탈취 의심.
            if (tokenRepository.isRotated(jti)) {
                tokenRepository.deleteAllByUserId(userId);
                log.warn("Refresh Token 재사용 감지 — userId={} 의 전체 세션을 무효화했습니다.", userId);
            }
            throw new IllegalArgumentException("만료되었거나 이미 사용된 Refresh Token");
        }

        if (!owner.get().equals(userId)) {
            // [보안] 서명이 유효한데 subject와 저장된 소유자가 다르면 키가 유출된 상황이다.
            tokenRepository.deleteAllByUserId(owner.get());
            tokenRepository.deleteAllByUserId(userId);
            throw new IllegalArgumentException("Refresh Token 소유자 불일치");
        }

        // [보안] 회전 흔적을 남겨, 다음에 같은 토큰이 오면 "재사용"으로 구분할 수 있게 한다.
        tokenRepository.markRotated(jti, userId, ttlSeconds);

        // [왜?] 갱신된 Access Token의 role은 DB에서 읽는다.
        //        고정값("USER")을 쓰면 ADMIN이 갱신하는 순간 권한을 잃고,
        //        강등된 사용자는 만료 전까지 이전 권한을 유지한다.
        String role = userRepository.findById(userId)
                .map(user -> user.getRole().name())
                .orElse("USER");
        return issueTokens(userId, role);
    }

    // [멀티세션] 특정 세션 로그아웃: 클라이언트가 보낸 Refresh Token의 jti만 삭제.
    //            다른 브라우저의 세션은 영향받지 않는다.
    // [현업패턴] Access Token은 Stateless이므로 서버가 직접 무효화할 수 없다.
    //            클라이언트가 Access Token을 즉시 폐기해야 하며, TTL(15분) 내에는 유효하다.
    public void logout(String refreshToken) {
        if (!jwtProvider.isRefreshToken(refreshToken)) {
            return;
        }
        tokenRepository.deleteByJti(jwtProvider.getJti(refreshToken));
    }
}
