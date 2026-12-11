package com.auth.practice.infrastructure.security.config;

import com.auth.practice.application.auth.LoginService;
import com.auth.practice.infrastructure.security.jwt.JwtAuthenticationFilter;
import com.auth.practice.infrastructure.security.jwt.JwtProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private final LoginService loginService;
    private final JwtProvider jwtProvider;

    public SecurityConfig(LoginService loginService, JwtProvider jwtProvider) {
        this.loginService = loginService;
        this.jwtProvider = jwtProvider;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public DaoAuthenticationProvider authenticationProvider() {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(loginService);
        provider.setPasswordEncoder(passwordEncoder());
        return provider;
    }

    @Bean
    public AuthenticationManager authenticationManager(
            AuthenticationConfiguration config) throws Exception {
        return config.getAuthenticationManager();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            .sessionManagement(session ->
                session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            // [왜?] 이 브랜치는 토큰을 Authorization 헤더로만 받는다 → 브라우저가 자동 전송하는
            //        인증 수단(쿠키·세션)이 없어 CSRF가 성립하지 않는다. 그래서 비활성화가 맞다.
            //        cookie 패턴(base/oauth2-foundation)처럼 쿠키로 인증하면 CSRF 토큰이 필요하다.
            .csrf(csrf -> csrf.disable())
            .authorizeHttpRequests(auth -> auth
                // [왜?] logout은 인증 없이도 허용한다.
                //        Access Token이 이미 만료된 상태가 로그아웃의 전형적인 시점인데,
                //        인증을 요구하면 Refresh Token을 서버에서 폐기하지 못하고 TTL(7일)까지 살아남는다.
                //        요청 body의 Refresh Token jti 하나만 삭제하므로 인증 없이도 안전하다.
                .requestMatchers("/api/auth/login", "/api/auth/refresh", "/api/auth/logout",
                                 "/index.html", "/error").permitAll()
                .anyRequest().authenticated()
            )
            .authenticationProvider(authenticationProvider())
            // [왜?] UsernamePasswordAuthenticationFilter 앞에 배치: 폼 로그인 처리 전에 JWT 검증을 먼저 수행.
            .addFilterBefore(new JwtAuthenticationFilter(jwtProvider),
                    UsernamePasswordAuthenticationFilter.class)
            // [왜?] 기본 401/403 응답은 빈 body라 클라이언트가 원인을 알 수 없다.
            //        상태 코드만 유지하고 JSON으로 알린다(토큰·내부 정보는 담지 않는다).
            .exceptionHandling(ex -> ex
                .authenticationEntryPoint((request, response, authException) ->
                        response.sendError(401, "인증이 필요합니다"))
                .accessDeniedHandler((request, response, deniedException) ->
                        response.sendError(403, "권한이 없습니다")));

        return http.build();
    }
}
