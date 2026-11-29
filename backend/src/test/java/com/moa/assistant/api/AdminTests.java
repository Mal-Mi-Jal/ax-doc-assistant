package com.moa.assistant.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.RestClient;

import com.moa.assistant.FakeEmbeddingConfiguration;
import com.moa.assistant.TestcontainersConfiguration;
import com.moa.assistant.ingest.IngestService;
import com.moa.assistant.ops.AdminMetrics;

/**
 * 관리자 대시보드 (docs/api.md 7장)를 진짜 HTTP로. 핵심은 ① 일반 직원은 어떤 경우에도 403 ② role은 요청마다 DB에서
 * ③ 지표 숫자가 로그와 맞음 (빈 날·빈 부서 0, 캐시/비캐시 지연 분리, 기간 밖 제외).
 */
@Import({TestcontainersConfiguration.class, FakeEmbeddingConfiguration.class})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "app.demo.password=test-demo-password",
        "app.jwt.secret=test-only-secret-at-least-32-bytes-long!!"})
class AdminTests {

    static final Path REPO = Path.of("..").toAbsolutePath().normalize();

    @LocalServerPort
    int port;

    @Autowired
    IngestService ingest;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    org.springframework.data.redis.core.StringRedisTemplate redis;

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
        jdbc.update("DELETE FROM question_logs");
        http = RestClient.builder().baseUrl("http://localhost:" + port)
                .defaultStatusHandler(HttpStatusCode::isError, (req, res) -> { })
                .build();
    }

    // ---- 권한 ----

    @Test
    void roleIsInLoginAndMe() {
        Map<String, Object> admin = login("admin01");
        assertThat(map(admin.get("user"))).containsEntry("role", "ADMIN").containsEntry("dept", "HR")
                .containsEntry("name", "박지현");
        assertThat(get("/api/me", token(admin)).getBody()).containsEntry("role", "ADMIN");

        Map<String, Object> dev = login("dev01");
        assertThat(map(dev.get("user"))).containsEntry("role", "USER");
        assertThat(get("/api/me", token(dev)).getBody()).containsEntry("role", "USER");
    }

    @Test
    void everyNonAdminGets403BeforeAnyValidation() {
        for (String id : List.of("hr01", "dev01", "sales01", "fin01")) {
            String t = token(login(id));
            // 잘못된 값이어도 400이 아니라 403 (관리자 확인이 먼저 — 값 규칙도 흘리지 않음)
            for (String path : List.of("/api/admin/metrics", "/api/admin/questions", "/api/admin/metrics?days=abc",
                    "/api/admin/questions?limit=0")) {
                ResponseEntity<Map> r = get(path, t);
                assertThat(r.getStatusCode().value()).as(id + " " + path).isEqualTo(403);
                assertThat(error(r)).containsEntry("code", "FORBIDDEN");
                assertThat(r.getBody()).doesNotContainKeys("total", "items");
            }
        }
        // 로그인 안 하면 401 (403이 아님)
        assertThat(get("/api/admin/metrics", null).getStatusCode().value()).isEqualTo(401);
    }

    @Test
    void demotedAdminLosesAccessOnNextRequestWithSameToken() {
        String t = token(login("admin01"));
        assertThat(get("/api/admin/metrics", t).getStatusCode().value()).isEqualTo(200);
        try {
            jdbc.update("UPDATE users SET role = 'USER' WHERE employee_id = 'admin01'");
            // 토큰은 그대로인데 다음 요청부터 403 (토큰에 role을 넣지 않고 요청마다 DB에서 읽기 때문)
            assertThat(get("/api/admin/metrics", t).getStatusCode().value()).isEqualTo(403);
        } finally {
            jdbc.update("UPDATE users SET role = 'ADMIN' WHERE employee_id = 'admin01'");
        }
        assertThat(get("/api/admin/metrics", t).getStatusCode().value()).isEqualTo(200);
    }

    @Test
    void badParamsFromAdminAre400() {
        String t = token(login("admin01"));
        for (String path : List.of("/api/admin/metrics?days=0", "/api/admin/metrics?days=31",
                "/api/admin/metrics?days=abc", "/api/admin/questions?limit=0", "/api/admin/questions?limit=101",
                "/api/admin/questions?limit=1.5")) {
            ResponseEntity<Map> r = get(path, t);
            assertThat(r.getStatusCode().value()).as(path).isEqualTo(400);
            assertThat(error(r)).containsEntry("code", "BAD_REQUEST");
        }
    }

    // ---- 지표 ----

    @Test
    void metricsMatchTheLogs() {
        // 오늘 5건, 2일 전 2건, 10일 전 1건 (7일에는 빠지고 30일에는 들어감)
        log("0 hours", "dev01", "DEV", "ANSWERED", false, "local", 100);
        log("0 hours", "dev01", "DEV", "NOT_FOUND", false, null, 200);     // 기준값 미만 → LLM 안 부름
        log("0 hours", "sales01", "SALES", "BLOCKED", false, "local", 300);
        log("0 hours", "dev01", "DEV", "ANSWERED", true, "local", 5);      // 캐시 적중
        log("0 hours", "dev01", "DEV", "ANSWERED", true, "local", 25);
        log("2 days", "hr01", "HR", "ANSWERED", false, "local", 400);
        log("2 days", "hr01", "HR", "NOT_FOUND", false, "local", 1000);    // LLM이 [모름] → LLM은 부름
        log("10 days", "fin01", "FIN", "ANSWERED", false, "local", 50);

        Map<String, Object> m = get("/api/admin/metrics", token(login("admin01"))).getBody();
        LocalDate today = LocalDate.now(AdminMetrics.SEOUL);
        assertThat(m).containsEntry("days", 7).containsEntry("from", today.minusDays(6).toString())
                .containsEntry("to", today.toString())
                .containsEntry("total", 7).containsEntry("answered", 4).containsEntry("notFound", 2)
                .containsEntry("blocked", 1).containsEntry("cached", 2).containsEntry("cacheHitRate", 0.286)
                .containsEntry("llmCalls", 4);
        // 비캐시 [100,200,300,400,1000] → p50 300, p95 = 400 + 0.8×600 = 880 / 캐시 [5,25] → 15, 24
        assertThat(map(m.get("latencyMs"))).containsEntry("p50", 300).containsEntry("p95", 880);
        assertThat(map(m.get("cachedLatencyMs"))).containsEntry("p50", 15).containsEntry("p95", 24);

        List<Map<String, Object>> byDept = list(m.get("byDept"));
        assertThat(byDept).extracting(d -> d.get("dept")).containsExactly("HR", "DEV", "SALES", "FIN");
        assertThat(byDept.get(0)).containsEntry("deptName", "인사팀").containsEntry("total", 2)
                .containsEntry("answered", 1).containsEntry("notFound", 1);
        assertThat(byDept.get(1)).containsEntry("total", 4).containsEntry("answered", 3).containsEntry("notFound", 1);
        assertThat(byDept.get(2)).containsEntry("total", 1).containsEntry("blocked", 1);
        assertThat(byDept.get(3)).containsEntry("total", 0);  // 기간 안에 질문 없는 부서도 0으로

        List<Map<String, Object>> byDay = list(m.get("byDay"));
        assertThat(byDay).hasSize(7);
        assertThat(byDay.get(0)).containsEntry("date", today.minusDays(6).toString()).containsEntry("total", 0);
        assertThat(byDay.get(4)).containsEntry("date", today.minusDays(2).toString()).containsEntry("total", 2);
        assertThat(byDay.get(6)).containsEntry("date", today.toString()).containsEntry("total", 5)
                .containsEntry("answered", 3).containsEntry("notFound", 1).containsEntry("blocked", 1);

        Map<String, Object> m30 = get("/api/admin/metrics?days=30", token(login("admin01"))).getBody();
        assertThat(m30).containsEntry("total", 8);
        assertThat(list(m30.get("byDay"))).hasSize(30);
        assertThat(list(m30.get("byDept")).get(3)).containsEntry("total", 1);
    }

    @Test
    void emptyLogsGiveZerosAndNullLatency() {
        Map<String, Object> m = get("/api/admin/metrics?days=1", token(login("admin01"))).getBody();
        assertThat(m).containsEntry("total", 0).containsEntry("cacheHitRate", 0.0).containsEntry("llmCalls", 0);
        assertThat(m.get("latencyMs")).isNull();
        assertThat(m.get("cachedLatencyMs")).isNull();
        assertThat(m).containsKeys("latencyMs", "cachedLatencyMs");  // 키는 있고 값이 null (화면은 "—")
        assertThat(list(m.get("byDay"))).hasSize(1);
        assertThat(list(m.get("byDept"))).hasSize(4);
    }

    // ---- 최근 질문 ----

    @Test
    void recentQuestionsShowRealAskNewestFirst() {
        log("1 hours", "hr01", "HR", "ANSWERED", false, "local", 400);
        String dev = token(login("dev01"));
        ResponseEntity<Map> ask = post("/api/ask", dev, Map.of("question", "연차 며칠 전에 내야 돼요?"));
        assertThat(ask.getStatusCode().value()).isEqualTo(200);

        String admin = token(login("admin01"));
        List<Map<String, Object>> items = list(get("/api/admin/questions", admin).getBody().get("items"));
        assertThat(items).hasSize(2);
        Map<String, Object> first = items.get(0);  // 방금 물은 것이 맨 위
        assertThat(first).containsEntry("employeeId", "dev01").containsEntry("dept", "DEV")
                .containsEntry("question", "연차 며칠 전에 내야 돼요?").containsEntry("status", "NOT_FOUND")
                .containsEntry("cached", false).containsKeys("id", "latencyMs", "model", "citedDocIds", "reason");
        assertThat((String) first.get("createdAt")).matches("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\+09:00");
        assertThat((String) first.get("reason")).startsWith("검색 점수");  // 가짜 임베딩 → 기준값 미만
        assertThat(items.get(1)).containsEntry("employeeId", "hr01");

        assertThat(list(get("/api/admin/questions?limit=1", admin).getBody().get("items"))).hasSize(1);
    }

    // ---- 도우미 ----

    private void log(String ago, String employeeId, String dept, String status, boolean cached, String model,
                     int latencyMs) {
        jdbc.update("""
                INSERT INTO question_logs (created_at, employee_id, dept, question, status, cached, model, latency_ms,
                                           reason, cited_doc_ids)
                VALUES (now() - ?::interval, ?, ?, '테스트 질문', ?, ?, ?, ?, '테스트', '{pub-leave}')
                """, ago, employeeId, dept, status, cached, model, latencyMs);
    }

    private Map<String, Object> login(String id) {
        ResponseEntity<Map> r = post("/api/auth/login", null, Map.of("employeeId", id, "password", "test-demo-password"));
        assertThat(r.getStatusCode().value()).as("login " + id).isEqualTo(200);
        return map(r.getBody());
    }

    private static String token(Map<String, Object> login) {
        return (String) login.get("accessToken");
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

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object o) {
        return (List<Map<String, Object>>) o;
    }

    private static Map<String, Object> error(ResponseEntity<Map> r) {
        return map(r.getBody().get("error"));
    }
}
