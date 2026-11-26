package com.moa.assistant.auth;

import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class UserRepository {

    private static final RowMapper<UserAccount> ROW = (rs, n) -> new UserAccount(rs.getLong("id"),
            rs.getString("employee_id"), rs.getString("name"), rs.getString("dept"), rs.getString("password_hash"));

    private final JdbcTemplate jdbc;

    public UserRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<UserAccount> findByEmployeeId(String employeeId) {
        List<UserAccount> rows = jdbc.query(
                "SELECT id, employee_id, name, dept, password_hash FROM users WHERE employee_id = ?", ROW, employeeId);
        return rows.stream().findFirst();
    }

    /** 데모 계정 넣기·고치기 (DemoUserSeeder) */
    public void upsert(String employeeId, String name, String dept, String passwordHash) {
        jdbc.update("""
                INSERT INTO users (employee_id, name, dept, password_hash) VALUES (?, ?, ?, ?)
                ON CONFLICT (employee_id) DO UPDATE SET name = EXCLUDED.name, dept = EXCLUDED.dept,
                    password_hash = EXCLUDED.password_hash
                """, employeeId, name, dept, passwordHash);
    }
}
