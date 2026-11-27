package com.moa.assistant.ops;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.moa.assistant.search.KeywordTokenizer;

/** question_logs 쓰기. 로그 저장이 실패해도 답은 나가야 하므로 예외를 삼키고 경고만 남긴다. */
@Repository
public class QuestionLogRepository {

    private static final Logger log = LoggerFactory.getLogger(QuestionLogRepository.class);

    public record Entry(String employeeId, String dept, String question, String status, boolean cached, String model,
                        long latencyMs, Double topScore, String reason, List<String> citedDocIds, List<String> retrievedDocIds) {
    }

    private final JdbcTemplate jdbc;

    public QuestionLogRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void save(Entry e) {
        try {
            jdbc.update("""
                    INSERT INTO question_logs (employee_id, dept, question, status, cached, model, latency_ms, top_score,
                                               reason, cited_doc_ids, retrieved_doc_ids)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::text[], ?::text[])
                    """, e.employeeId(), e.dept(), e.question(), e.status(), e.cached(), e.model(), (int) e.latencyMs(),
                    e.topScore(), e.reason() == null ? null : e.reason().substring(0, Math.min(200, e.reason().length())),
                    docIdArray(e.citedDocIds()), docIdArray(e.retrievedDocIds()));
        } catch (RuntimeException ex) {
            log.warn("질문 로그 저장 실패 (답은 정상 응답): {}", ex.getMessage());
        }
    }

    /** 문서 id는 소문자·숫자·하이픈뿐이라 토큰과 같은 안전한 배열 문자열로 */
    private static String docIdArray(List<String> ids) {
        return KeywordTokenizer.toPgArray(ids == null ? List.of() : ids);
    }
}
