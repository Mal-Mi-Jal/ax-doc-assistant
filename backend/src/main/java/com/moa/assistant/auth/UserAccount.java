package com.moa.assistant.auth;

import java.util.Map;

/** users 테이블 한 줄. 권한 계산의 출발점은 dept (요청마다 DB에서 읽음 — 토큰 안의 값을 믿지 않음). */
public record UserAccount(long id, String employeeId, String name, String dept, String passwordHash) {

    static final Map<String, String> DEPT_NAMES = Map.of("HR", "인사팀", "DEV", "개발팀", "SALES", "영업팀", "FIN", "재무팀");

    public String deptName() {
        return DEPT_NAMES.get(dept);
    }

    /** docs/api.md 1·3장의 user 모양 */
    public record View(String employeeId, String name, String dept, String deptName) {
    }

    public View view() {
        return new View(employeeId, name, dept, deptName());
    }
}
