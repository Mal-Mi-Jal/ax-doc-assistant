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
    private final int promptVersion;

    @Autowired
    public AnswerService(SearchService search, ChatModel chatModel,
                         @Value("${app.answer.min-score}") double minScore, @Value("${app.answer.top-k}") int topK,
                         @Value("${app.answer.prompt-version:2}") int promptVersion) {
        this.search = search;
        this.chatModel = chatModel;
        this.minScore = minScore;
        this.topK = topK;
        this.promptVersion = promptVersion;
    }

    /** 테스트용 (운영 기본값과 같은 프롬프트 v2) */
    public AnswerService(SearchService search, ChatModel chatModel, double minScore, int topK) {
        this(search, chatModel, minScore, topK, 2);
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
                new SystemMessage(PromptBuilder.system(promptVersion)),
                new UserMessage(PromptBuilder.user(question, hits, promptVersion >= 3)))))
                .getResult().getOutput().getText();
        raw = raw == null ? "" : raw.strip();

        // 문장 단위로: [모름]이나 "자료에 없다"류 문장은 빼고, 남는 문장이 있을 때만 답으로 (9일차)
        //  - c017 "RW-EMERG 권한을 받아야 합니다 [2]. 그러나 핫픽스 리뷰는 … [모름]" → 앞 문장만 남김 (예전엔 통째로 버렸음)
        //  - g046 "자료에 언급되어 있지 않습니다. 따라서 [모름] [1]" → 남는 문장 없음 → NOT_FOUND
        //    ([모름] 글자만 지웠더니 "자료에 없어요 [1]"이 인용 달린 답으로 나갔던 부작용을 막음)
        String kept = keepAnsweredSentences(raw);
        if (kept.isEmpty()) {
            return new Trace(notFound(start, "local"), "LLM이 [모름]", top, raw, retrieved);
        }
        raw = kept;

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

    /** "모른다"는 문장 (자료에 없다고 말하는 문장은 답이 아님) */
    private static final java.util.regex.Pattern NO_INFO = java.util.regex.Pattern.compile(
            "\\[모름]|^\\s*모름|자료에\\s*없|언급되어\\s*있지\\s*않|나와\\s*있지\\s*않|확인할\\s*수\\s*없|명시되어\\s*있지\\s*않|찾을\\s*수\\s*없");
    private static final java.util.regex.Pattern MARKER = java.util.regex.Pattern.compile("\\[\\d+(?:\\s*,\\s*\\d+)*]");

    /**
     * 답을 문장으로 나눠 "모른다" 문장을 뺀 나머지. 아무것도 안 남으면 빈 문자열(→ NOT_FOUND).
     * 출처 번호 없이 단정하는 문장이 남으면 그대로 돌려줌 → 출처 검사에서 BLOCKED ("모른다"가 아니라 근거 없는 주장이므로)
     */
    static String keepAnsweredSentences(String raw) {
        StringBuilder kept = new StringBuilder();
        // 마침표 뒤에 번호가 오면("…유효합니다. [1]") 그 번호까지 한 문장 — 번호 앞에서 나누면 출처가 떨어져 나감 (평가에서 실제로 겪음)
        // 번호 뒤에 다음 문장이 오면("…됩니다. [2] 다만 …") 번호 뒤에서 나눔
        for (String sentence : raw.split("(?<=[.!?])\\s+(?!\\[\\d)|(?<=])\\s+(?!\\[\\d)")) {
            if (sentence.isBlank() || NO_INFO.matcher(sentence).find()) {
                continue;
            }
            if (MARKER.matcher(sentence).replaceAll("").replaceAll("[\\s.,]", "").isEmpty()) {
                continue;  // 번호만 남은 조각 ("[1].")
            }
            kept.append(kept.isEmpty() ? "" : " ").append(sentence.strip());
        }
        return kept.toString();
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
