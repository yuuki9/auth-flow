package com.auth.practice.domain.token;

import java.util.Optional;

// [멀티세션] 기존: save(userId, token, ttl) → "refresh:{userId}" key
//            변경: save(jti, userId, ttl)   → "refresh:{jti}" key
//
//            jti(JWT ID)를 key로 사용하면 같은 userId라도 로그인마다 독립적인 key가 생성되어
//            브라우저 A의 갱신이 브라우저 B 세션에 영향을 주지 않는다.
//
// [보안] 멀티 세션에서 RTR(Refresh Token Rotation)을 안전하게 만들려면
//        "조회 후 삭제"가 아니라 "조회와 동시에 삭제"(consume)여야 한다.
//        두 요청이 같은 jti로 동시에 갱신을 시도하면, find → delete 순서에서는
//        둘 다 성공해 유효한 토큰이 두 개 생긴다(재사용이 그대로 통과).
public interface RefreshTokenRepository {

    // 세션 발급: jti → userId, TTL은 Refresh Token 수명과 동일하게.
    void save(String jti, Long userId, long ttlSeconds);

    Optional<Long> findUserIdByJti(String jti);

    // [보안] 원자적 소비: key를 읽는 순간 삭제되는 연산(GETDEL).
    //        반환값이 있으면 "내가 이 토큰의 유일한 사용자"임이 보장된다.
    //        비어 있으면 이미 사용·삭제되었거나 TTL이 지난 토큰이다.
    Optional<Long> consumeByJti(String jti);

    void deleteByJti(String jti);

    // [보안] 회전된 토큰의 흔적(tombstone). "이미 사용된 토큰"과
    //        "애초에 발급된 적 없는 토큰"을 구분해 재사용 감지에 사용한다.
    void markRotated(String jti, Long userId, long ttlSeconds);

    boolean isRotated(String jti);

    // [보안] 재사용 감지 시 해당 사용자의 모든 세션을 무효화(fail-safe).
    //        공격자가 먼저 갱신해 새 토큰을 쥐고 있어도 함께 끊긴다.
    void deleteAllByUserId(Long userId);
}
