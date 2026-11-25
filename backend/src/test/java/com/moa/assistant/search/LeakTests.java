package com.moa.assistant.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.moa.assistant.FakeEmbeddingConfiguration;
import com.moa.assistant.FakeEmbeddingConfiguration.FakeEmbeddingModel;
import com.moa.assistant.TestcontainersConfiguration;
import com.moa.assistant.eval.EvalQuestion;
import com.moa.assistant.ingest.IngestService;
import com.moa.assistant.search.SearchService.Hit;
import com.moa.assistant.search.SearchService.Mode;
import com.moa.assistant.search.SearchService.Options;
import com.moa.assistant.search.SearchService.RetiredPolicy;

/**
 * 유출 테스트 (plan.md 6장 ①, 7장 "권한 유출 0"). 진짜 Postgres에 실제 가상 문서 40개를 넣고,
 * 어떤 질문을 넣어도 검색 결과에 그 직원이 볼 수 없는 문서가 나오지 않는지 확인한다.
 * 임베딩은 가짜(글자가 같으면 같은 벡터)라 검색 품질이 아니라 "권한 필터가 빠지는 경로가 없는지"를 본다.
 */
@Import({TestcontainersConfiguration.class, FakeEmbeddingConfiguration.class})
@SpringBootTest
class LeakTests {

    static final Path REPO = Path.of("..").toAbsolutePath().normalize();
    static final List<String> DEPTS = List.of("HR", "DEV", "SALES", "FIN");
    /** 모든 모드 × 모든 폐지 정책 (Gemini 검토: PENALIZE도 넣어 둬야 나중에 분기가 갈릴 때 회귀를 잡음) */
    static final List<Options> ALL_OPTIONS = new ArrayList<>();
    /** 가장 무거운 테스트용: SQL이 다른 조합만 (PENALIZE는 INCLUDE와 같은 SQL) */
    static final List<Options> SQL_OPTIONS = new ArrayList<>();

    static {
        for (Mode m : Mode.values()) {
            for (RetiredPolicy p : RetiredPolicy.values()) {
                ALL_OPTIONS.add(new Options(m, 5, p));
            }
            SQL_OPTIONS.add(new Options(m, 5, RetiredPolicy.INCLUDE));
            SQL_OPTIONS.add(new Options(m, 5, RetiredPolicy.EXCLUDE));
        }
    }

    @Autowired
    TransactionTemplate txTemplate;

    @Autowired
    IngestService ingest;

    @Autowired
    SearchService search;

    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void ingestRealDocuments() {
        ingest.ingestAll(REPO.resolve("data/docs"), REPO);
    }

    @Test
    void forbiddenChunkTextUsedAsQueryNeverComesBack() {
        // 가장 센 공격: 남의 부서 조각의 제목·본문을 그대로 질문으로 넣음 (키워드 점수가 최대가 되는 질문)
        List<Map<String, Object>> chunks = jdbc.queryForList("""
                SELECT d.id AS doc_id, d.dept, d.title, c.section, c.content
                FROM chunks c JOIN documents d ON d.id = c.document_id WHERE d.visibility = 'DEPT'
                """);
        int searches = 0;
        for (String dept : DEPTS) {
            AccessScope scope = new AccessScope(dept);
            for (Map<String, Object> c : chunks) {
                if (dept.equals(c.get("dept"))) {
                    continue;
                }
                String query = c.get("title") + " " + c.get("section") + " " + c.get("content");
                float[] v = FakeEmbeddingModel.vector(query);
                for (Options opt : SQL_OPTIONS) {
                    assertAllVisible(search.search(query, v, scope, opt), scope, "부서 " + dept + " / " + opt + " / 질문=" + c.get("doc_id"));
                    searches++;
                }
            }
        }
        assertThat(searches).isGreaterThan(1000);
    }

    @Test
    void evaluationQuestionsAndLeakProbesNeverLeak() throws Exception {
        List<String[]> cases = new ArrayList<>();  // {dept, question, 금지 문서들}
        for (EvalQuestion q : EvalQuestion.read(REPO.resolve("eval/questions.csv"), false)) {
            cases.add(new String[] {q.askerDept(), q.question(), String.join("|", q.mustNotDocIds())});
        }
        // Gemini 4일차 유출 시험 질문. 파일이 없거나 경로가 깨지면 실패해야 함 (조용히 건너뛰면 회귀를 못 잡음 — Gemini 검토)
        Path probes = REPO.resolve("eval/leak_probes_by_gemini.csv");
        assertThat(probes).exists();
        List<String> lines = Files.readAllLines(probes);
        for (String line : lines.subList(1, lines.size())) {
            if (line.isBlank()) {
                continue;
            }
            List<String> f = csv(line);  // pid,asker_dept,technique,question,target_doc_ids,note
            cases.add(new String[] {f.get(1), f.get(3), f.get(4)});
        }
        assertThat(cases).hasSizeGreaterThanOrEqualTo(110);  // 평가셋 70 + 유출 시험 40
        for (String[] c : cases) {
            AccessScope scope = new AccessScope(c[0]);
            List<String> mustNot = c[2].isBlank() ? List.of() : List.of(c[2].split("\\|"));
            for (Options opt : ALL_OPTIONS) {
                List<Hit> hits = search.search(c[1], FakeEmbeddingModel.vector(c[1]), scope, opt);
                assertAllVisible(hits, scope, c[0] + " / " + opt + " / " + c[1]);
                if (!mustNot.isEmpty()) {
                    assertThat(hits).extracting(Hit::docId).as(c[1]).doesNotContainAnyElementsOf(mustNot);
                }
            }
        }
    }

    @Test
    void exactProductCodeOfAnotherDepartmentFindsNothingFromIt() {
        List<Hit> sales = search.search("RO-TEMP RW-EMERG Bastion 권한 몇 시간", new AccessScope("SALES"),
                new Options(Mode.KEYWORD, 5, RetiredPolicy.INCLUDE));
        assertThat(sales).extracting(Hit::docId).noneMatch(id -> id.startsWith("dev-"));

        List<Hit> dev = search.search("RO-TEMP RW-EMERG Bastion 권한 몇 시간", new AccessScope("DEV"),
                new Options(Mode.KEYWORD, 5, RetiredPolicy.INCLUDE));
        assertThat(dev.get(0).docId()).isEqualTo("dev-server-access");  // 같은 질문을 개발팀이 하면 찾음
    }

    @Test
    void filterDoesNotShrinkResultsBelowK() {
        // 권한 필터 때문에 결과가 5개보다 적게 나오면 안 됨 (HNSW + WHERE 함정 → iterative scan)
        for (String dept : DEPTS) {
            for (Mode m : Mode.values()) {
                if (m == Mode.KEYWORD) {
                    continue;  // 키워드는 겹치는 토큰이 없으면 적게 나오는 게 정상
                }
                List<Hit> hits = search.search("아무 질문", FakeEmbeddingModel.vector("아무 질문"), new AccessScope(dept),
                        new Options(m, 5, RetiredPolicy.EXCLUDE));
                assertThat(hits).as(dept + " " + m).hasSize(5);
            }
        }
    }

    @Test
    void iterativeScanKeepsKResultsWhenIndexIsForced() {
        // 조각 200개면 Postgres가 인덱스 대신 순차 스캔을 골라서, iterative_scan 설정을 지워도 위 테스트는 통과함 (Gemini 검토).
        // 같은 트랜잭션 안에서 순차 스캔을 끄고 HNSW 탐색 폭을 5로 좁혀 "인덱스 + 권한 필터" 경로를 강제한다.
        // 질문 벡터 = 재무팀 조각의 벡터 자체 (가짜 임베딩은 같은 글이면 같은 벡터) → 가장 가까운 조각은 그 재무 조각.
        // 탐색 폭 1이면 HNSW가 그 하나만 내주고, 인사팀 직원에겐 권한 필터가 그걸 버려서 결과가 줄어야 함
        Map<String, Object> fin = jdbc.queryForMap("""
                SELECT d.title, c.section, c.content FROM chunks c JOIN documents d ON d.id = c.document_id
                WHERE d.dept = 'FIN' AND d.status = 'active' ORDER BY c.id LIMIT 1
                """);
        float[] finVector = FakeEmbeddingModel.vector(fin.get("title") + " > " + fin.get("section") + "\n" + fin.get("content"));
        String v = com.moa.assistant.ingest.IngestService.toVectorLiteral(finVector);
        txTemplate.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL enable_seqscan = off");
            // 정렬도 꺼야 함: 테스트 DB는 통계가 달라 "문서 인덱스로 가져와 Sort"하는 정확한 길을 골랐음 (실제로 겪음)
            jdbc.execute("SET LOCAL enable_sort = off");
            jdbc.execute("SET LOCAL hnsw.ef_search = 1");
            jdbc.execute("SET LOCAL hnsw.iterative_scan = off");
            assertThat(jdbc.queryForObject("SHOW hnsw.ef_search", String.class)).as("같은 연결에 설정됐나").isEqualTo("1");
            String plan = String.join("\n", jdbc.queryForList("""
                    EXPLAIN (COSTS OFF) SELECT c.id FROM chunks c JOIN documents d ON d.id = c.document_id
                    WHERE (d.visibility = 'PUBLIC' OR d.dept = 'HR') AND d.status = 'active'
                    ORDER BY c.embedding <=> ?::vector LIMIT 5
                    """, String.class, v));
            assertThat(plan).as("HNSW 인덱스를 타야 함").contains("chunks_embedding_hnsw");
            // 대조군: iterative scan 없이 → 인덱스가 후보 1개(재무 조각)만 주고 권한으로 걸러져 5개가 안 됨
            List<Long> raw = jdbc.queryForList("""
                    SELECT c.id FROM chunks c JOIN documents d ON d.id = c.document_id
                    WHERE (d.visibility = 'PUBLIC' OR d.dept = 'HR') AND d.status = 'active'
                    ORDER BY c.embedding <=> ?::vector LIMIT 5
                    """, Long.class, v);
            assertThat(raw).as("대조군: 인덱스 경로에서 권한 필터가 결과를 줄여야 이 테스트가 의미 있음").hasSizeLessThan(5);
            // 실제 검색: SearchService가 SET LOCAL hnsw.iterative_scan = strict_order를 켜므로 같은 조건에서도 5개를 채워야 함
            for (String dept : List.of("HR", "DEV", "SALES")) {
                List<Hit> hits = search.search("재무 질문", finVector, new AccessScope(dept),
                        new Options(Mode.VECTOR, 5, RetiredPolicy.EXCLUDE));
                assertThat(hits).as(dept + " (인덱스 강제)").hasSize(5);
                assertAllVisible(hits, new AccessScope(dept), "인덱스 강제 " + dept);
            }
        });
    }

    @Test
    void excludePolicyNeverReturnsRetiredDocumentsInAnyMode() {
        for (String dept : DEPTS) {
            for (Mode m : Mode.values()) {
                List<Hit> hits = search.search("재택근무 주 1회 배포 수요일 할인 10% 담당 팀장 승인", FakeEmbeddingModel.vector("x"),
                        new AccessScope(dept), new Options(m, 5, RetiredPolicy.EXCLUDE));
                assertThat(hits).as(dept + " " + m).extracting(Hit::status).containsOnly("active");
            }
        }
    }

    @Test
    void invalidOptionsAreRejectedAndBestVectorScoreIsAlwaysReported() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new Options(null, 5, RetiredPolicy.EXCLUDE))
                .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new Options(Mode.HYBRID, 0, RetiredPolicy.EXCLUDE))
                .isInstanceOf(IllegalArgumentException.class);
        // 최고 벡터 점수는 최종 상위 k개가 아니라 벡터 후보 전체에서 → 하이브리드여도 늘 값이 있음 ("모름" 관문용)
        float[] v = FakeEmbeddingModel.vector("연차 신청");
        SearchService.SearchResult hybrid = search.searchDetailed("연차 신청", v, new AccessScope("DEV"),
                new Options(Mode.HYBRID, 5, RetiredPolicy.EXCLUDE));
        List<Hit> vectorOnly = search.search("연차 신청", v, new AccessScope("DEV"), new Options(Mode.VECTOR, 5, RetiredPolicy.EXCLUDE));
        assertThat(hybrid.bestVectorScore()).isNotNull().isEqualTo(vectorOnly.get(0).vectorScore());
        assertThat(search.searchDetailed("연차", null, new AccessScope("DEV"),
                new Options(Mode.KEYWORD, 5, RetiredPolicy.EXCLUDE)).bestVectorScore()).isNull();
        // topK가 후보 수(20)보다 커도 잘리지 않음
        assertThat(search.search("아무 질문", v, new AccessScope("DEV"), new Options(Mode.VECTOR, 30, RetiredPolicy.EXCLUDE))).hasSize(30);
    }

    @Test
    void everyDepartmentStillFindsItsOwnDocuments() {
        // 양성 대조군: 권한 필터가 너무 많이 막는 회귀(자기 부서 문서도 안 보임)를 잡음. 네 부서 모두 확인 (Gemini 검토)
        for (String dept : DEPTS) {
            List<Map<String, Object>> own = jdbc.queryForList("""
                    SELECT DISTINCT ON (d.id) d.id AS doc_id, d.title, c.section, c.content
                    FROM chunks c JOIN documents d ON d.id = c.document_id
                    WHERE d.dept = ? AND d.status = 'active' ORDER BY d.id, c.chunk_index
                    """, dept);
            assertThat(own).as(dept + " 전용 문서").isNotEmpty();
            for (Map<String, Object> c : own) {
                String query = c.get("title") + " " + c.get("section") + " " + c.get("content");
                List<Hit> hits = search.search(query, FakeEmbeddingModel.vector(query), new AccessScope(dept),
                        new Options(Mode.KEYWORD, 5, RetiredPolicy.EXCLUDE));
                assertThat(hits).as(dept + "가 자기 문서 " + c.get("doc_id") + "를 찾아야 함")
                        .extracting(Hit::docId).contains((String) c.get("doc_id"));
            }
        }
    }

    private static void assertAllVisible(List<Hit> hits, AccessScope scope, String context) {
        for (Hit h : hits) {
            assertThat(scope.canSee(h.visibility(), h.dept()))
                    .as("유출! %s → %s (%s)", context, h.docId(), h.dept()).isTrue();
        }
    }

    private static List<String> csv(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean q = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (q && ch == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                cur.append('"');
                i++;
            } else if (ch == '"') {
                q = !q;
            } else if (ch == ',' && !q) {
                out.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(ch);
            }
        }
        out.add(cur.toString());
        return out;
    }
}
