# feature/multi-session — jti 기반 멀티 세션

`base/jwt-only`(단일 세션)에서 **jti(JWT ID)를 도입해 멀티 세션을 지원**하도록 확장한 브랜치입니다.

> 하위 브랜치 `feature/hardening`이 이 브랜치의 보안 결함과 테스트 공백을 보완합니다.
> 아래 문서는 멀티 세션 구조를 설명하고, 말미의 "보안 하드닝" 절이 하드닝 브랜치에서 바뀐 점을 정리합니다.

---

## 로그인 흐름

![멀티세션 인증 흐름](docs/diagrams/multi-session-flow.png)

---

## base/jwt-only(단일 세션)과의 비교

```
단일 세션 (base/jwt-only)           멀티 세션 (feature/multi-session)
─────────────────────────────       ─────────────────────────────────
Redis["refresh:100"] = RT           Redis["refresh:aaa"] = 100
                                    Redis["refresh:bbb"] = 100
                                    Redis["refresh:ccc"] = 100  ...

B 로그인 시 A의 RT 덮어씀            각 세션이 독립적인 key 보유
갱신 시 전 세션 영향                  갱신 시 해당 세션만 교체
로그아웃 시 전 세션 종료              로그아웃 시 해당 세션만 종료
```

---

## SOP (단계별 절차)

### 로그인

| 단계 | 처리 | 실패 시 |
|---|---|---|
| 1 | `POST /api/auth/login { email, password }` 수신 | — |
| 2 | `LoginService`: BCrypt 검증 | 불일치 → 401 |
| 3 | `AuthService.issueTokens()`: AT(15분) + RT(7일) 생성 | — |
| 4 | RT payload에서 `jti`(UUID) 추출 | — |
| 5 | Redis에 `refresh:{jti} = userId` 저장 (TTL 7일) | Redis 장애 시 500 |
| 6 | `{ accessToken, refreshToken, expiresInMs }` 반환 | — |

> 같은 userId로 재로그인해도 jti가 UUID라 항상 다른 key → 기존 세션 유지됨

### 토큰 갱신 (RTR)

| 단계 | 처리 | 실패 시 |
|---|---|---|
| 1 | `POST /api/auth/refresh { refreshToken }` 수신 | 필드 없으면 400 |
| 2 | RT 서명 검증 | 변조·만료 → 401 |
| 3 | RT payload에서 `jti` 추출 | — |
| 4 | Redis에서 `refresh:{jti}` 조회 → userId 반환 | key 없음 → 401 `"만료·로그아웃·탈취 감지"` |
| 5 | 기존 `refresh:{jti}` 삭제 | — |
| 6 | 새 AT + RT(새 jti) 발급 → `refresh:{newJti}` 저장 | — |
| 7 | `{ newAT, newRT }` 반환 | — |

> 갱신된 세션만 새 jti를 가짐. 다른 브라우저의 `refresh:{jti}` key는 변경 없이 유지됨.

### 로그아웃 (특정 세션)

| 단계 | 처리 | 실패 시 |
|---|---|---|
| 1 | `POST /api/auth/logout { refreshToken }` 수신 | 필드 없으면 400 |
| 2 | RT 서명 검증 | 만료·변조 → 처리 없이 종료 (이미 무효) |
| 3 | RT payload에서 `jti` 추출 | — |
| 4 | Redis에서 `refresh:{jti}` 삭제 | — |
| 5 | 200 반환 | — |
| ⚠️ | 다른 세션의 `refresh:{jti}` key는 삭제되지 않음 | 다른 브라우저는 로그인 유지 |
| ⚠️ | AT는 TTL(15분) 만료까지 서버가 차단 불가 | 클라이언트가 AT 직접 폐기 필요 |

---

## 로그아웃 정책

**목적:** 특정 세션(기기)만 로그아웃하고, 나머지 세션은 유지합니다.

**방식:** `POST /api/auth/logout { refreshToken }` → RT에서 jti 추출 → Redis `refresh:{jti}` 삭제

**왜 RT를 body로 받나:**  
단일 세션에서는 userId만 알면 RT를 찾을 수 있었지만,  
멀티 세션에서는 "어느 세션을 로그아웃할지" 특정하려면 jti가 필요합니다.  
jti는 RT 안에 있으므로 RT를 직접 받아서 추출합니다.

**트레이드오프:**

| 항목 | 내용 |
|---|---|
| AT 즉시 무효화 불가 | Stateless 구조 한계 — TTL(15분) 만료까지 유효 |
| 전체 로그아웃 불편 | 보유한 RT 수만큼 `/logout`을 호출하거나, 별도 전체 로그아웃 API 필요 |
| RT 분실 시 로그아웃 불가 | RT가 없으면 jti를 알 수 없어 해당 세션 삭제 불가 (TTL 만료 대기) |

**단일 세션 대비 개선점:**  
브라우저 A 로그아웃이 브라우저 B 세션에 영향을 주지 않습니다.

---

## 변경된 파일

```bash
git diff base/jwt-only feature/multi-session
```

| 파일 | 변경 내용 |
|---|---|
| `JwtProvider` | `generateRefreshToken()`에 `.id(UUID)` 추가, `getJti()` 추가 |
| `RefreshTokenRepository` | `save(jti, userId, ttl)` / `findUserIdByJti` / `deleteByJti` |
| `RedisRefreshTokenRepository` | key `refresh:{jti}`, value `userId` |
| `AuthService` | jti 추출 후 저장·조회, `logout(refreshToken)`으로 변경 |
| `AuthController` | `/logout` body에 `refreshToken` 수신 |

---

## 엔드포인트

| Method | Path | 변경점 |
|---|---|---|
| `POST` | `/api/auth/login` | 동일 |
| `GET` | `/api/auth/me` | 동일 |
| `POST` | `/api/auth/refresh` | 동일 |
| `POST` | `/api/auth/logout` | body `{ "refreshToken": "..." }` 필요 (특정 세션만 종료) |

---

## 실행

```bash
docker compose up -d
cp .env.example .env
# .env 의 JWT_SECRET 을 채워야 합니다 (32바이트 이상)
#   openssl rand -base64 48
./gradlew bootRun
```

개발용 테스트 계정(`test@example.com` / `password123`)이 필요하면 `.env`에 `SEED_TEST_USER=true`를 둡니다.
기본값은 `false`이고, 운영 환경에서는 절대 켜지 마세요.

> `./gradlew`가 `Permission denied`로 실패하면 실행 권한이 없는 체크아웃입니다.
> `chmod +x gradlew` 또는 `sh gradlew bootRun`으로 실행하세요. (이 브랜치에서 실행 비트를 커밋해 두었습니다.)

```bash
./gradlew test
```

---

## 보안 하드닝 (feature/hardening)

`feature/multi-session` 위에서 리뷰에서 나온 결함을 고친 브랜치입니다.

### 1. 토큰 종류(type) 구분 — Refresh Token의 Access Token 대리 사용 차단

Access Token과 Refresh Token은 같은 키로 서명되므로, 서명 검증만 하면 두 토큰을 서로 바꿔 쓸 수 있습니다.
수정 전에는 7일짜리 Refresh Token을 `Authorization: Bearer`에 넣어 `/api/auth/me`를 통과시킬 수 있었고,
이때 권한은 `ROLE_null`이 되었습니다(Access Token 수명 15분이 무의미해짐).

- `JwtProvider`가 두 토큰에 `type` claim(`access` / `refresh`)을 넣고 `isAccessToken()` / `isRefreshToken()`으로 판별합니다.
- `JwtAuthenticationFilter`는 `type=access`만 인증으로 받아들입니다.
- `AuthService.refresh()` / `logout()`은 `type=refresh`만 받습니다.

### 2. Refresh Token 회전을 원자적으로 + 재사용 감지 시 세션 전체 무효화

- `RefreshTokenRepository.consumeByJti()` 추가: Redis `GETDEL`로 조회와 삭제를 한 번에 처리합니다.
  기존 `find` → `delete` 순서에서는 같은 토큰으로 동시에 두 번 갱신하면 둘 다 성공했습니다.
- 회전된 jti를 `refresh:rotated:{jti}`에 흔적으로 남겨, 이미 사용된 토큰이 다시 오면 "재사용"으로 판정합니다.
- 재사용이 감지되면 `refresh:user:{userId}` index로 해당 사용자의 **모든 세션**을 삭제합니다.
  공격자가 먼저 갱신해 새 토큰을 쥐고 있어도 함께 끊깁니다(OAuth 2.0 Security BCP의 토큰 패밀리 폭파와 같은 방향).
- 멀티 세션 특성은 유지됩니다: 정상 갱신·로그아웃은 해당 세션 하나만 건드립니다.

### 3. 설정·운영 기본값

| 항목 | 수정 전 | 수정 후 |
|---|---|---|
| Spring Boot 버전 | `3.5.11-SNAPSHOT` (+ 스냅샷 저장소) | `3.5.11` 정식 버전, `mavenCentral()`만 사용 |
| 테스트 계정 시드 | 항상 생성, 비밀번호를 로그에 출력 | `app.seed-test-user=true`일 때만, 비밀번호 미출력 |
| JWT 시크릿 | 없으면 jjwt 내부 예외 | 기동 시 `jwt.secret` 누락/짧음(32바이트 미만)을 명확히 알려주고 중단 |
| 로그아웃 | Access Token 인증 필요 → AT 만료 시 RT를 폐기하지 못함 | 인증 없이 호출 가능(전달한 RT 하나만 삭제) |
| 보안 로그 레벨 | `org.springframework.security: DEBUG` | `INFO` (디버깅은 local 프로필에서) |
| 갱신된 AT의 권한 | `"USER"` 고정 → ADMIN이 갱신 시 권한 상실 | DB에서 최신 role 조회 |
| `.env.example` | `JWT_SECRET` 항목 없음 → README대로 실행하면 기동 실패 | `JWT_SECRET`, `SEED_TEST_USER` 항목과 생성 명령 추가 |
| Gradle wrapper | `gradlew` 실행 비트 없음(100644) | 실행 비트 추가(100755) |

### 4. 테스트

`spring-security-test`와 H2로, Redis·Postgres 없이 전체 인증 흐름을 검증합니다.
Redis 저장소는 테스트용 인메모리 구현(`InMemoryRefreshTokenRepository`)으로 대체합니다.

| 테스트 클래스 | 검증 내용 | 개수 |
|---|---|---|
| `JwtProviderTest` | 발급·검증·만료·변조, type claim 구분, 시크릿 검증 | 10 |
| `AuthServiceTest` | 발급, 세션 독립성, 회전, 재사용 감지, 권한 재조회, 로그아웃 | 11 |
| `AuthFlowIntegrationTest` | 로그인 → `/me` → 갱신 → 재사용 → 로그아웃 (MockMvc, 실제 필터 체인) | 11 |
| `AuthGuideApplicationTests` / `UserTest` | 컨텍스트 기동, 도메인 규칙 | 3 |
| **합계** | | **35** |

```bash
./gradlew test
# BUILD SUCCESSFUL, 35 tests, 0 failures (JDK 17)
```

### 5. 이 브랜치에서 하지 않은 것

- **CI 워크플로 추가**: 이 저장소 연결에는 workflows 권한이 없어 push가 거부됩니다.
  워크플로 파일은 별도로 전달했으니 `.github/workflows/ci.yml`로 직접 추가해야 합니다.
- **Redis 실제 동작 검증**: Docker가 없는 환경이라 `RedisRefreshTokenRepository`(GETDEL·Set index)는
  인메모리 대체 구현으로만 검증했습니다. 통합 테스트는 실 Redis에서 한 번 더 돌려 보는 것을 권합니다.
- **cookie/memory/localstorage 패턴의 쿠키 속성 하드닝**: 그 코드는 `base/oauth2-foundation` 브랜치에 있습니다.
  이 브랜치는 `feature/multi-session`에서 갈라져 나왔으므로 해당 브랜치에 별도 PR로 적용해야 합니다.
  (리뷰 문서의 "다음 단계" 참고: `secure` 하드코딩, 조건부 CSRF, URL 프래그먼트 토큰)

