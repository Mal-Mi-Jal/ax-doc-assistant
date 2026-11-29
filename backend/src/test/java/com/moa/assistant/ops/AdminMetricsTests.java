package com.moa.assistant.ops;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import com.moa.assistant.FakeEmbeddingConfiguration;
import com.moa.assistant.TestcontainersConfiguration;

/**
 * 날짜 경계는 서울 기준인지 (DB·서버가 UTC여도). 고정 시계: 서울 2026-11-30 00:30 = UTC 11-29 15:30.
 * UTC로 자르면 11-29 15:10Z(서울 11-30 00:10)가 전날로 들어가는 실수가 남.
 */
@Import({TestcontainersConfiguration.class, FakeEmbeddingConfiguration.class})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "app.demo.password=test-demo-password",
        "app.jwt.secret=test-only-secret-at-least-32-bytes-long!!"})
class AdminMetricsTests {

    @Autowired
    JdbcTemplate jdbc;

    AdminMetrics metrics;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM question_logs");
        metrics = new AdminMetrics(jdbc, Clock.fixed(Instant.parse("2026-11-29T15:30:00Z"), ZoneOffset.UTC));
        at("2026-11-29T14:50:00Z");  // 서울 11-29 23:50
        at("2026-11-29T15:10:00Z");  // 서울 11-30 00:10
        at("2026-11-30T15:00:00Z");  // 서울 12-01 00:00 — 시계보다 미래 (기간 밖)
    }

    @Test
    void daysAreCutAtSeoulMidnight() {
        AdminMetrics.Metrics one = metrics.metrics(1);
        assertThat(one.from()).isEqualTo("2026-11-30");
        assertThat(one.to()).isEqualTo("2026-11-30");
        assertThat(one.total()).isEqualTo(1);

        AdminMetrics.Metrics two = metrics.metrics(2);
        assertThat(two.total()).isEqualTo(2);
        assertThat(two.byDay()).extracting(AdminMetrics.DayRow::date, AdminMetrics.DayRow::total)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("2026-11-29", 1L),
                        org.assertj.core.groups.Tuple.tuple("2026-11-30", 1L));
    }

    @Test
    void createdAtIsShownInSeoulTime() {
        assertThat(AdminMetrics.seoulTime(OffsetDateTime.parse("2026-11-29T15:10:00.123456Z")))
                .isEqualTo("2026-11-30T00:10:00+09:00");
    }

    private void at(String utc) {
        jdbc.update("""
                INSERT INTO question_logs (created_at, employee_id, dept, question, status, cached, model, latency_ms)
                VALUES (?::timestamptz, 'dev01', 'DEV', '경계 테스트', 'ANSWERED', false, 'local', 100)
                """, utc);
    }
}
