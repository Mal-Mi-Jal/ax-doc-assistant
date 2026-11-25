package com.moa.assistant.answer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.moa.assistant.answer.AskResult.Citation;
import com.moa.assistant.answer.AskResult.Meta;
import com.moa.assistant.answer.AskResult.Status;
import com.moa.assistant.answer.AskResult.Trace;
import com.moa.assistant.search.AccessScope;
import com.moa.assistant.search.SearchService;
import com.moa.assistant.search.SearchService.Hit;
import com.moa.assistant.search.SearchService.Mode;
import com.moa.assistant.search.SearchService.Options;
import com.moa.assistant.search.SearchService.RetiredPolicy;

/**
 * 질문 → 검색(권한 필터) → "모름" 관문 → LLM → 출처 검사 → ANSWERED / NOT_FOUND / BLOCKED (plan.md 4장 ③~⑤).
 * 결정은 코드가, 문장은 LLM이 (Quiet Consensus·라이브 데모와 같은 원칙).
 */
@Service
public class AnswerService {

    public static final String NOT_FOUND_ANSWER = "볼 수 있는 문서에서 찾지 못했어요. 담당 부서에 문의해 주세요.";
    public static final String BLOCKED_ANSWER = "근거를 확인하지 못했어요. 아래 문서를 직접 확인해 주세요.";

    private final SearchService search;
    private final ChatModel chatModel;
    private final double minScore;
    private final int topK;

    @Autowired
    public AnswerService(SearchService search, ChatModel chatModel,
                         @Value("${app.answer.min-score}") double minScore, @Value("${app.answer.top-k}") int topK) {
        this.search = search;
        this.chatModel = chatModel;
        this.minScore = minScore;
        this.topK = topK;
    }

    public AskResult ask(String question, AccessScope scope) {
        return askWithTrace(question, scope, null).result();
    }

    /** @param queryVector 미리 만든 질문 임베딩 (평가용). null이면 여기서 만든다 */
    public Trace askWithTrace(String question, AccessScope scope, float[] queryVector) {
        long start = System.currentTimeMillis();
        Options opt = new Options(Mode.HYBRID, topK, RetiredPolicy.EXCLUDE);
        SearchService.SearchResult found = queryVector == null
                ? search.searchDetailed(question, scope, opt) : search.searchDetailed(question, queryVector, scope, opt);
        List<Hit> hits = found.hits();
        List<String> retrieved = hits.stream().map(Hit::docId).distinct().toList();
        // 벡터 후보 전체의 최고 점수 (상위 5개가 모두 키워드로만 걸려도 값이 있음 — Gemini 검토)
        Double top = found.bestVectorScore();

        // ④ 모르면 모른다: 검색 점수가 기준보다 낮으면 LLM을 부르지 않음 (비용 0, 지어낼 기회 0)
        if (hits.isEmpty() || top == null || top < minScore) {
            return new Trace(notFound(start, null), "검색 점수 " + fmt(top) + " < 기준 " + minScore, top, null, retrieved);
        }

        String raw = chatModel.call(new Prompt(List.of(
                new SystemMessage(PromptBuilder.SYSTEM), new UserMessage(PromptBuilder.user(question, hits)))))
                .getResult().getOutput().getText();
        raw = raw == null ? "" : raw.strip();

        // [모름], 또는 번호만 붙은 "모름 [1]"처럼 본문이 "모름"뿐인 답 (5일차 평가에서 실제로 나옴)
        String withoutMarkers = raw.replaceAll("\\[\\d+(?:\\s*,\\s*\\d+)*\\]", "").replaceAll("[\\s.]", "");
        if (raw.contains(PromptBuilder.NOT_FOUND_MARK) || withoutMarkers.equals("모름")) {
            return new Trace(notFound(start, "local"), "LLM이 [모름]", top, raw, retrieved);
        }

        List<String> excerpts = hits.stream().map(h -> h.title() + " > " + h.section() + "\n" + h.content()).toList();
        CitationVerifier.Result check = CitationVerifier.verify(raw, excerpts);
        if (!check.ok()) {
            // ⑤ 출처 검사에서 걸림 → 답을 버리고 찾은 문서만 링크로 (볼 수 있는 문서만 들어 있음)
            return new Trace(new AskResult(Status.BLOCKED, BLOCKED_ANSWER, docLinks(hits), meta(start, "local")),
                    "출처 검사: " + check.reason(), top, raw, retrieved);
        }
        List<Citation> citations = new ArrayList<>();
        for (int n : check.cited()) {
            Hit h = hits.get(n - 1);
            citations.add(new Citation(n, h.docId(), h.title(), h.section()));
        }
        citations.sort(java.util.Comparator.comparingInt(Citation::n));
        return new Trace(new AskResult(Status.ANSWERED, check.normalizedAnswer(), citations, meta(start, "local")),
                "ok", top, raw, retrieved);
    }

    private static AskResult notFound(long start, String model) {
        return new AskResult(Status.NOT_FOUND, NOT_FOUND_ANSWER, List.of(), meta(start, model));
    }

    /** BLOCKED일 때 "직접 확인할 문서": 문서마다 가장 위 조각 하나, 번호는 1부터 다시 */
    private static List<Citation> docLinks(List<Hit> hits) {
        Map<String, Hit> firstByDoc = new LinkedHashMap<>();
        hits.forEach(h -> firstByDoc.putIfAbsent(h.docId(), h));
        List<Citation> out = new ArrayList<>();
        int n = 1;
        for (Hit h : firstByDoc.values()) {
            out.add(new Citation(n++, h.docId(), h.title(), h.section()));
        }
        return out;
    }

    private static Meta meta(long start, String model) {
        return new Meta(System.currentTimeMillis() - start, false, model);
    }

    private static String fmt(Double d) {
        return d == null ? "없음" : String.format(java.util.Locale.ROOT, "%.3f", d);
    }
}
