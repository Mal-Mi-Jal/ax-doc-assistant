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
        List<Map<String, Object>> doc = jdbc.queryForList(
                "SELECT d.id, d.title, d.updated_on::text AS updated, d.status FROM documents d WHERE d.id = ? AND "
                        + AccessScope.SQL_PREDICATE, docId, scope.dept());
        if (doc.isEmpty()) {
            throw ApiException.notFound();
        }
        List<Section> sections = new ArrayList<>();
        jdbc.query("SELECT section, content FROM chunks WHERE document_id = ? ORDER BY chunk_index",
                rs -> { sections.add(new Section(rs.getString(1), rs.getString(2))); }, docId);
        Map<String, Object> d = doc.get(0);
        return new DocumentView((String) d.get("id"), (String) d.get("title"), (String) d.get("updated"),
                (String) d.get("status"), sections);
    }
}
