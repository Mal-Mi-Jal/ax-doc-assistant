package com.moa.assistant.auth;

import java.util.List;
import java.util.Map;

/**
 * users 테이블 한 줄. 권한 계산의 출발점은 dept와 role (요청마다 DB에서 읽음 — 토큰 안의 값을 믿지 않음).
 */
public record UserAccount(long id, String employeeId, String name, String dept, String role, String passwordHash) {

    public static final String USER = "USER";
    public static final String ADMIN = "ADMIN";

    /** 부서 순서는 대시보드 byDept 순서 (docs/api.md 7-1장) */
    public static final List<String> DEPTS = List.of("HR", "DEV", "SALES", "FIN");

    static final Map<String, String> DEPT_NAMES = Map.of("HR", "인사팀", "DEV", "개발팀", "SALES", "영업팀", "FIN", "재무팀");

    /** 일반 직원 (테스트에서 주로 씀) */
    public UserAccount(long id, String employeeId, String name, String dept, String passwordHash) {
        this(id, employeeId, name, dept, USER, passwordHash);
    }

    public static String deptName(String dept) {
        return DEPT_NAMES.get(dept);
    }

    public String deptName() {
        return deptName(dept);
    }

    public boolean isAdmin() {
        return ADMIN.equals(role);
    }

    /** docs/api.md 1·3장의 user 모양 */
    public record View(String employeeId, String name, String dept, String deptName, String role) {
    }

    public View view() {
        return new View(employeeId, name, dept, deptName(), role);
    }
}
