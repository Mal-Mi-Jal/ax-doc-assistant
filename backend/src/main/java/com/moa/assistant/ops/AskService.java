package com.moa.assistant.ops;

import java.util.List;

import org.springframework.stereotype.Service;

import com.moa.assistant.answer.AnswerService;
import com.moa.assistant.answer.AskResult;
import com.moa.assistant.answer.AskResult.Citation;
import com.moa.assistant.answer.AskResult.Meta;
import com.moa.assistant.answer.AskResult.Trace;
import com.moa.assistant.auth.UserAccount;
import com.moa.assistant.search.AccessScope;

/**
 * POST /api/ask의 흐름: 사용량 제한 → 캐시(권한 범위 키) → 답변(검색·LLM·출처 검사) → 캐시 저장 → 질문 로그.
 * 부서(권한 범위)는 호출하는 쪽이 DB에서 읽은 UserAccount로 준다 (토큰 값이 아님).
 */
@Service
public class AskService {

    private final RateLimiter rateLimiter;
    private final AnswerCache cache;
    private final AnswerService answers;
    private final QuestionLogRepository logs;

    public AskService(RateLimiter rateLimiter, AnswerCache cache, AnswerService answers, QuestionLogRepository logs) {
        this.rateLimiter = rateLimiter;
        this.cache = cache;
        this.answers = answers;
        this.logs = logs;
    }

    public AskResult ask(UserAccount user, String question) {
        rateLimiter.checkAsk(user.employeeId());  // 캐시 적중도 한 번으로 셈 (서버를 두드리는 횟수 자체를 제한)
        AccessScope scope = new AccessScope(user.dept());
        long start = System.currentTimeMillis();

        String key = cache.keyFor(scope, question);  // 조회·저장이 같은 키 (생성 중 버전이 올라도 새 버전 키를 오염시키지 않음)
        var hit = cache.get(key);
        if (hit.isPresent()) {
            AskResult r = hit.get();
            AskResult served = new AskResult(r.status(), r.answer(), r.citations(),
                    new Meta(System.currentTimeMillis() - start, true, r.meta().model()));
            logs.save(entry(user, question, served, null, "캐시 적중", List.of()));
            return served;
        }

        Trace t = answers.askWithTrace(question, scope, null);
        cache.put(key, t.result());
        logs.save(entry(user, question, t.result(), t.topScore(), t.reason(), t.retrievedDocIds()));
        return t.result();
    }

    private static QuestionLogRepository.Entry entry(UserAccount u, String q, AskResult r, Double top, String reason,
                                                     List<String> retrieved) {
        return new QuestionLogRepository.Entry(u.employeeId(), u.dept(), q, r.status().name(), r.meta().cached(),
                r.meta().model(), r.meta().latencyMs(), top, reason,
                r.citations().stream().map(Citation::docId).distinct().toList(), retrieved);
    }
}
