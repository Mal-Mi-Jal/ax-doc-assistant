package com.moa.assistant.api;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.moa.assistant.answer.AskResult;
import com.moa.assistant.ops.AskService;
import com.moa.assistant.auth.CurrentUsers;
import com.moa.assistant.auth.UserAccount;
import com.moa.assistant.search.AccessScope;

/** docs/api.md 3·4·4-5장. 모두 로그인 필요 (SecurityConfig). 부서는 토큰이 아니라 DB에서 (CurrentUsers). */
@RestController
@RequestMapping("/api")
class AssistantController {

    static final int MAX_QUESTION = 500;

    record AskRequest(String question) {
    }

    record Section(String section, String content) {
    }

    record DocumentView(String docId, String title, String updated, String status, List<Section> sections) {
    }

    private final CurrentUsers currentUsers;
    private final AskService askService;
    private final JdbcTemplate jdbc;

    AssistantController(CurrentUsers currentUsers, AskService askService, JdbcTemplate jdbc) {
        this.currentUsers = currentUsers;
        this.askService = askService;
        this.jdbc = jdbc;
    }

    @GetMapping("/me")
    UserAccount.View me(@AuthenticationPrincipal Jwt jwt) {
        return currentUsers.of(jwt).view();
    }

    @PostMapping("/ask")
    AskResult ask(@AuthenticationPrincipal Jwt jwt, @RequestBody AskRequest req) {
        String q = req == null || req.question() == null ? "" : req.question().strip();
        if (q.isEmpty() || q.length() > MAX_QUESTION) {
            throw ApiException.badRequest("질문은 1~" + MAX_QUESTION + "자로 입력해 주세요.");
        }
        return askService.ask(currentUsers.of(jwt), q);  // 사용량 제한 → 캐시 → 답변 → 로그 (ops/AskService)
    }

    /**
     * 문서 원문. 권한은 검색과 같은 조건(AccessScope.SQL_PREDICATE)을 SQL에 걸어서, 볼 수 없는 문서는 "없는 문서"와
     * 똑같이 404 (403이면 문서가 있다는 사실이 샘). 폐지 문서도 열 수 있음 (status로 표시)
     */
    @GetMapping("/docs/{docId}")
    DocumentView document(@AuthenticationPrincipal Jwt jwt, @PathVariable String docId) {
        AccessScope scope = currentUsers.scopeOf(jwt);
        // 권한 확인과 조각 읽기를 쿼리 하나로 (두 번 나눠 읽으면 그 사이 권한이 바뀌었을 때 어긋날 수 있음 — Gemini 검토)
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT d.id, d.title, d.updated_on::text AS updated, d.status, c.section, c.content
                FROM documents d JOIN chunks c ON c.document_id = d.id
                WHERE d.id = ? AND %s
                ORDER BY c.chunk_index
                """.formatted(AccessScope.SQL_PREDICATE), docId, scope.dept());
        if (rows.isEmpty()) {
            throw ApiException.notFound();
        }
        List<Section> sections = new ArrayList<>();
        rows.forEach(r -> sections.add(new Section((String) r.get("section"), (String) r.get("content"))));
        Map<String, Object> d = rows.get(0);
        return new DocumentView((String) d.get("id"), (String) d.get("title"), (String) d.get("updated"),
                (String) d.get("status"), sections);
    }
}
