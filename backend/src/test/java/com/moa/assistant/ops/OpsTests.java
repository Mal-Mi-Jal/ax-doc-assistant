package com.moa.assistant.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

import com.moa.assistant.FakeEmbeddingConfiguration;
import com.moa.assistant.TestcontainersConfiguration;
import com.moa.assistant.answer.AnswerService;
import com.moa.assistant.answer.AskResult;
import com.moa.assistant.answer.AskResult.Citation;
import com.moa.assistant.auth.UserAccount;
import com.moa.assistant.ingest.IngestService;
import com.moa.assistant.search.AccessScope;
import com.moa.assistant.search.SearchService;

/**
 * 8일차: 권한 범위 캐시(원칙 2), 캐시 무효화, 사용량 제한, 질문 로그.
 * 가짜 LLM은 [1] 자료를 인용하는 답을 만들어, 캐시에 "인용이 달린 답"이 실제로 저장되게 한다.
 */
@Import({TestcontainersConfiguration.class, FakeEmbeddingConfiguration.class})
@SpringBootTest
class OpsTests {

    static final Path REPO = Path.of("..").toAbsolutePath().normalize();
    static final UserAccount SALES = new UserAccount(1, "sales01", "조민서", "SALES", "x");
    static final UserAccount DEV = new UserAccount(2, "dev01", "정태호", "DEV", "x");

    @Autowired
    IngestService ingest;

    @Autowired
    SearchService search;

    @Autowired
    AnswerCache cache;

    @Autowired
    RateLimiter rateLimiter;

    @Autowired
    QuestionLogRepository logs;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    JdbcTemplate jdbc;

    CitingChatModel chat;
    AskService askService;

    @BeforeEach
    void setUp() {
        ingest.ingestAll(REPO.resolve("data/docs"), REPO);
        for (String pattern : List.of("ask:*", "rate:*")) {  // 캐시·사용량 카운트가 다른 테스트와 섞이지 않게
            Set<String> keys = redis.keys(pattern);
            if (keys != null && !keys.isEmpty()) {
                redis.delete(keys);
            }
        }
        jdbc.update("DELETE FROM question_logs");
        chat = new CitingChatModel();
        // 기준값 -1: 가짜 임베딩이라도 LLM까지 가게 함 (기준값 동작은 AnswerServiceTests에서)
        askService = new AskService(rateLimiter, cache, new AnswerService(search, chat, -1.0, 5), logs);
    }

    @Test
    void cachedAnswerOfOneDepartmentIsNeverServedToAnother() {
        // 질문 = 영업 특례 조각의 글 자체 → 가짜 임베딩(같은 글 = 같은 벡터)과 키워드 모두에서 그 조각이 1위 (영업팀에게만 보임)
        Map<String, Object> c = jdbc.queryForMap("""
                SELECT d.title, c.section, c.content FROM chunks c JOIN documents d ON d.id = c.document_id
                WHERE d.id = 'sales-travel-special' AND c.section LIKE '제2조%'
                """);
        String q = c.get("title") + " > " + c.get("section") + "\n" + c.get("content");
        AskResult sales = askService.ask(SALES, q);
        assertThat(sales.status()).isEqualTo(AskResult.Status.ANSWERED);
        assertThat(sales.citations()).extracting(Citation::docId).contains("sales-travel-special");
        assertThat(sales.meta().cached()).isFalse();

        AskResult salesAgain = askService.ask(SALES, q);
        assertThat(salesAgain.meta().cached()).isTrue();  // 같은 부서·같은 질문 → 캐시
        assertThat(salesAgain.citations()).isEqualTo(sales.citations());
        int callsAfterSales = chat.calls;

        // 개발팀이 똑같은 질문 → 영업팀 캐시를 받으면 유출. 새로 계산해야 하고, 결과에 영업 문서가 없어야 함
        AskResult dev = askService.ask(DEV, q);
        assertThat(dev.meta().cached()).isFalse();
        assertThat(chat.calls).isEqualTo(callsAfterSales + 1);
        assertThat(dev.citations()).extracting(Citation::docId).noneMatch(id -> id.startsWith("sales-"));
        assertThat(dev.answer()).doesNotContain("12만");
    }

    @Test
    void documentChangeInvalidatesOnlyAffectedScopes() {
        String q = "연차 신청 시기 3영업일";
        askService.ask(DEV, q);
        assertThat(askService.ask(DEV, q).meta().cached()).isTrue();

        cache.bumpVersions(List.of("HR"));  // 인사 문서만 바뀜 → 개발팀 범위(전사+개발)와 무관
        assertThat(askService.ask(DEV, q).meta().cached()).as("인사 문서 변경은 개발팀 캐시에 영향 없음").isTrue();

        cache.bumpVersions(List.of("PUBLIC"));  // 전사 문서가 바뀜 → 모든 부서 캐시 무효
        assertThat(askService.ask(DEV, q).meta().cached()).as("전사 문서 변경 → 다시 계산").isFalse();
    }

    @Test
    void ingestBumpsOldAndNewScopeOfChangedDocuments(@TempDir Path repo) throws IOException {
        Path docs = repo.resolve("data/docs");
        Path source = REPO.resolve("data/docs");
        try (Stream<Path> s = Files.walk(source)) {
            for (Path p : s.toList()) {
                Path t = docs.resolve(source.relativize(p).toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(t);
                } else {
                    Files.copy(p, t);
                }
            }
        }
        ingest.ingestAll(docs, repo);
        Map<String, Long> before = versions();

        // 전사 문서를 인사 전용으로 옮김 → 옛 범위(PUBLIC)와 새 범위(HR) 둘 다 올라야 함, DEV는 그대로
        Path org = docs.resolve("public/pub-org.md");
        Files.writeString(docs.resolve("hr/pub-org.md"), Files.readString(org)
                .replace("visibility: PUBLIC", "visibility: DEPT").replace("dept: null", "dept: HR"));
        Files.delete(org);
        ingest.ingestAll(docs, repo);

        Map<String, Long> after = versions();
        assertThat(after.get("PUBLIC")).isGreaterThan(before.get("PUBLIC"));
        assertThat(after.get("HR")).isGreaterThan(before.get("HR"));
        assertThat(after.get("DEV")).isEqualTo(before.get("DEV"));

        ingest.ingestAll(REPO.resolve("data/docs"), REPO);  // 다른 테스트를 위해 원래대로
    }

    @Test
    void blockedAnswersAreNotCached() {
        chat.reply = "자료에 따르면 999만 원이에요 [1].";  // 자료에 없는 숫자 → BLOCKED
        String q = "연차 신청 시기";
        assertThat(askService.ask(DEV, q).status()).isEqualTo(AskResult.Status.BLOCKED);
        assertThat(askService.ask(DEV, q).meta().cached()).isFalse();  // 일시적인 모델 실수를 24시간 굳히지 않음
    }

    @Test
    void sameQuestionWithExtraSpacesHitsTheSameCacheEntry() {
        askService.ask(DEV, "연차  신청   시기");
        assertThat(askService.ask(DEV, "  연차 신청 시기 ").meta().cached()).isTrue();
        assertThat(askService.ask(DEV, "연차 신청 시기는?").meta().cached()).isFalse();  // 글자가 다르면 다른 질문 (오탐 방지)
    }

    @Test
    void questionLogRecordsEveryAskWithDepartmentAndCacheFlag() {
        String q = "연차 신청 시기";
        askService.ask(DEV, q);
        askService.ask(DEV, q);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT employee_id, dept, status, cached, model, cited_doc_ids::text AS cited FROM question_logs ORDER BY id");
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)).containsEntry("employee_id", "dev01").containsEntry("dept", "DEV")
                .containsEntry("cached", false).containsEntry("model", "local");
        assertThat(rows.get(1)).containsEntry("cached", true);
        assertThat((String) rows.get(0).get("cited")).startsWith("{").doesNotContain("sales-");
    }

    @Test
    void rateLimitBlocksTheEleventhQuestionInAMinute() {
        String id = "rl-" + System.nanoTime();  // 다른 테스트와 섞이지 않게 새 아이디
        for (int i = 0; i < 10; i++) {
            rateLimiter.checkAsk(id);
        }
        assertThatThrownBy(() -> rateLimiter.checkAsk(id))
                .isInstanceOf(RateLimiter.RateLimitedException.class)
                .satisfies(e -> assertThat(((RateLimiter.RateLimitedException) e).retryAfterSeconds()).isBetween(1, 60));
        // 키에 만료가 붙어 있어야 함 (Lua로 INCR과 EXPIRE를 한 번에)
        Set<String> keys = redis.keys("rate:ask:" + id + ":*");
        assertThat(keys).hasSize(1);
        assertThat(redis.getExpire(keys.iterator().next())).isBetween(1L, 65L);
    }

    /** [1] 자료의 첫 숫자를 그대로 인용하는 가짜 LLM (출처 검사를 통과하는 답) */
    static class CitingChatModel implements ChatModel {
        int calls;
        String reply;

        @Override
        public ChatResponse call(Prompt prompt) {
            calls++;
            String text = reply;
            if (text == null) {
                String user = prompt.getUserMessage().getText();
                String first = user.substring(user.indexOf("[1]"), user.indexOf("[2]") > 0 ? user.indexOf("[2]") : user.length());
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?<![A-Za-z0-9-])\\d+(?![A-Za-z0-9])").matcher(first.substring(4));
                text = m.find() ? "자료에 따르면 " + m.group() + "이에요 [1]." : "자료에 있어요 [1].";
            }
            return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
        }
    }

    private Map<String, Long> versions() {
        Map<String, Long> v = new java.util.HashMap<>();
        for (String s : List.of("PUBLIC", "HR", "DEV", "SALES", "FIN")) {
            String x = redis.opsForValue().get(AnswerCache.VERSION_KEY + s);
            v.put(s, x == null ? 0L : Long.parseLong(x));
        }
        return v;
    }
}
