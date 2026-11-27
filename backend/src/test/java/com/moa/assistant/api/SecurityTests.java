package com.moa.assistant.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.web.client.RestClient;

import com.moa.assistant.FakeEmbeddingConfiguration;
import com.moa.assistant.TestcontainersConfiguration;
import com.moa.assistant.auth.JwtService;
import com.moa.assistant.auth.UserAccount;
import com.moa.assistant.auth.UserRepository;
import com.moa.assistant.ingest.IngestService;

/**
 * Gemini 8일차 보안 검토에서 "ApiTests가 회귀를 못 잡는 곳"으로 짚은 것들. ApiTests와 같은 설정이라 같은 서버·컨테이너를 씀.
 */
@Import({TestcontainersConfiguration.class, FakeEmbeddingConfiguration.class})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "app.demo.password=test-demo-password",
        "app.jwt.secret=test-only-secret-at-least-32-bytes-long!!"})
class SecurityTests {

    static final Path REPO = Path.of("..").toAbsolutePath().normalize();
    static final String SECRET = "test-only-secret-at-least-32-bytes-long!!";

    @LocalServerPort
    int port;

    @Autowired
    IngestService ingest;

    @Autowired
    JwtService jwtService;

    @Autowired
    UserRepository users;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    StringRedisTemplate redis;

    RestClient http;

    @BeforeEach
    void setUp() {
        ingest.ingestAll(REPO.resolve("data/docs"), REPO);
        for (String pattern : List.of("ask:*", "rate:*")) {
            var keys = redis.keys(pattern);
            if (keys != null && !keys.isEmpty()) {
                redis.delete(keys);
            }
        }
        http = RestClient.builder().baseUrl("http://localhost:" + port)
                .defaultStatusHandler(HttpStatusCode::isError, (req, res) -> { }).build();
    }

    // ---- 토큰 위조 ----

    @Test
    void unsignedAlgNoneTokenIsRejected() {
        String header = b64("{\"alg\":\"none\",\"typ\":\"JWT\"}");
        long now = Instant.now().getEpochSecond();
        String payload = b64("{\"iss\":\"moa-assistant\",\"sub\":\"hr01\",\"jti\":\"x\",\"type\":\"access\",\"iat\":" + now
                + ",\"exp\":" + (now + 600) + "}");
        assertThat(error(get("/api/me", header + "." + payload + "."))).containsEntry("code", "INVALID_TOKEN");
    }

    @Test
    void tokensWithWrongIssuerOrMissingClaimsAreRejectedEvenWithTheRightKey() {
        // 같은 키로 서명했지만 발급자가 다름 / type 없음 / jti 없음 → 모두 거절
        assertThat(error(get("/api/me", forge(Map.of("iss", "evil", "type", "access", "jti", "a")))))
                .containsEntry("code", "INVALID_TOKEN");
        assertThat(error(get("/api/me", forge(Map.of("iss", "moa-assistant", "jti", "a")))))
                .containsEntry("code", "INVALID_TOKEN");
        assertThat(error(get("/api/me", forge(Map.of("iss", "moa-assistant", "type", "access")))))
                .containsEntry("code", "INVALID_TOKEN");
        // 대조군: 모두 갖추면 통과 (위 거절이 키 때문이 아님을 확인)
        assertThat(get("/api/me", forge(Map.of("iss", "moa-assistant", "type", "access", "jti", "a"))).getStatusCode().value())
                .isEqualTo(200);
    }

    @Test
    void shortJwtSecretFailsAtStartup() {
        assertThatThrownBy(() -> new JwtService("too-short", "moa-assistant", Duration.ofMinutes(15), Duration.ofDays(7), null, null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("32바이트");
    }

    @Test
    void expiredRefreshTokenInAccessSlotIsInvalidNotExpired() {
        // 만료 + type 오류 둘 → TOKEN_EXPIRED가 아니라 INVALID_TOKEN (화면이 쓸데없이 refresh를 시도하지 않게)
        UserAccount dev = users.findByEmployeeId("dev01").orElseThrow();
        String expiredRefresh = jwtService.issue(dev, Instant.now().minus(Duration.ofDays(8))).refreshToken();
        assertThat(error(get("/api/me", expiredRefresh))).containsEntry("code", "INVALID_TOKEN");
        assertThat(error(post("/api/auth/refresh", null, Map.of("refreshToken", expiredRefresh)))).containsEntry("code", "INVALID_TOKEN");
    }

    // ---- refresh 회전 ----

    @Test
    void concurrentRefreshWithTheSameTokenSucceedsOnlyOnce() throws Exception {
        String refresh = (String) login("dev01").get("refreshToken");
        ExecutorService pool = Executors.newFixedThreadPool(5);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            results.add(pool.submit(() -> {
                go.await();
                return post("/api/auth/refresh", null, Map.of("refreshToken", refresh)).getStatusCode().value();
            }));
        }
        go.countDown();
        int ok = 0;
        for (Future<Integer> f : results) {
            ok += f.get() == 200 ? 1 : 0;
        }
        pool.shutdown();
        assertThat(ok).as("GETDEL로 정확히 한 번만 통과").isEqualTo(1);
    }

    @Test
    void reusingAnOldRefreshTokenRevokesTheWholeFamily() {
        String r1 = (String) login("dev01").get("refreshToken");
        // 공격자가 r1을 먼저 써서 r2를 받음
        String r2 = (String) post("/api/auth/refresh", null, Map.of("refreshToken", r1)).getBody().get("refreshToken");
        // 정상 사용자가 r1을 다시 냄 → 재사용 감지
        assertThat(error(post("/api/auth/refresh", null, Map.of("refreshToken", r1)))).containsEntry("code", "INVALID_TOKEN");
        // 공격자의 r2도 같이 죽어야 함 (토큰 가족 폐기)
        assertThat(error(post("/api/auth/refresh", null, Map.of("refreshToken", r2)))).containsEntry("code", "INVALID_TOKEN");
        // 다른 로그인(다른 가족)은 영향 없음
        String other = (String) login("dev01").get("refreshToken");
        assertThat(post("/api/auth/refresh", null, Map.of("refreshToken", other)).getStatusCode().value()).isEqualTo(200);
    }

    @Test
    void refreshWorksWithAnExpiredAccessHeaderAttached() {
        UserAccount dev = users.findByEmployeeId("dev01").orElseThrow();
        String expiredAccess = jwtService.issue(dev, Instant.now().minus(Duration.ofHours(1))).accessToken();
        String refresh = (String) login("dev01").get("refreshToken");
        assertThat(post("/api/auth/refresh", expiredAccess, Map.of("refreshToken", refresh)).getStatusCode().value()).isEqualTo(200);
    }

    // ---- 인증 없이 / 퇴사자 ----

    @Test
    void everyApiPathNeedsLoginAndUnknownPathsAreClosed() {
        for (String path : List.of("/api/me", "/api/docs/pub-leave", "/api/unknown", "/anything", "/actuator/env")) {
            ResponseEntity<Map> r = get(path, null);
            assertThat(r.getStatusCode().value()).as(path).isEqualTo(401);
        }
    }

    @Test
    void deletedUsersActiveAccessTokenStopsWorkingImmediately() {
        String access = (String) login("fin01").get("accessToken");
        UserAccount fin = users.findByEmployeeId("fin01").orElseThrow();
        try {
            jdbc.update("DELETE FROM users WHERE employee_id = 'fin01'");  // 퇴사
            assertThat(error(get("/api/me", access))).containsEntry("code", "INVALID_TOKEN");  // 15분을 기다리지 않음
        } finally {
            users.upsert(fin.employeeId(), fin.name(), fin.dept(), fin.passwordHash());
        }
    }

    // ---- 문서 ----

    @Test
    void otherDepartmentsRetiredDocumentAndOddIdsAreNotFound() {
        String dev = (String) login("dev01").get("accessToken");
        Map<String, Object> missing = get("/api/docs/no-such-doc", dev).getBody();
        for (String id : List.of("sales-discount-v1", "pub-leave' OR '1'='1", "..%2F..%2Fetc%2Fpasswd", "%00", "PUB-LEAVE")) {
            ResponseEntity<Map> r = http.get().uri("/api/docs/" + id).header("Authorization", "Bearer " + dev)
                    .retrieve().toEntity(Map.class);
            // 경로 조작(%2F)은 Spring Security 방화벽이 요청 자체를 거절 → 401로 나옴. 문서가 안 나가면 목적 달성
            assertThat(r.getStatusCode().value()).as(id).isIn(400, 401, 404);
            if (r.getStatusCode().value() == 404) {
                assertThat(r.getBody()).as(id).isEqualTo(missing);
            }
        }
    }

    // ---- 기타 ----

    @Test
    void healthShowsOnlyStatusWithoutLogin() {
        ResponseEntity<Map> h = get("/actuator/health", null);
        assertThat(h.getStatusCode().value()).isEqualTo(200);
        assertThat(h.getBody()).containsEntry("status", "UP").doesNotContainKey("components");
    }

    @Test
    void overlongPasswordIsJustWrongNot500() {
        ResponseEntity<Map> r = post("/api/auth/login", null, Map.of("employeeId", "dev01", "password", "가".repeat(30)));  // 90바이트
        assertThat(r.getStatusCode().value()).isEqualTo(401);
        assertThat(error(r)).containsEntry("code", "INVALID_CREDENTIALS");
    }

    @Test
    void wrongMethodAndContentTypeAreNot500() {
        assertThat(get("/api/auth/login", null).getStatusCode().value()).isEqualTo(405);
        String access = (String) login("dev01").get("accessToken");
        ResponseEntity<Map> r = http.post().uri("/api/ask").header("Authorization", "Bearer " + access)
                .contentType(MediaType.TEXT_PLAIN).body("연차").retrieve().toEntity(Map.class);
        assertThat(r.getStatusCode().value()).isEqualTo(415);
    }

    // ---- 도우미 ----

    private String forge(Map<String, Object> claims) {
        var encoder = NimbusJwtEncoder.withSecretKey(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256")).build();
        Instant now = Instant.now();
        JwtClaimsSet.Builder b = JwtClaimsSet.builder().subject("dev01").issuedAt(now).expiresAt(now.plusSeconds(600));
        claims.forEach(b::claim);
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), b.build())).getTokenValue();
    }

    private static String b64(String s) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    private Map<String, Object> login(String id) {
        return post("/api/auth/login", null, Map.of("employeeId", id, "password", "test-demo-password")).getBody();
    }

    private ResponseEntity<Map> get(String path, String token) {
        var req = http.get().uri(path);
        if (token != null) {
            req = req.header("Authorization", "Bearer " + token);
        }
        return req.retrieve().toEntity(Map.class);
    }

    private ResponseEntity<Map> post(String path, String token, Object body) {
        var req = http.post().uri(path).contentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            req = req.header("Authorization", "Bearer " + token);
        }
        return req.body(body).retrieve().toEntity(Map.class);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> error(ResponseEntity<Map> r) {
        return (Map<String, Object>) r.getBody().get("error");
    }
}
