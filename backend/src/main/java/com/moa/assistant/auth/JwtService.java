package com.moa.assistant.auth;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Service;

import com.moa.assistant.api.ApiException;

/**
 * JWT 발급·검사 (docs/api.md 1·2·2-1장).
 * <ul>
 *   <li>토큰 안에 type(access/refresh)을 넣고, 검사기를 둘로 나눠 <b>서로 바꿔 쓰면 거절</b> (RamenLog에서 찾은 약점)</li>
 *   <li>refresh는 Redis 허용 목록 auth:refresh:&lt;jti&gt; (남은 수명만큼 만료). 쓰면 지우고 새로 발급(회전) →
 *       한 번 쓴 토큰을 다시 보내면 목록에 없어서 거절 (탈취 감지). 로그아웃 = 목록에서 지우기</li>
 *   <li>서명 키는 환경 변수 JWT_SECRET. 없으면 켤 때마다 무작위 (저장소에 키가 절대 들어가지 않게)</li>
 * </ul>
 */
@Service
public class JwtService {

    private static final Logger log = LoggerFactory.getLogger(JwtService.class);
    static final String REFRESH_KEY = "auth:refresh:";

    private final JwtEncoder encoder;
    private final JwtDecoder accessDecoder;
    private final JwtDecoder refreshDecoder;
    private final StringRedisTemplate redis;
    private final UserRepository users;
    private final String issuer;
    private final Duration accessTtl;
    private final Duration refreshTtl;

    public JwtService(@Value("${app.jwt.secret:}") String secret, @Value("${app.jwt.issuer}") String issuer,
                      @Value("${app.jwt.access-ttl}") Duration accessTtl, @Value("${app.jwt.refresh-ttl}") Duration refreshTtl,
                      StringRedisTemplate redis, UserRepository users) {
        SecretKey key = new SecretKeySpec(keyBytes(secret), "HmacSHA256");
        this.encoder = NimbusJwtEncoder.withSecretKey(key).build();
        this.accessDecoder = decoder(key, issuer, "access");
        this.refreshDecoder = decoder(key, issuer, "refresh");
        this.redis = redis;
        this.users = users;
        this.issuer = issuer;
        this.accessTtl = accessTtl;
        this.refreshTtl = refreshTtl;
    }

    /** Spring Security(리소스 서버)가 쓰는 검사기: 서명 + 만료 + 발급자 + type=access */
    public JwtDecoder accessDecoder() {
        return accessDecoder;
    }

    public record Tokens(String accessToken, String refreshToken, String tokenType, long expiresIn) {
    }

    public Tokens issue(UserAccount user) {
        return issue(user, Instant.now());
    }

    /** 시각을 받는 버전 (테스트에서 이미 만료된 토큰을 만들 때) */
    public Tokens issue(UserAccount user, Instant now) {
        String access = encode(user, "access", UUID.randomUUID().toString(), now, accessTtl);
        String jti = UUID.randomUUID().toString();
        String refresh = encode(user, "refresh", jti, now, refreshTtl);
        Duration left = Duration.between(Instant.now(), now.plus(refreshTtl));
        if (!left.isNegative() && !left.isZero()) {
            redis.opsForValue().set(REFRESH_KEY + jti, user.employeeId(), left);  // 만료 시간을 꼭 붙임 (안 붙이면 계속 쌓임)
        }
        return new Tokens(access, refresh, "Bearer", accessTtl.toSeconds());
    }

    /** refresh 토큰으로 새 토큰 한 쌍. 쓴 refresh는 바로 지움(회전) */
    public Tokens refresh(String refreshToken) {
        Jwt jwt = decodeRefresh(refreshToken);
        // getAndDelete: "있는지 보고 지우기"를 한 번에 → 같은 토큰 두 요청이 동시에 와도 하나만 통과
        String owner = redis.opsForValue().getAndDelete(REFRESH_KEY + jwt.getId());
        if (owner == null || !owner.equals(jwt.getSubject())) {
            throw ApiException.invalidToken();  // 이미 썼거나 로그아웃한 토큰
        }
        UserAccount user = users.findByEmployeeId(jwt.getSubject()).orElseThrow(ApiException::invalidToken);
        return issue(user);
    }

    /** 로그아웃: 허용 목록에서 지우기. 이미 만료·위조된 토큰이어도 조용히 끝 (몇 번을 불러도 같은 결과) */
    public void logout(String refreshToken) {
        try {
            redis.delete(REFRESH_KEY + decodeRefresh(refreshToken).getId());
        } catch (ApiException e) {
            // 모르는 토큰이면 지울 것도 없음 → 204
        }
    }

    private Jwt decodeRefresh(String token) {
        try {
            return refreshDecoder.decode(token);
        } catch (JwtException | IllegalArgumentException e) {
            throw ApiException.invalidToken();
        }
    }

    private String encode(UserAccount user, String type, String jti, Instant now, Duration ttl) {
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(issuer).subject(user.employeeId()).id(jti)
                .issuedAt(now).expiresAt(now.plus(ttl))
                .claim("type", type)
                .build();  // 부서는 넣지 않음: 권한은 요청마다 DB에서 읽는다 (CLAUDE.md 원칙 1)
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
    }

    private static JwtDecoder decoder(SecretKey key, String issuer, String type) {
        NimbusJwtDecoder d = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        d.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuer),           // 서명 외에 만료·발급자
                new JwtClaimValidator<String>("type", type::equals)));   // access 자리에 refresh를 내면 거절
        return d;
    }

    private static byte[] keyBytes(String secret) {
        if (secret == null || secret.isBlank()) {
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            log.warn("JWT_SECRET이 없어 무작위 키를 씀 — 서버를 다시 켜면 모두 다시 로그인해야 함 (.env.example 참고)");
            return random;
        }
        byte[] b = secret.getBytes(StandardCharsets.UTF_8);
        if (b.length < 32) {
            throw new IllegalStateException("JWT_SECRET은 32바이트 이상이어야 함 (HS256)");
        }
        return b;
    }
}
