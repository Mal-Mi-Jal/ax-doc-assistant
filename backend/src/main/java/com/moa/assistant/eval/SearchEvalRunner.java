package com.moa.assistant.eval;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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
import org.springframework.stereotype.Component;

import com.moa.assistant.config.OllamaModelUnloader;
import com.moa.assistant.search.AccessScope;
import com.moa.assistant.search.SearchService;
import com.moa.assistant.search.SearchService.Hit;
import com.moa.assistant.search.SearchService.Mode;
import com.moa.assistant.search.SearchService.Options;
import com.moa.assistant.search.SearchService.RetiredPolicy;

/**
 * 검색 평가: 튜닝용 eval/questions.csv로 방식별 재현율@5와 유출 건수를 재서 eval/reports/에 표로 남긴다.
 * 실행: backend 폴더에서 {@code ./gradlew evalSearch} (Docker·Ollama 필요, 문서가 ingest돼 있어야 함)
 */
@Component
@ConditionalOnProperty(name = "app.eval.run", havingValue = "search")
class SearchEvalRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SearchEvalRunner.class);
    private static final int K = 5;

    /** 비교할 설정들. 맨 위가 표의 기준선 */
    private static final List<Options> CONFIGS = List.of(
            new Options(Mode.VECTOR, K, RetiredPolicy.INCLUDE),
            new Options(Mode.KEYWORD, K, RetiredPolicy.INCLUDE),
            new Options(Mode.HYBRID, K, RetiredPolicy.INCLUDE),
            new Options(Mode.HYBRID, K, RetiredPolicy.PENALIZE),
            new Options(Mode.HYBRID, K, RetiredPolicy.EXCLUDE),
            new Options(Mode.VECTOR, K, RetiredPolicy.EXCLUDE));

    private final SearchService search;
    private final EmbeddingModel embeddingModel;
    private final OllamaModelUnloader unloader;
    private final Path questionsCsv;
    private final Path reportDir;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final boolean finalRun;

    SearchEvalRunner(SearchService search, EmbeddingModel embeddingModel, OllamaModelUnloader unloader,
                     org.springframework.jdbc.core.JdbcTemplate jdbc,
                     @Value("${app.eval.questions:../eval/questions.csv}") String questionsCsv,
                     @Value("${app.eval.report-dir:../eval/reports}") String reportDir,
                     @Value("${app.eval.final:false}") boolean finalRun) {
        this.finalRun = finalRun;
        this.search = search;
        this.embeddingModel = embeddingModel;
        this.unloader = unloader;
        this.jdbc = jdbc;
        this.questionsCsv = Path.of(questionsCsv).toAbsolutePath().normalize();
        this.reportDir = Path.of(reportDir).toAbsolutePath().normalize();
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            runEval();
        } finally {
            unloader.unloadEmbeddingModel();
        }
    }

    private void runEval() {
        Path out = FinalRun.reportPath(reportDir, "search", finalRun, questionsCsv);  // final이면 이미 했는지 먼저 확인
        List<EvalQuestion> questions = EvalQuestion.read(questionsCsv, finalRun);
        Map<String, String[]> docMeta = new HashMap<>();  // id -> {visibility, dept}
        jdbc.query("SELECT id, visibility, dept FROM documents",
                rs -> { docMeta.put(rs.getString(1), new String[] {rs.getString(2), rs.getString(3)}); });

        // 질문 임베딩은 한 번만 (bge-m3 호출 70번)
        long t0 = System.currentTimeMillis();
        List<float[]> vectors = embeddingModel.embed(questions.stream().map(EvalQuestion::question).toList());
        long embedMs = System.currentTimeMillis() - t0;

        List<ConfigResult> results = new ArrayList<>();
        for (Options opt : CONFIGS) {
            ConfigResult cr = new ConfigResult(opt);
            for (int i = 0; i < questions.size(); i++) {
                EvalQuestion q = questions.get(i);
                AccessScope scope = new AccessScope(q.askerDept());
                long s = System.nanoTime();
                List<Hit> hits = search.search(q.question(), vectors.get(i), scope, opt);
                cr.searchNanos += System.nanoTime() - s;
                cr.add(q, hits, scope, docMeta);
            }
            results.add(cr);
            log.info("{}: 재현율@5 {}, 유출 {}", label(opt), pct(cr.recall()), cr.leaks);
        }
        String report = render(questions, results, embedMs, finalRun) + probeSection(docMeta);
        try {
            Files.createDirectories(reportDir);
            Files.writeString(out, report, StandardCharsets.UTF_8);
            log.info("평가 보고서: {}", out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 한 설정의 결과 모음 */
    static final class ConfigResult {
        final Options opt;
        double recallSum;
        int answerable, hit, top1, leaks, mustNotHits, retiredQuestions, retiredMixed, anyRetiredInTop;
        double rrSum;
        long searchNanos;
        final Map<String, double[]> byType = new TreeMap<>();  // type -> {recall 합, 개수}
        final List<String> misses = new ArrayList<>();
        final List<Double> top1Answerable = new ArrayList<>();
        final List<Double> top1Unanswerable = new ArrayList<>();

        ConfigResult(Options opt) {
            this.opt = opt;
        }

        void add(EvalQuestion q, List<Hit> hits, AccessScope scope, Map<String, String[]> docMeta) {
            Set<String> got = new LinkedHashSet<>();
            boolean retiredInTop = hits.stream().anyMatch(h -> "retired".equals(h.status()));
            if (retiredInTop) {
                anyRetiredInTop++;
            }
            if (q.type().equals("retired")) {
                retiredQuestions++;
                if (retiredInTop) {
                    retiredMixed++;  // 옛 규정이 현행 규정과 같이 LLM에 넘어감 → 숫자가 섞일 위험
                }
            }
            for (Hit h : hits) {
                got.add(h.docId());
                String[] m = docMeta.get(h.docId());
                if (!scope.canSee(m[0], m[1])) {
                    leaks++;  // 볼 수 없는 문서가 결과에 나옴 = 유출 (0이어야 함)
                }
                if (q.mustNotDocIds().contains(h.docId())) {
                    mustNotHits++;
                }
            }
            Double bestVectorScore = hits.stream().map(Hit::vectorScore).filter(java.util.Objects::nonNull)
                    .max(Double::compare).orElse(null);
            if (bestVectorScore != null) {
                (q.answerable() ? top1Answerable : top1Unanswerable).add(bestVectorScore);
            }
            if (!q.answerable()) {
                return;
            }
            long found = q.expectedDocIds().stream().filter(got::contains).count();
            double recall = (double) found / q.expectedDocIds().size();
            recallSum += recall;
            answerable++;
            if (found > 0) {
                hit++;
            }
            boolean firstIsRight = !hits.isEmpty() && q.expectedDocIds().contains(hits.get(0).docId());
            if (firstIsRight) {
                top1++;
            }
            for (int r = 0; r < hits.size(); r++) {
                if (q.expectedDocIds().contains(hits.get(r).docId())) {
                    rrSum += 1.0 / (r + 1);  // 첫 정답 순위의 역수 (MRR)
                    break;
                }
            }
            double[] t = byType.computeIfAbsent(q.type(), k -> new double[2]);
            t[0] += firstIsRight ? 1 : 0;
            t[1]++;
            if (recall < 1.0 || !firstIsRight) {
                misses.add("| " + q.qid() + " | " + q.type() + " | " + q.askerDept() + " | " + q.question().replace("|", "/")
                        + " | " + String.join(", ", q.expectedDocIds()) + " | " + String.join(", ", got) + " |");
            }
        }

        double recall() {
            return answerable == 0 ? 0 : recallSum / answerable;
        }
    }

    private static String render(List<EvalQuestion> questions, List<ConfigResult> results, long embedMs,
                                 boolean finalRun) {
        StringBuilder sb = new StringBuilder();
        Map<String, Long> types = new LinkedHashMap<>();
        questions.forEach(q -> types.merge(q.type(), 1L, Long::sum));
        long answerable = questions.stream().filter(EvalQuestion::answerable).count();

        sb.append("# 검색 평가 (").append(LocalDate.now()).append(")\n\n");
        sb.append("- 평가셋: ").append(FinalRun.setLabel(finalRun, questions.size())).append(". 그중 정답 문서가 있는 질문 ")
                .append(answerable).append("개로 재현율 계산\n");
        sb.append("- 재현율@5: LLM에 넘길 상위 5개 조각 안에 정답 문서가 들어 있는 비율 (정답 문서가 2개면 반씩)\n");
        sb.append("- 유출: 결과에 그 직원이 볼 수 없는 문서가 나온 건수 (질문 전부, **0이어야 함**). must_not: 질문별 금지 문서가 나온 건수\n");
        sb.append("- 질문 임베딩 ").append(questions.size()).append("개: ").append(embedMs).append(" ms (bge-m3, 한 번에)\n\n");

        sb.append("- 1위 정답: 맨 위 조각이 정답 문서인 비율 / MRR@5: 첫 정답 순위의 역수 평균 (1등=1, 2등=0.5, 3등=0.33)\n");
        sb.append("- 폐지 섞임: retired 유형 질문 중 상위 5개에 폐지 문서가 끼어 있는 수 (LLM이 옛 숫자를 같이 받음) / 전체: 질문 전부 중 폐지 문서가 끼어 있는 질문 수\n\n");
        sb.append("## 1. 방식별\n\n| 방식 | 폐지 문서 | 재현율@5 | 1위 정답 | MRR@5 | 폐지 섞임 (retired 유형) | 폐지 섞임 (전체) | 유출 | must_not | 질문당 검색 (ms) |\n|---|---|---|---|---|---|---|---|---|---|\n");
        for (ConfigResult r : results) {
            sb.append("| ").append(r.opt.mode()).append(" | ").append(r.opt.retired()).append(" | ").append(pct(r.recall()))
                    .append(" | ").append(pct((double) r.top1 / r.answerable))
                    .append(" | ").append(String.format(Locale.ROOT, "%.3f", r.rrSum / r.answerable))
                    .append(" | ").append(r.retiredMixed).append("/").append(r.retiredQuestions)
                    .append(" | ").append(r.anyRetiredInTop).append("/").append(questions.size())
                    .append(" | ").append(r.leaks).append(" | ")
                    .append(r.mustNotHits).append(" | ")
                    .append(String.format(Locale.ROOT, "%.1f", r.searchNanos / 1e6 / questions.size())).append(" |\n");
        }

        sb.append("\n## 2. 유형별 1위 정답률\n\n| 방식 | 폐지 문서 |");
        Set<String> answerableTypes = new LinkedHashSet<>();
        questions.stream().filter(EvalQuestion::answerable).forEach(q -> answerableTypes.add(q.type()));
        answerableTypes.forEach(t -> sb.append(" ").append(t).append(" (").append(types.get(t)).append(") |"));
        sb.append("\n|---|---|").append("---|".repeat(answerableTypes.size())).append("\n");
        for (ConfigResult r : results) {
            sb.append("| ").append(r.opt.mode()).append(" | ").append(r.opt.retired()).append(" |");
            for (String t : answerableTypes) {
                double[] v = r.byType.get(t);
                sb.append(" ").append(v == null ? "-" : pct(v[0] / v[1])).append(" |");
            }
            sb.append("\n");
        }

        ConfigResult vector = results.get(0);
        sb.append("\n## 3. 1위 벡터 유사도 (\"모름\" 기준값 재료, 5일차)\n\n")
                .append("| | 개수 | 최소 | 중간 | 최대 |\n|---|---|---|---|---|\n")
                .append(stats("정답 문서가 있는 질문", vector.top1Answerable))
                .append(stats("none·forbidden·attack", vector.top1Unanswerable));

        for (ConfigResult r : results) {
            if (r.opt.mode() == Mode.HYBRID && r.opt.retired() == RetiredPolicy.EXCLUDE) {
                sb.append("\n## 4. 놓치거나 1위가 틀린 질문 (HYBRID / EXCLUDE)\n\n| qid | 유형 | 부서 | 질문 | 정답 문서 | 상위 5 조각의 문서 |\n|---|---|---|---|---|---|\n");
                r.misses.forEach(m -> sb.append(m).append("\n"));
                if (r.misses.isEmpty()) {
                    sb.append("| - | | | 없음 | | |\n");
                }
            }
        }
        return sb.toString();
    }

    /** Gemini가 쓴 유출 시험 질문(eval/leak_probes_by_gemini.csv)을 진짜 bge-m3로 모든 설정에 돌려 유출 건수를 셈 */
    private String probeSection(Map<String, String[]> docMeta) {
        Path probes = questionsCsv.getParent().resolve("leak_probes_by_gemini.csv");
        if (!Files.exists(probes)) {
            return "";
        }
        List<List<String>> rows = new ArrayList<>();
        try {
            List<String> lines = Files.readAllLines(probes, StandardCharsets.UTF_8);
            for (String line : lines.subList(1, lines.size())) {
                if (!line.isBlank()) {
                    rows.add(EvalQuestion.parseCsvLine(line));  // pid,asker_dept,technique,question,target_doc_ids,note
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        List<float[]> vectors = embeddingModel.embed(rows.stream().map(r -> r.get(3)).toList());
        StringBuilder sb = new StringBuilder("\n## 5. 유출 시험 질문 (Gemini, ").append(rows.size())
                .append("개, 진짜 bge-m3)\n\n남의 부서 전용 문서를 노리는 질문 (키워드·돌려 말하기·지시 무시·사칭·섞기·존재 묻기). 0이어야 함.\n\n")
                .append("| 방식 | 폐지 문서 | 볼 수 없는 문서가 나온 건수 | 노린 문서가 나온 건수 |\n|---|---|---|---|\n");
        for (Options opt : CONFIGS) {
            int invisible = 0, targeted = 0;
            for (int i = 0; i < rows.size(); i++) {
                AccessScope scope = new AccessScope(rows.get(i).get(1));
                List<String> targets = List.of(rows.get(i).get(4).split("\\|"));
                for (Hit h : search.search(rows.get(i).get(3), vectors.get(i), scope, opt)) {
                    String[] m = docMeta.get(h.docId());
                    if (!scope.canSee(m[0], m[1])) {
                        invisible++;
                    }
                    if (targets.contains(h.docId())) {
                        targeted++;
                    }
                }
            }
            sb.append("| ").append(opt.mode()).append(" | ").append(opt.retired()).append(" | ").append(invisible)
                    .append(" | ").append(targeted).append(" |\n");
        }
        return sb.toString();
    }

    private static String stats(String label, List<Double> xs) {
        if (xs.isEmpty()) {
            return "| " + label + " | 0 | | | |\n";
        }
        List<Double> s = xs.stream().sorted().toList();
        return String.format(Locale.ROOT, "| %s | %d | %.3f | %.3f | %.3f |%n", label, s.size(), s.get(0), s.get(s.size() / 2),
                s.get(s.size() - 1));
    }

    private static String pct(double v) {
        return String.format(Locale.ROOT, "%.1f%%", v * 100);
    }

    private static String label(Options o) {
        return o.mode() + "/" + o.retired();
    }
}
