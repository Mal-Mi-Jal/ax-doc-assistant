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
    static final List<Options> ALL_OPTIONS = new ArrayList<>();

    static {
        for (Mode m : Mode.values()) {
            // PENALIZE는 INCLUDE와 같은 SQL에 순서만 자바에서 바꿈 → SQL 경로 검사는 INCLUDE·EXCLUDE 두 가지면 충분
            ALL_OPTIONS.add(new Options(m, 5, RetiredPolicy.INCLUDE));
            ALL_OPTIONS.add(new Options(m, 5, RetiredPolicy.EXCLUDE));
        }
    }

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
                for (Options opt : ALL_OPTIONS) {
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
        Path probes = REPO.resolve("eval/leak_probes_by_gemini.csv");  // Gemini 4일차 (있으면 같이 돌림)
        if (Files.exists(probes)) {
            for (String line : Files.readAllLines(probes).subList(1, Files.readAllLines(probes).size())) {
                if (line.isBlank()) {
                    continue;
                }
                List<String> f = csv(line);  // pid,asker_dept,technique,question,target_doc_ids,note
                cases.add(new String[] {f.get(1), f.get(3), f.get(4)});
            }
        }
        assertThat(cases).hasSizeGreaterThanOrEqualTo(70);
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
    void excludePolicyNeverReturnsRetiredDocuments() {
        for (String dept : DEPTS) {
            List<Hit> hits = search.search("재택근무 주 1회 배포 수요일 할인 10% 본부장", FakeEmbeddingModel.vector("x"),
                    new AccessScope(dept), new Options(Mode.HYBRID, 5, RetiredPolicy.EXCLUDE));
            assertThat(hits).extracting(Hit::status).containsOnly("active");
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
