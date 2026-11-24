package com.moa.assistant.search;

import java.util.Set;

/**
 * 검색할 때 "이 직원이 볼 수 있는 문서 범위". 권한 계산의 출발점 (plan.md 4장 ①).
 * <p>
 * <b>권한 조건 SQL은 여기 한 곳에만 있다.</b> 모든 검색 쿼리가 {@link #SQL_PREDICATE}를 쓰므로,
 * 유출 테스트(LeakTests)가 이것 하나를 검사하면 모든 검색 경로가 검사된다.
 * 프롬프트로 "다른 부서 문서는 말하지 마"라고 부탁하지 않는다 — LLM에는 이 조건을 통과한 조각만 넘긴다.
 */
public record AccessScope(String dept) {

    public static final Set<String> DEPTS = Set.of("HR", "DEV", "SALES", "FIN");

    /** documents 별칭이 d 인 쿼리에 붙이는 조건. 자리표시자 ? 하나에 {@link #dept()}를 넘긴다. */
    public static final String SQL_PREDICATE = "(d.visibility = 'PUBLIC' OR d.dept = ?)";

    public AccessScope {
        if (!DEPTS.contains(dept)) {
            throw new IllegalArgumentException("모르는 부서: " + dept);
        }
    }

    /** 자바 쪽에서 결과를 한 번 더 확인할 때 (테스트·평가용). 검색 SQL과 같은 규칙. */
    public boolean canSee(String visibility, String docDept) {
        return "PUBLIC".equals(visibility) || dept.equals(docDept);
    }
}
