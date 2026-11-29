package com.moa.assistant.auth;

import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class UserRepository {

    private static final RowMapper<UserAccount> ROW = (rs, n) -> new UserAccount(rs.getLong("id"),
            rs.getString("employee_id"), rs.getString("name"), rs.getString("dept"), rs.getString("role"),
            rs.getString("password_hash"));

    private final JdbcTemplate jdbc;

    public UserRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<UserAccount> findByEmployeeId(String employeeId) {
        List<UserAccount> rows = jdbc.query(
                "SELECT id, employee_id, name, dept, role, password_hash FROM users WHERE employee_id = ?", ROW, employeeId);
        return rows.stream().findFirst();
    }

    /** 일반 직원 넣기·고치기 */
    public void upsert(String employeeId, String name, String dept, String passwordHash) {
        upsert(employeeId, name, dept, UserAccount.USER, passwordHash);
    }

    /** 데모 계정 넣기·고치기 (DemoUserSeeder). role도 매번 맞춤 (USER로 내리면 다음 요청부터 대시보드 403) */
    public void upsert(String employeeId, String name, String dept, String role, String passwordHash) {
        jdbc.update("""
                INSERT INTO users (employee_id, name, dept, role, password_hash) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (employee_id) DO UPDATE SET name = EXCLUDED.name, dept = EXCLUDED.dept,
                    role = EXCLUDED.role, password_hash = EXCLUDED.password_hash
                """, employeeId, name, dept, role, passwordHash);
    }
}
