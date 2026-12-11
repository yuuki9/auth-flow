# OAuth 2.0 · JWT flow

ID/PW 로그인과 소셜 로그인에서 JWT를 발급·검증·갱신하는 흐름을 코드로 확인합니다.

## 브랜치 구성

| 브랜치 | 내용 | 이 단계에서 배우는 것 |
|---|---|---|
| `main` | OAuth2 스켈레톤 — JWT·DB·Redis 없음 (출발점) | 스켈레톤에서 무엇을 직접 채워야 하는지 |
| `step/1-jwt` | ID/PW 로그인 → JWT + Refresh lifecycle (단일 세션) | AT/RT 발급·검증과 RTR(갱신마다 RT 회전)의 최소 구현 |
| `step/2-oauth2` | 소셜 로그인 → JWT + 3가지 저장 패턴 비교 | OAuth2는 로그인 진입점만 교체하고 이후 토큰 처리는 같다는 것 |
| `step/3-multi-session` | `step/1-jwt` 확장 → jti 기반 멀티 세션 | 저장 키를 세션 단위로 쪼개면 무엇이 달라지는지 |

옛 브랜치 이름은 각 단계 스냅샷을 고정한 태그로 보존되어 있습니다: `step-1-jwt`(← `base/jwt-only`), `step-2-oauth2`(← `base/oauth2-foundation`), `step-3-multi-session`(← `feature/multi-session`). `git checkout step-1-jwt`처럼 태그로도 같은 코드를 볼 수 있습니다.
`feature/hardening`은 PR #1로 2026-12-12에 `step/3-multi-session`에 머지되어, 토큰 종류 구분·Refresh 회전 원자화·재사용 감지 수정이 이 단계에 포함되어 있습니다.

**추천 순서:** `step/1-jwt` → `step/2-oauth2` → `step/3-multi-session`  
단일 세션의 한계를 이해했다면 `step/3-multi-session`에서 jti 도입 diff를 확인합니다.

---

## 브랜치별 로그인 흐름

### step/1-jwt — ID/PW → JWT

![JWT-only 인증 흐름](docs/diagrams/jwt-only-flow.png)

### step/2-oauth2 — 소셜 로그인 → JWT

![OAuth2 로그인 흐름](docs/diagrams/oauth2-login-flow.png)

`application.yaml`의 `spring.profiles.active` 한 줄로 패턴을 전환합니다.  
구현체는 `infrastructure/security/storage/{cookie|memory|localstorage}/` 패키지에 `@Profile`로 분리되어 있습니다.

#### 패턴별 토큰 전달

| 항목 | `cookie` | `memory` | `localstorage` |
|------|----------|----------|----------------|
| **Access Token (AT)** | HttpOnly 쿠키 `access_token` (15분, path=/) | JS 변수 — URL `#fragment`에서 읽어 메모리 보관 (탭 닫으면 소멸) | localStorage `accessToken` |
| **Refresh Token (RT)** | HttpOnly 쿠키 `refresh_token` (7일, path=/api/auth/refresh) | HttpOnly 쿠키 (동일) | localStorage `refreshToken` |
| **로그인 성공 시** | `Set-Cookie` AT+RT → `/index.html` 리다이렉트 | `#access_token=...` 리다이렉트 + RT 쿠키 | `#access_token=...&refresh_token=...` 리다이렉트 |
| **API 요청** | AT 쿠키 자동 전송 | `Authorization: Bearer {AT}` | `Authorization: Bearer {AT}` |
| **토큰 갱신** | RT 쿠키 자동 전송 (`POST /api/auth/refresh`) | RT 쿠키 자동 전송 | body `{ "refreshToken": "..." }` |
| **갱신 응답** | AT·RT 쿠키 재설정 | body `{ accessToken }` + RT 쿠키 | body `{ accessToken, refreshToken }` |
| **로그아웃** | 서버가 AT·RT 쿠키 만료 처리 | RT 쿠키 만료 (AT는 JS에서 폐기) | 클라이언트가 localStorage 직접 삭제 |

#### 적합한 사용 사례

| 패턴 | 언제 쓰나 | 보안 | 비고 |
|------|-----------|------|------|
| `cookie` | SSR·동일 도메인 **브라우저 웹앱**, 서버가 HTML을 내려주는 구조 | ⭐⭐⭐ — JS가 토큰 접근 불가 (HttpOnly) | **현업 표준**. CSRF는 `SameSite=Strict`로 방어 |
| `memory` | **SPA** + API 서버 분리, Silent Refresh로 UX 유지하고 싶을 때 | ⭐⭐⭐ — RT는 HttpOnly, AT만 JS 노출 | AT는 XSS에 취약하지만 **탭/세션 단위**로만 유지 |
| `localstorage` | **학습·데모** — cookie/memory와 XSS 차이를 비교할 때 | ⚠️ — AT·RT 모두 JS로 탈취 가능 | **운영 환경 사용 금지** |

### step/3-multi-session — jti 기반 멀티 세션

![멀티세션 인증 흐름](docs/diagrams/multi-session-flow.png)

---

## 실행 (main)

1. `.env.example` 복사 후 `.env` 작성 (OAuth Client ID/Secret)
2. Provider Redirect URI: `http://localhost:8080/login/oauth2/code/{google|kakao|naver}`

```bash
./gradlew bootRun
```

## 다음 단계

```bash
git checkout step/1-jwt
```
