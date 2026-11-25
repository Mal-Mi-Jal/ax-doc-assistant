package com.moa.assistant.answer;

import java.util.List;

/** POST /api/ask 응답 모양 그대로 (docs/api.md 4장). */
public record AskResult(Status status, String answer, List<Citation> citations, Meta meta) {

    public enum Status { ANSWERED, NOT_FOUND, BLOCKED }

    /** n: 답 본문의 [n]과 짝 */
    public record Citation(int n, String docId, String title, String section) {
    }

    /** model: "local" | "haiku" | null(LLM을 안 부름) */
    public record Meta(long latencyMs, boolean cached, String model) {
    }

    /** 평가·로그용 내부 정보 (API 응답에는 안 나감): 왜 이 상태가 됐는지 */
    public record Trace(AskResult result, String reason, Double topScore, String rawAnswer, List<String> retrievedDocIds) {
    }
}
