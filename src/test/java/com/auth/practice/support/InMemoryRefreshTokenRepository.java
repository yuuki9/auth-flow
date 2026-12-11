package com.auth.practice.support;

import com.auth.practice.domain.token.RefreshTokenRepository;

import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// [왜?] 테스트에서 Redis를 띄우지 않고도 저장소 "동작"을 검증하기 위한 인메모리 대역.
//        Mockito mock으로는 "소비(consume) 후 재사용" 같은 상태 변화를 검증할 수 없다.
//        RedisRefreshTokenRepository와 같은 계약(원자적 소비·회전 흔적·사용자별 index)을 구현한다.
public class InMemoryRefreshTokenRepository implements RefreshTokenRepository {

    private final ConcurrentHashMap<String, Long> tokens = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> rotated = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Set<String>> userIndex = new ConcurrentHashMap<>();

    @Override
    public synchronized void save(String jti, Long userId, long ttlSeconds) {
        tokens.put(jti, userId);
        userIndex.computeIfAbsent(userId, id -> ConcurrentHashMap.newKeySet()).add(jti);
    }

    @Override
    public Optional<Long> findUserIdByJti(String jti) {
        return Optional.ofNullable(tokens.get(jti));
    }

    @Override
    public synchronized Optional<Long> consumeByJti(String jti) {
        Long userId = tokens.remove(jti);
        if (userId == null) {
            return Optional.empty();
        }
        Set<String> jtis = userIndex.get(userId);
        if (jtis != null) {
            jtis.remove(jti);
        }
        return Optional.of(userId);
    }

    @Override
    public synchronized void deleteByJti(String jti) {
        Long userId = tokens.remove(jti);
        if (userId != null) {
            Set<String> jtis = userIndex.get(userId);
            if (jtis != null) {
                jtis.remove(jti);
            }
        }
    }

    @Override
    public synchronized void markRotated(String jti, Long userId, long ttlSeconds) {
        rotated.put(jti, userId);
    }

    @Override
    public boolean isRotated(String jti) {
        return rotated.containsKey(jti);
    }

    @Override
    public synchronized void deleteAllByUserId(Long userId) {
        Set<String> jtis = userIndex.remove(userId);
        if (jtis != null) {
            jtis.forEach(tokens::remove);
        }
    }

    // 테스트 단언용 보조 메서드
    public int activeSessionCount(Long userId) {
        Set<String> jtis = userIndex.get(userId);
        return jtis == null ? 0 : jtis.size();
    }
}
