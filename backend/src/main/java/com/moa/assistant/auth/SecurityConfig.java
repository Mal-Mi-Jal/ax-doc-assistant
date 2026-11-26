package com.moa.assistant.auth;

import java.io.IOException;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import jakarta.servlet.http.HttpServletResponse;

/**
 * 보안 설정. 세션 없이(STATELESS) JWT만 쓴다. 쿠키를 안 쓰므로 CSRF 보호는 끈다 (토큰은 Authorization 헤더로만).
 */
@Configuration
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
        return request -> request.getRequestURI().startsWith("/api/auth/") ? null : normal.resolve(request);
    }

    /** 401을 docs/api.md 0-1장 모양으로: 만료면 TOKEN_EXPIRED(화면이 refresh 시도), 나머지는 INVALID_TOKEN */
    @Bean
    AuthenticationEntryPoint jsonEntryPoint() {
        return (request, response, ex) -> writeError(response, expired(ex) ? "TOKEN_EXPIRED" : "INVALID_TOKEN",
                expired(ex) ? "로그인이 만료됐어요. 다시 시도해 주세요." : "로그인이 필요해요. 다시 로그인해 주세요.");
    }

    /** JwtTimestampValidator의 메시지가 "Jwt expired at ..."이라 원인 사슬에서 찾는다 */
    static boolean expired(AuthenticationException ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t.getMessage() != null && t.getMessage().contains("expired")) {
                return true;
            }
        }
        return false;
    }

    private static void writeError(HttpServletResponse response, String code, String message) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"error\":{\"code\":\"" + code + "\",\"message\":\"" + message + "\"}}");
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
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
