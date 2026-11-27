package com.moa.assistant.auth;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import jakarta.servlet.http.HttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

/**
 * 보안 설정. 세션 없이(STATELESS) JWT만 쓴다. 쿠키를 안 쓰므로 CSRF 보호는 끈다 (토큰은 Authorization 헤더로만).
 */
@Configuration
// 웹 서버로 켤 때만. ingest·평가 작업(web-application-type=none)에는 HttpSecurity가 없어서, 이게 없으면 앱이 아예 안 켜짐
// (6일차에 넣고 9일차에 evalAnswer를 돌리다 발견 — 6~8일차엔 그 작업들을 안 돌려서 몰랐음)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class SecurityConfig {

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http, JwtService jwt, AuthenticationEntryPoint entryPoint) throws Exception {
        http.csrf(c -> c.disable())
                .cors(Customizer.withDefaults())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()  // CORS 사전 요청
                        .requestMatchers("/api/auth/**").permitAll()               // 로그인·갱신·로그아웃
                        .requestMatchers("/actuator/health").permitAll()
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().denyAll())                                   // 정하지 않은 주소는 막음
                .oauth2ResourceServer(o -> o
                        .bearerTokenResolver(authPathsIgnoreHeader())
                        .jwt(j -> j.decoder(jwt.accessDecoder()))
                        .authenticationEntryPoint(entryPoint))
                .exceptionHandling(e -> e.authenticationEntryPoint(entryPoint));
        return http.build();
    }

    /**
     * /api/auth/**에서는 Authorization 헤더를 읽지 않는다. 안 그러면 permitAll이어도 만료된 access 헤더 때문에
     * 401이 먼저 나가서, 15분이 지난 뒤의 로그아웃·갱신이 막힘 (docs/api.md 2-1장, Gemini 지적 2026-11-24)
     */
    static BearerTokenResolver authPathsIgnoreHeader() {
        DefaultBearerTokenResolver normal = new DefaultBearerTokenResolver();
        // 문자열 startsWith 대신 Spring Security와 같은 경로 매처 (context-path·세미콜론 경로에서도 authorizeHttpRequests와 일치 — Gemini 검토)
        RequestMatcher authPaths = PathPatternRequestMatcher.withDefaults().matcher("/api/auth/**");
        return request -> authPaths.matches(request) ? null : normal.resolve(request);
    }

    /** 401을 docs/api.md 0-1장 모양으로: 만료"만"이면 TOKEN_EXPIRED(화면이 refresh 시도), 나머지는 INVALID_TOKEN */
    @Bean
    AuthenticationEntryPoint jsonEntryPoint(JsonMapper json) {
        return (request, response, ex) -> {
            boolean expired = onlyExpired(ex);
            writeError(json, response, expired ? "TOKEN_EXPIRED" : "INVALID_TOKEN",
                    expired ? "로그인이 만료됐어요. 다시 시도해 주세요." : "로그인이 필요해요. 다시 로그인해 주세요.");
        };
    }

    /**
     * 검증 오류가 "만료" 하나뿐일 때만 true. 만료된 refresh 토큰을 access 자리에 넣으면 만료 + type 오류 둘이라 false
     * → INVALID_TOKEN (예전엔 메시지에 "expired"만 있으면 TOKEN_EXPIRED라 화면이 쓸데없이 refresh를 시도함 — Gemini 검토)
     */
    static boolean onlyExpired(AuthenticationException ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t instanceof JwtValidationException v) {
                return !v.getErrors().isEmpty() && v.getErrors().stream()
                        .allMatch(e -> e.getDescription() != null && e.getDescription().startsWith("Jwt expired"));
            }
        }
        return false;
    }

    private static void writeError(JsonMapper json, HttpServletResponse response, String code, String message)
            throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(json.writeValueAsString(Map.of("error", Map.of("code", code, "message", message))));
    }

    /** 화면(Vite 개발 서버)이 /api/**를 부를 수 있게. Security 필터가 먼저 받으므로 CORS도 여기서 */
    @Bean
    CorsConfigurationSource corsConfigurationSource(@Value("${app.cors.allowed-origins}") List<String> origins) {
        CorsConfiguration c = new CorsConfiguration();
        c.setAllowedOrigins(origins);
        c.setAllowedMethods(List.of("GET", "POST"));
        c.setAllowedHeaders(List.of("Authorization", "Content-Type"));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", c);
        return source;
    }
}
