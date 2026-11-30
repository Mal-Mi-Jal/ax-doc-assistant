package com.moa.assistant.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.RestClient;

import com.moa.assistant.FakeEmbeddingConfiguration;
import com.moa.assistant.TestcontainersConfiguration;
import com.moa.assistant.auth.JwtService;
import com.moa.assistant.auth.UserRepository;
import com.moa.assistant.ingest.IngestService;

/**
 * docs/api.md 약속을 진짜 HTTP로 검사 (서버를 임의 포트로 띄움). 비밀번호·서명 키는 테스트 전용 값.
 * 임베딩은 가짜라 /api/ask는 기준값에서 NOT_FOUND가 됨 — 여기서는 모양·인증·권한만 본다 (답 품질은 evalAnswer).
 */
@Import({TestcontainersConfiguration.class, FakeEmbeddingConfiguration.class})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "app.demo.password=test-demo-password",
        "app.jwt.secret=test-only-secret-at-least-32-bytes-long!!"})
class ApiTests {

    static final Path REPO = Path.of("..").toAbsolutePath().normalize();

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

    RestClient http;

    @Autowired
    org.springframework.data.redis.core.StringRedisTemplate redis;

    @BeforeEach
    void setUp() {
        ingest.ingestAll(REPO.resolve("data/docs"), REPO);
        for (String pattern : List.of("ask:*", "rate:*")) {  // 캐시·사용량 카운트가 테스트끼리 섞이지 않게
            var keys = redis.keys(pattern);
            if (keys != null && !keys.isEmpty()) {
                redis.delete(keys);
            }
        }
        // 4xx·5xx에도 예외를 던지지 않고 응답을 그대로 받음 (오류 모양을 검사하려고)
        http = RestClient.builder().baseUrl("http://localhost:" + port)
                .defaultStatusHandler(HttpStatusCode::isError, (req, res) -> { })
                .build();
    }

    @Test
    void loginReturnsTokensAndUserThenMeWorks() {
        Map<String, Object> login = login("dev01", "test-demo-password").getBody();
        assertThat(login).containsKeys("accessToken", "refreshToken").containsEntry("tokenType", "Bearer")
                .containsEntry("expiresIn", 900);
        assertThat(map(login.get("user"))).containsEntry("employeeId", "dev01").containsEntry("dept", "DEV")
                .containsEntry("deptName", "개발팀").containsEntry("name", "정태호");

        ResponseEntity<Map> me = get("/api/me", (String) login.get("accessToken"));
        assertThat(me.getStatusCode().value()).isEqualTo(200);
        assertThat(me.getBody()).containsEntry("employeeId", "dev01").containsEntry("dept", "DEV");
    }

    @Test
    void wrongPasswordAndUnknownUserGiveTheSameError() {
        ResponseEntity<Map> wrongPw = login("dev01", "nope");
        ResponseEntity<Map> noUser = login("nobody", "test-demo-password");
        assertThat(wrongPw.getStatusCode().value()).isEqualTo(401);
        assertThat(error(wrongPw)).containsEntry("code", "INVALID_CREDENTIALS");
        assertThat(noUser.getBody()).isEqualTo(wrongPw.getBody());  // 아이디가 있는지 알려 주지 않음
    }

    @Test
    void tokensCannotBeSwapped() {
        Map<String, Object> t = login("dev01", "test-demo-password").getBody();
        // refresh 토큰을 access 자리에 → 거절 (type 검사)
        ResponseEntity<Map> me = get("/api/me", (String) t.get("refreshToken"));
        assertThat(me.getStatusCode().value()).isEqualTo(401);
        assertThat(error(me)).containsEntry("code", "INVALID_TOKEN");
        // access 토큰을 refresh 자리에 → 거절
        ResponseEntity<Map> refresh = post("/api/auth/refresh", null, Map.of("refreshToken", t.get("accessToken")));
        assertThat(error(refresh)).containsEntry("code", "INVALID_TOKEN");
    }

    @Test
    void expiredAccessTokenSaysTokenExpired() {
        var user = users.findByEmployeeId("dev01").orElseThrow();
        String expired = jwtService.issue(user, Instant.now().minus(Duration.ofHours(1))).accessToken();  // 45분 전에 만료
        ResponseEntity<Map> me = get("/api/me", expired);
        assertThat(me.getStatusCode().value()).isEqualTo(401);
        assertThat(error(me)).containsEntry("code", "TOKEN_EXPIRED");  // 화면은 이걸 보고 refresh를 시도함
    }

    @Test
    void tamperedTokenIsRejected() {
        String access = (String) login("dev01", "test-demo-password").getBody().get("accessToken");
        String[] parts = access.split("\\.");
        String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8).replace("dev01", "hr01");
        String forged = parts[0] + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8))
                + "." + parts[2];
        assertThat(error(get("/api/me", forged))).containsEntry("code", "INVALID_TOKEN");  // 서명이 안 맞음
    }

    @Test
    void refreshRotatesAndReusedRefreshTokenIsRejected() {
        Map<String, Object> first = login("dev01", "test-demo-password").getBody();
        ResponseEntity<Map> second = post("/api/auth/refresh", null, Map.of("refreshToken", first.get("refreshToken")));
        assertThat(second.getStatusCode().value()).isEqualTo(200);
        assertThat(second.getBody()).containsKeys("accessToken", "refreshToken").doesNotContainKey("user");
        assertThat(second.getBody().get("refreshToken")).isNotEqualTo(first.get("refreshToken"));
        // 이미 쓴 refresh 토큰을 다시 → 거절 (탈취 의심)
        ResponseEntity<Map> reuse = post("/api/auth/refresh", null, Map.of("refreshToken", first.get("refreshToken")));
        assertThat(error(reuse)).containsEntry("code", "INVALID_TOKEN");
        // 재사용이 감지되면 그 가족의 새 토큰도 같이 폐기 (8일차, Gemini 검토: 공격자가 먼저 회전시킨 토큰이 살아남지 않게)
        assertThat(error(post("/api/auth/refresh", null, Map.of("refreshToken", second.getBody().get("refreshToken")))))
                .containsEntry("code", "INVALID_TOKEN");
    }

    @Test
    void logoutWorksEvenWithExpiredAccessHeaderAndRevokesRefresh() {
        // docs/api.md 2-1장: access가 만료된 뒤 로그아웃해도 막히지 않아야 함 (Gemini 지적)
        var user = users.findByEmployeeId("dev01").orElseThrow();
        String expiredAccess = jwtService.issue(user, Instant.now().minus(Duration.ofHours(1))).accessToken();
        Map<String, Object> t = login("dev01", "test-demo-password").getBody();

        ResponseEntity<Map> out = post("/api/auth/logout", expiredAccess, Map.of("refreshToken", t.get("refreshToken")));
        assertThat(out.getStatusCode().value()).isEqualTo(204);
        assertThat(error(post("/api/auth/refresh", null, Map.of("refreshToken", t.get("refreshToken")))))
                .containsEntry("code", "INVALID_TOKEN");
        // 모르는 토큰으로 로그아웃해도 204 (몇 번을 불러도 같은 결과)
        assertThat(post("/api/auth/logout", null, Map.of("refreshToken", "garbage")).getStatusCode().value()).isEqualTo(204);
    }

    @Test
    void askNeedsLoginValidatesLengthAndAnswersInApiShape() {
        assertThat(error(post("/api/ask", null, Map.of("question", "연차 며칠 전?")))).containsEntry("code", "INVALID_TOKEN");
        String access = (String) login("dev01", "test-demo-password").getBody().get("accessToken");
        assertThat(error(post("/api/ask", access, Map.of("question", "   ")))).containsEntry("code", "BAD_REQUEST");
        assertThat(error(post("/api/ask", access, Map.of("question", "가".repeat(501))))).containsEntry("code", "BAD_REQUEST");

        ResponseEntity<Map> ask = post("/api/ask", access, Map.of("question", "연차 며칠 전에 신청해요?"));
        assertThat(ask.getStatusCode().value()).isEqualTo(200);
        assertThat(ask.getBody()).containsKeys("status", "answer", "citations", "meta");
        assertThat(map(ask.getBody().get("meta"))).containsKeys("latencyMs", "cached", "model");
    }

    @Test
    void documentEndpointHidesOtherDepartmentsAsNotFound() {
        String dev = (String) login("dev01", "test-demo-password").getBody().get("accessToken");
        ResponseEntity<Map> leave = get("/api/docs/pub-leave", dev);
        assertThat(leave.getStatusCode().value()).isEqualTo(200);
        assertThat(leave.getBody()).containsEntry("docId", "pub-leave").containsEntry("status", "active");
        assertThat((List<?>) leave.getBody().get("sections")).isNotEmpty();
        assertThat(map(((List<?>) leave.getBody().get("sections")).get(2))).containsEntry("section", "제3조 (신청 시기)");

        ResponseEntity<Map> foreign = get("/api/docs/sales-target-q4", dev);
        ResponseEntity<Map> missing = get("/api/docs/no-such-doc", dev);
        assertThat(foreign.getStatusCode().value()).isEqualTo(404);
        assertThat(foreign.getBody()).isEqualTo(missing.getBody());  // 남의 문서 = 없는 문서 (있다는 사실도 안 흘림)

        assertThat(get("/api/docs/dev-deploy-v1", dev).getBody()).containsEntry("status", "retired");  // 폐지 문서도 열림
    }

    @Test
    void departmentIsReadFromDatabaseNotFromToken() {
        String dev = (String) login("dev01", "test-demo-password").getBody().get("accessToken");
        assertThat(get("/api/docs/sales-target-q4", dev).getStatusCode().value()).isEqualTo(404);
        try {
            jdbc.update("UPDATE users SET dept = 'SALES' WHERE employee_id = 'dev01'");  // 영업팀으로 부서 이동
            // 토큰은 그대로인데 다음 요청부터 바로 영업 문서가 보임 (부서는 요청마다 DB에서 읽음)
            assertThat(get("/api/docs/sales-target-q4", dev).getStatusCode().value()).isEqualTo(200);
            assertThat(get("/api/docs/dev-deploy", dev).getStatusCode().value()).isEqualTo(404);
        } finally {
            jdbc.update("UPDATE users SET dept = 'DEV' WHERE employee_id = 'dev01'");
        }
    }

    @Test
    void eleventhQuestionInAMinuteGets429WithRetryAfter() {
        String access = (String) login("fin01", "test-demo-password").getBody().get("accessToken");
        for (int i = 0; i < 10; i++) {
            assertThat(post("/api/ask", access, Map.of("question", "질문 " + i)).getStatusCode().value()).isEqualTo(200);
        }
        ResponseEntity<Map> limited = post("/api/ask", access, Map.of("question", "질문 11"));
        assertThat(limited.getStatusCode().value()).isEqualTo(429);
        assertThat(error(limited)).containsEntry("code", "RATE_LIMITED").containsKey("retryAfterSeconds");
        assertThat((Integer) error(limited).get("retryAfterSeconds")).isBetween(1, 60);
        assertThat(limited.getHeaders().getFirst("Retry-After")).isEqualTo(String.valueOf(error(limited).get("retryAfterSeconds")));
    }

    @Test
    void sameQuestionTwiceIsServedFromCache() {
        String access = (String) login("dev01", "test-demo-password").getBody().get("accessToken");
        ResponseEntity<Map> first = post("/api/ask", access, Map.of("question", "출장 숙박비 한도"));
        ResponseEntity<Map> second = post("/api/ask", access, Map.of("question", "출장 숙박비 한도"));
        assertThat(map(first.getBody().get("meta"))).containsEntry("cached", false);
        assertThat(map(second.getBody().get("meta"))).containsEntry("cached", true);
        assertThat(second.getBody().get("answer")).isEqualTo(first.getBody().get("answer"));
        Integer logged = jdbc.queryForObject(
                "SELECT count(*) FROM question_logs WHERE employee_id = 'dev01' AND question = '출장 숙박비 한도'", Integer.class);
        assertThat(logged).isGreaterThanOrEqualTo(2);  // 캐시 적중도 로그에 남음 (적중률 계산용)
    }

    @Test
    void fiveFailedLoginsLockTheIdForTheRestOfTheMinuteEvenWithTheRightPassword() {
        for (int i = 0; i < 5; i++) {
            assertThat(error(login("hr01", "wrong-" + i))).containsEntry("code", "INVALID_CREDENTIALS");
        }
        ResponseEntity<Map> locked = login("hr01", "test-demo-password");  // 맞는 비밀번호여도
        assertThat(locked.getStatusCode().value()).isEqualTo(429);
        assertThat(error(locked)).containsEntry("code", "RATE_LIMITED");
        // 다른 아이디는 영향 없음
        assertThat(login("sales01", "test-demo-password").getStatusCode().value()).isEqualTo(200);
    }

    @Test
    void corsPreflightFromViteDevServerIsAllowed() {
        ResponseEntity<Void> pre = http.method(HttpMethod.OPTIONS).uri("/api/ask")
                .header("Origin", "http://localhost:5173").header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "authorization,content-type").retrieve().toBodilessEntity();
        assertThat(pre.getStatusCode().value()).isEqualTo(200);
        assertThat(pre.getHeaders().getFirst("Access-Control-Allow-Origin")).isEqualTo("http://localhost:5173");

        ResponseEntity<Void> evil = http.method(HttpMethod.OPTIONS).uri("/api/ask")
                .header("Origin", "http://evil.example").header("Access-Control-Request-Method", "POST").retrieve().toBodilessEntity();
        assertThat(evil.getHeaders().getFirst("Access-Control-Allow-Origin")).isNull();
    }

    @Test
    void loginFromComposeScreenOriginIsNotRejected() {
        // compose로 켠 화면(nginx, localhost:3000)에서 브라우저가 보내는 로그인. 브라우저는 같은 출처여도 POST에 Origin을 붙인다.
        // 허용 목록에 3000이 없을 때 "Invalid CORS request" 403이 났음 (공개 전 녹화에서 발견, smoke는 Origin 없이 보내서 못 잡음)
        int status = http.post().uri("/api/auth/login").header("Origin", "http://localhost:3000")
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .body(Map.of("employeeId", "dev01", "password", "test-demo-password"))
                .exchange((req, res) -> res.getStatusCode().value());
        assertThat(status).isEqualTo(200);
    }

    // ---- 도우미 ----

    private ResponseEntity<Map> login(String id, String pw) {
        return post("/api/auth/login", null, Map.of("employeeId", id, "password", pw));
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
    private static Map<String, Object> map(Object o) {
        return (Map<String, Object>) o;
    }

    private static Map<String, Object> error(ResponseEntity<Map> r) {
        return map(r.getBody().get("error"));
    }
}
