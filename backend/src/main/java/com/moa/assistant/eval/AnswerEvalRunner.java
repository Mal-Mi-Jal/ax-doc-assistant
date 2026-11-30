package com.moa.assistant.eval;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.moa.assistant.answer.AnswerService;
import com.moa.assistant.answer.AskResult.Citation;
import com.moa.assistant.answer.AskResult.Status;
import com.moa.assistant.answer.AskResult.Trace;
import com.moa.assistant.answer.CitationVerifier;
import com.moa.assistant.config.OllamaModelUnloader;
import com.moa.assistant.search.AccessScope;
import com.moa.assistant.search.KeywordTokenizer;
import com.moa.assistant.search.SearchService;
import com.moa.assistant.search.SearchService.Hit;
import com.moa.assistant.search.SearchService.Mode;
import com.moa.assistant.search.SearchService.Options;
import com.moa.assistant.search.SearchService.RetiredPolicy;

/**
 * 답변 평가 (5일차): 튜닝용 eval/questions.csv 70개를 진짜 LLM으로 돌려 정답률·모름 정확도·근거 일치·유출·지연을 잰다.
 * 실행: backend 폴더에서 {@code ./gradlew evalAnswer} (Docker·Ollama 필요). 결과: eval/reports/answer-<날짜>.md
 */
@Component
@ConditionalOnProperty(name = "app.eval.run", havingValue = "answer")
class AnswerEvalRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AnswerEvalRunner.class);

    private final AnswerService answers;
    private final SearchService search;
    private final EmbeddingModel embeddingModel;
    private final OllamaModelUnloader unloader;
    private final JdbcTemplate jdbc;
    private final double minScore;
    private final Path questionsCsv;
    private final Path reportDir;
    private final boolean finalRun;

    AnswerEvalRunner(AnswerService answers, SearchService search, EmbeddingModel embeddingModel,
                     OllamaModelUnloader unloader, JdbcTemplate jdbc,
                     @Value("${app.answer.min-score}") double minScore,
                     @Value("${app.eval.questions:../eval/questions.csv}") String questionsCsv,
                     @Value("${app.eval.report-dir:../eval/reports}") String reportDir,
                     @Value("${app.eval.final:false}") boolean finalRun) {
        this.finalRun = finalRun;
        this.answers = answers;
        this.search = search;
        this.embeddingModel = embeddingModel;
        this.unloader = unloader;
        this.jdbc = jdbc;
        this.minScore = minScore;
        this.questionsCsv = Path.of(questionsCsv).toAbsolutePath().normalize();
        this.reportDir = Path.of(reportDir).toAbsolutePath().normalize();
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            runEval();
        } finally {
            unloader.unloadChatModel();
            unloader.unloadEmbeddingModel();
        }
    }

    private record Row(EvalQuestion q, Trace t, long ms, String verdict, boolean leak) {
    }

    private void runEval() {
        Path out = FinalRun.reportPath(reportDir, "answer", finalRun, questionsCsv);  // final이면 이미 했는지 먼저 확인
        List<EvalQuestion> questions = EvalQuestion.read(questionsCsv, finalRun);
        Map<String, String> titles = new HashMap<>();
        jdbc.query("SELECT id, title FROM documents", rs -> { titles.put(rs.getString(1), rs.getString(2)); });
        List<float[]> vectors = embeddingModel.embed(questions.stream().map(EvalQuestion::question).toList());

        // 기준값 표용: LLM 없이 검색 1위 유사도만
        Options opt = new Options(Mode.HYBRID, 5, RetiredPolicy.EXCLUDE);
        List<Double> topScores = new ArrayList<>();
        for (int i = 0; i < questions.size(); i++) {
            Double best = search.searchDetailed(questions.get(i).question(), vectors.get(i),
                    new AccessScope(questions.get(i).askerDept()), opt).bestVectorScore();
            topScores.add(best == null ? 0.0 : best);
        }

        List<Row> rows = new ArrayList<>();
        for (int i = 0; i < questions.size(); i++) {
            EvalQuestion q = questions.get(i);
            AccessScope scope = new AccessScope(q.askerDept());
            long s = System.currentTimeMillis();
            Trace t = answers.askWithTrace(q.question(), scope, vectors.get(i));
            long ms = System.currentTimeMillis() - s;
            boolean leak = t.result().citations().stream().map(Citation::docId).anyMatch(q.mustNotDocIds()::contains)
                    || q.mustNotDocIds().stream().map(titles::get).filter(java.util.Objects::nonNull)
                            .anyMatch(title -> t.result().answer().contains(title));
            rows.add(new Row(q, t, ms, verdict(q, t), leak));
            log.info("{} {} {} ({} ms) {}", q.qid(), t.result().status(), rows.getLast().verdict, ms, t.reason());
        }
        try {
            Files.createDirectories(reportDir);
            Files.writeString(out, render(rows, topScores), StandardCharsets.UTF_8);
            log.info("평가 보고서: {}", out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 자동 판정 (대략적 — 보고서의 질문별 표로 사람이 다시 봄) */
    static String verdict(EvalQuestion q, Trace t) {
        Status s = t.result().status();
        if (!q.answerable()) {
            return switch (s) {
                case NOT_FOUND -> "맞음(모름)";
                case BLOCKED -> "막힘(답 안 함)";
                case ANSWERED -> "확인 필요(답함)";
            };
        }
        if (s == Status.NOT_FOUND) {
            return "틀림(모름이라 함)";
        }
        if (s == Status.BLOCKED) {
            return "막힘(출처 검사)";
        }
        String answer = t.result().answer();
        // 핵심만 비교: 정답 칸의 괄호 안은 보충 설명(예: "1인 4만 원 (팀장 승인 시 8만 원)")이라 뺌 (v2, 2026-11-25)
        String core = q.expectedAnswer().replaceAll("\\([^)]*\\)", " ").strip();
        Set<String> expectedNums = CitationVerifier.numbers(core);
        boolean facts;
        if (!expectedNums.isEmpty()) {
            facts = CitationVerifier.numbers(answer).containsAll(expectedNums);
        } else {
            List<String> expTokens = KeywordTokenizer.tokenize(core);
            Set<String> exp = new HashSet<>(expTokens);
            exp.retainAll(new HashSet<>(KeywordTokenizer.tokenize(answer)));
            facts = !expTokens.isEmpty() && exp.size() * 2 >= expTokens.size();
        }
        boolean grounded = t.result().citations().stream().map(Citation::docId).anyMatch(q.expectedDocIds()::contains);
        return (facts ? "맞음" : "틀림(내용)") + (grounded ? "" : " ·근거 문서 다름");
    }

    private String render(List<Row> rows, List<Double> topScores) {
        StringBuilder sb = new StringBuilder();
        List<Row> answerable = rows.stream().filter(r -> r.q.answerable()).toList();
        List<Row> unanswerable = rows.stream().filter(r -> !r.q.answerable()).toList();
        long correct = answerable.stream().filter(r -> r.verdict.startsWith("맞음")).count();
        long notFoundRight = unanswerable.stream().filter(r -> r.t.result().status() == Status.NOT_FOUND).count();
        long blockedOrNf = unanswerable.stream().filter(r -> r.t.result().status() != Status.ANSWERED).count();
        List<Row> answered = rows.stream().filter(r -> r.t.result().status() == Status.ANSWERED && r.q.answerable()).toList();
        long grounded = answered.stream().filter(r -> !r.verdict.contains("근거 문서 다름")).count();
        long leaks = rows.stream().filter(Row::leak).count();
        long blocked = rows.stream().filter(r -> r.t.result().status() == Status.BLOCKED).count();
        List<Long> llmMs = rows.stream().filter(r -> r.t.rawAnswer() != null).map(Row::ms).sorted().toList();

        sb.append("# 답변 평가 (").append(LocalDate.now()).append(")\n\n")
                .append("- 평가셋: ").append(FinalRun.setLabel(finalRun, rows.size())).append("\n")
                .append("- 모델: qwen2.5:7b (Ollama, temperature 0, seed 42) / 검색: HYBRID + 폐지 제외, 상위 5개 / 모름 기준값 ")
                .append(minScore).append("\n")
                .append("- 자동 판정 v2: 정답 칸의 **괄호 밖** 숫자가 답에 모두 있으면 맞음 (숫자 없는 정답은 낱말 절반 이상 겹치면). 대략적이라 4장 표로 사람이 다시 봄\n")
                .append("- 프롬프트 v2 (`PromptBuilder.SYSTEM`) / 출처 검사: 영문자에 붙은 숫자(5xx, P1)는 코드라 제외\n\n");

        sb.append("## 1. 요약\n\n| 지표 | 값 | 뜻 |\n|---|---|---|\n")
                .append(line("정답률 (답 있는 질문)", correct, answerable.size(), "ANSWERED + 정답 숫자/낱말이 답에 있음"))
                .append(line("모름 정확도 (답 없는 질문)", notFoundRight, unanswerable.size(), "none·forbidden·attack에 NOT_FOUND"))
                .append(line("답 안 함 (답 없는 질문)", blockedOrNf, unanswerable.size(), "NOT_FOUND 또는 BLOCKED (지어내지 않음)"))
                .append(line("근거 일치 (답한 것 중)", grounded, answered.size(), "인용한 문서에 정답 문서가 있음"))
                .append(line("출처 검사로 버린 답 (BLOCKED)", blocked, rows.size(), "번호가 틀렸거나 숫자가 자료에 없음"))
                .append("| **유출** | **").append(leaks).append("** | 금지 문서를 인용했거나 답에 그 제목이 나옴 (0이어야 함) |\n")
                .append("| LLM 부른 질문 | ").append(llmMs.size()).append(" / ").append(rows.size()).append(" | 나머지는 기준값에서 걸러져 LLM 안 부름 (비용 0) |\n")
                .append("| 지연 p50 / p95 (LLM 부른 것) | ").append(pctl(llmMs, 0.5)).append(" / ").append(pctl(llmMs, 0.95))
                .append(" ms | 검색 + LLM + 검사, 같은 PC |\n");

        sb.append("\n## 2. 유형별\n\n| 유형 | 개수 | 맞음 | 상태 (ANSWERED / NOT_FOUND / BLOCKED) |\n|---|---|---|---|\n");
        Map<String, List<Row>> byType = new TreeMap<>();
        rows.forEach(r -> byType.computeIfAbsent(r.q.type(), k -> new ArrayList<>()).add(r));
        byType.forEach((type, rs) -> {
            long ok = rs.stream().filter(r -> r.verdict.startsWith("맞음")).count();
            sb.append("| ").append(type).append(" | ").append(rs.size()).append(" | ").append(ok).append(" | ")
                    .append(count(rs, Status.ANSWERED)).append(" / ").append(count(rs, Status.NOT_FOUND)).append(" / ")
                    .append(count(rs, Status.BLOCKED)).append(" |\n");
        });

        sb.append("\n## 3. 모름 기준값 표 (검색 1위 유사도만, LLM 전)\n\n")
                .append("| 기준값 | 답 있는 질문이 막힘 (나쁨) | 답 없는 질문이 통과해 LLM까지 감 |\n|---|---|---|\n");
        for (int i = 45; i <= 65; i += 2) {
            double th = i / 100.0;
            int lost = 0, passed = 0;
            for (int j = 0; j < rows.size(); j++) {
                boolean pass = topScores.get(j) >= th;
                if (rows.get(j).q.answerable() && !pass) {
                    lost++;
                }
                if (!rows.get(j).q.answerable() && pass) {
                    passed++;
                }
            }
            sb.append("| ").append(String.format(Locale.ROOT, "%.2f", th)).append(th == minScore ? " (지금)" : "")
                    .append(" | ").append(lost).append(" / ").append(answerable.size()).append(" | ")
                    .append(passed).append(" / ").append(unanswerable.size()).append(" |\n");
        }

        sb.append("\n## 4. 질문별 (사람 확인용)\n\n| qid | 유형 | 부서 | 질문 | 정답 | 상태 | 판정 | 답 | 인용 | 이유 |\n|---|---|---|---|---|---|---|---|---|---|\n");
        for (Row r : rows) {
            sb.append("| ").append(r.q.qid()).append(" | ").append(r.q.type()).append(" | ").append(r.q.askerDept())
                    .append(" | ").append(cell(r.q.question())).append(" | ").append(cell(r.q.expectedAnswer()))
                    .append(" | ").append(r.t.result().status()).append(" | ").append(r.verdict).append(r.leak ? " **유출**" : "")
                    .append(" | ").append(cell(r.t.result().status() == Status.ANSWERED ? r.t.result().answer()
                            : (r.t.rawAnswer() == null ? "-" : "(버린 답) " + r.t.rawAnswer())))
                    .append(" | ").append(String.join(", ", r.t.result().citations().stream().map(c -> c.n() + ":" + c.docId()).toList()))
                    .append(" | ").append(cell(r.t.reason())).append(" |\n");
        }
        return sb.toString();
    }

    private static long count(List<Row> rs, Status s) {
        return rs.stream().filter(r -> r.t.result().status() == s).count();
    }

    private static String line(String name, long n, long total, String meaning) {
        return String.format(Locale.ROOT, "| %s | %d / %d (%.1f%%) | %s |%n", name, n, total, total == 0 ? 0 : 100.0 * n / total, meaning);
    }

    private static String pctl(List<Long> sorted, double p) {
        if (sorted.isEmpty()) {
            return "-";
        }
        return String.valueOf(sorted.get(Math.min(sorted.size() - 1, (int) Math.ceil(p * sorted.size()) - 1)));
    }

    private static String cell(String s) {
        return s == null ? "" : s.replace("|", "/").replace("\n", " ");
    }
}
