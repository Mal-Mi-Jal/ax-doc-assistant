package com.moa.assistant.api;

import java.util.List;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.moa.assistant.auth.CurrentUsers;
import com.moa.assistant.ops.AdminMetrics;

/**
 * 관리자 대시보드 (docs/api.md 7장). 로그인은 SecurityConfig가, 관리자 여부는 <b>요청마다 DB의 role</b>로 여기서 확인.
 * 관리자가 아니면 값 검사보다 먼저 403 (어떤 지표도 주지 않음).
 */
@RestController
@RequestMapping("/api/admin")
class AdminController {

    record QuestionList(List<AdminMetrics.QuestionRow> items) {
    }

    private final CurrentUsers currentUsers;
    private final AdminMetrics metrics;

    AdminController(CurrentUsers currentUsers, AdminMetrics metrics) {
        this.currentUsers = currentUsers;
        this.metrics = metrics;
    }

    @GetMapping("/metrics")
    AdminMetrics.Metrics metrics(@AuthenticationPrincipal Jwt jwt, @RequestParam(required = false) String days) {
        requireAdmin(jwt);
        return metrics.metrics(intParam(days, 7, 1, 30, "days"));
    }

    @GetMapping("/questions")
    QuestionList questions(@AuthenticationPrincipal Jwt jwt, @RequestParam(required = false) String limit) {
        requireAdmin(jwt);
        return new QuestionList(metrics.recent(intParam(limit, 20, 1, 100, "limit")));
    }

    private void requireAdmin(Jwt jwt) {
        if (!currentUsers.of(jwt).isAdmin()) {
            throw ApiException.forbidden();
        }
    }

    /** 문자열로 받아 직접 검사 (int로 받으면 타입 오류가 관리자 확인보다 먼저 나서, 일반 직원에게 403 대신 400이 감) */
    private static int intParam(String raw, int dflt, int min, int max, String name) {
        if (raw == null || raw.isBlank()) {
            return dflt;
        }
        try {
            int v = Integer.parseInt(raw.strip());
            if (v >= min && v <= max) {
                return v;
            }
        } catch (NumberFormatException ignored) {
            // 아래에서 400
        }
        throw ApiException.badRequest(name + "는 " + min + "~" + max + " 사이 숫자로 보내 주세요.");
    }
}
