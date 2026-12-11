package com.auth.practice.presentation;

import com.auth.practice.domain.token.RefreshTokenRepository;
import com.auth.practice.support.InMemoryRefreshTokenRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// [왜?] 단위 테스트는 서비스 로직만 본다. 실제로 "HTTP 요청이 보안 필터를 통과해
//        발급 → 인증 → 갱신 → 재사용 감지 → 로그아웃까지 이어지는가"는
//        필터 체인과 컨트롤러를 함께 태워야 확인된다.
//        Redis·Postgres 없이 돌도록 인메모리 저장소와 H2를 쓴다.
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                "jwt.secret=test-secret-key-must-be-at-least-256-bits-long-for-hs256",
                "spring.datasource.url=jdbc:h2:mem:authflow-it;DB_CLOSE_DELAY=-1;MODE=PostgreSQL",
                "spring.datasource.driver-class-name=org.h2.Driver",
                "spring.jpa.hibernate.ddl-auto=create-drop",
                "app.seed-test-user=true"
        })
@AutoConfigureMockMvc
class AuthFlowIntegrationTest {

    private static final String EMAIL = "test@example.com";
    private static final String PASSWORD = "password123";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;

    // [왜?] Redis 연결을 시도하지 않도록 템플릿을 대체한다(테스트 환경에 Redis 없음).
    @MockitoBean private StringRedisTemplate stringRedisTemplate;

    @TestConfiguration
    static class InMemoryTokenStore {
        @Bean
        @Primary
        RefreshTokenRepository refreshTokenRepository() {
            return new InMemoryRefreshTokenRepository();
        }
    }

    private JsonNode login() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private MvcResult refresh(String refreshToken) throws Exception {
        return mockMvc.perform(post("/api/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                .andReturn();
    }

    @Test
    void login_returns_access_and_refresh_token() throws Exception {
        JsonNode tokens = login();

        assertThat(tokens.get("accessToken").asText()).isNotBlank();
        assertThat(tokens.get("refreshToken").asText()).isNotBlank();
        assertThat(tokens.get("accessTokenExpiresInMs").asLong()).isEqualTo(900000L);
    }

    @Test
    void login_with_wrong_password_returns_401() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\",\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void me_returns_user_info_with_access_token() throws Exception {
        String accessToken = login().get("accessToken").asText();

        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(EMAIL))
                .andExpect(jsonPath("$.role").value("USER"));
    }

    @Test
    void me_without_token_returns_401() throws Exception {
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized());
    }

    // [보안] 이 테스트가 이번 PR의 핵심 회귀 방지다.
    //        수정 전에는 7일짜리 Refresh Token이 API 인증을 통과했다.
    @Test
    void me_with_refresh_token_returns_401() throws Exception {
        String refreshToken = login().get("refreshToken").asText();

        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + refreshToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void refresh_issues_new_tokens_and_old_token_stops_working() throws Exception {
        String refreshToken = login().get("refreshToken").asText();

        MvcResult rotatedResult = refresh(refreshToken);
        assertThat(rotatedResult.getResponse().getStatus()).isEqualTo(200);

        JsonNode rotated = objectMapper.readTree(rotatedResult.getResponse().getContentAsString());
        String newAccessToken = rotated.get("accessToken").asText();
        String newRefreshToken = rotated.get("refreshToken").asText();

        assertThat(newRefreshToken).isNotEqualTo(refreshToken);

        // 새 Access Token은 동작한다
        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + newAccessToken))
                .andExpect(status().isOk());

        // 이전 Refresh Token은 더 이상 통하지 않는다
        assertThat(refresh(refreshToken).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void reuse_of_rotated_token_revokes_every_session_of_the_user() throws Exception {
        String browserA = login().get("refreshToken").asText();
        String browserB = login().get("refreshToken").asText();

        // A 갱신
        JsonNode rotated = objectMapper.readTree(
                refresh(browserA).getResponse().getContentAsString());
        String rotatedA = rotated.get("refreshToken").asText();

        // A의 이전 토큰 재사용 → 탈취 의심
        assertThat(refresh(browserA).getResponse().getStatus()).isEqualTo(401);

        // A의 새 토큰과 B 세션 모두 무효화(fail-safe)
        assertThat(refresh(rotatedA).getResponse().getStatus()).isEqualTo(401);
        assertThat(refresh(browserB).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void refresh_without_body_returns_400() throws Exception {
        mockMvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest());
    }

    @Test
    void refresh_with_access_token_returns_401() throws Exception {
        String accessToken = login().get("accessToken").asText();

        assertThat(refresh(accessToken).getResponse().getStatus()).isEqualTo(401);
    }

    // [왜?] 로그아웃 시점에는 Access Token이 이미 만료된 경우가 흔하다.
    //        인증을 요구하면 Refresh Token을 폐기하지 못하고 7일간 살아남는다.
    @Test
    void logout_without_access_token_still_revokes_that_session() throws Exception {
        String refreshToken = login().get("refreshToken").asText();

        mockMvc.perform(post("/api/auth/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                .andExpect(status().isOk());

        assertThat(refresh(refreshToken).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void logout_only_ends_the_given_session() throws Exception {
        String browserA = login().get("refreshToken").asText();
        String browserB = login().get("refreshToken").asText();

        mockMvc.perform(post("/api/auth/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + browserA + "\"}"))
                .andExpect(status().isOk());

        assertThat(refresh(browserA).getResponse().getStatus()).isEqualTo(401);
        assertThat(refresh(browserB).getResponse().getStatus()).isEqualTo(200);
    }
}
