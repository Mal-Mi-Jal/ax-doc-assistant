package com.moa.assistant.ops;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.moa.assistant.auth.UserAccount;

/**
 * 관리자 대시보드 지표 (docs/api.md 7장). 원천은 question_logs (8일차). 읽기 전용.
 * 날짜는 Asia/Seoul 기준 "오늘 포함 최근 N일". 빈 날·빈 부서도 0으로 채워서 돌려준다 (화면이 그대로 그리게).
 */
@Repository
public class AdminMetrics {

    public static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    public record Percentiles(long p50, long p95) {
    }

    record Counts(long total, long answered, long notFound, long blocked) {
        static final Counts ZERO = new Counts(0, 0, 0, 0);
    }

    public record DeptRow(String dept, String deptName, long total, long answered, long notFound, long blocked) {
    }

    public record DayRow(String date, long total, long answered, long notFound, long blocked) {
    }

    public record Metrics(String from, String to, int days, long total, long answered, long notFound, long blocked,
                          long cached, double cacheHitRate, long llmCalls, Percentiles latencyMs,
                          Percentiles cachedLatencyMs, List<DeptRow> byDept, List<DayRow> byDay) {
    }

    public record QuestionRow(long id, String createdAt, String employeeId, String dept, String question, String status,
                              boolean cached, String model, long latencyMs, List<String> citedDocIds, String reason) {
    }

    /** 상태별 수를 세는 SELECT 조각 (세 쿼리가 같은 정의를 쓰게) */
    private static final String COUNTS = """
            count(*) AS total,
            count(*) FILTER (WHERE status = 'ANSWERED') AS answered,
            count(*) FILTER (WHERE status = 'NOT_FOUND') AS not_found,
            count(*) FILTER (WHERE status = 'BLOCKED') AS blocked""";

    private final JdbcTemplate jdbc;
    private final Clock clock;

    @Autowired
    public AdminMetrics(JdbcTemplate jdbc) {
        this(jdbc, Clock.system(SEOUL));
    }

    /** 테스트용: 날짜 경계를 고정 시계로 검사 */
    AdminMetrics(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public Metrics metrics(int days) {
        LocalDate to = LocalDate.now(clock.withZone(SEOUL));
        LocalDate from = to.minusDays(days - 1L);
        Timestamp since = Timestamp.from(from.atStartOfDay(SEOUL).toInstant());
        Timestamp until = Timestamp.from(to.plusDays(1).atStartOfDay(SEOUL).toInstant());

        // 지연은 캐시 적중과 실제 처리를 나눠서 (섞으면 캐시가 많을수록 p50이 좋아 보이는 착시)
        Map<String, Object> t = jdbc.queryForMap("""
                SELECT %s,
                       count(*) FILTER (WHERE cached) AS cached,
                       count(*) FILTER (WHERE NOT cached AND model IS NOT NULL) AS llm_calls,
                       percentile_cont(0.5) WITHIN GROUP (ORDER BY latency_ms) FILTER (WHERE NOT cached) AS p50,
                       percentile_cont(0.95) WITHIN GROUP (ORDER BY latency_ms) FILTER (WHERE NOT cached) AS p95,
                       percentile_cont(0.5) WITHIN GROUP (ORDER BY latency_ms) FILTER (WHERE cached) AS c50,
                       percentile_cont(0.95) WITHIN GROUP (ORDER BY latency_ms) FILTER (WHERE cached) AS c95
                FROM question_logs WHERE created_at >= ? AND created_at < ?
                """.formatted(COUNTS), since, until);
        Counts all = counts(t);
        long cached = num(t.get("cached"));

        Map<String, Counts> perDept = new HashMap<>();
        jdbc.query("SELECT dept, " + COUNTS + " FROM question_logs WHERE created_at >= ? AND created_at < ? GROUP BY dept",
                (ResultSet rs) -> {
                    perDept.put(rs.getString("dept"), counts(rs));
                }, since, until);
        List<DeptRow> byDept = new ArrayList<>();
        for (String d : UserAccount.DEPTS) {
            Counts c = perDept.getOrDefault(d, Counts.ZERO);
            byDept.add(new DeptRow(d, UserAccount.deptName(d), c.total(), c.answered(), c.notFound(), c.blocked()));
        }

        Map<String, Counts> perDay = new HashMap<>();
        jdbc.query("""
                SELECT (created_at AT TIME ZONE 'Asia/Seoul')::date::text AS day, %s
                FROM question_logs WHERE created_at >= ? AND created_at < ? GROUP BY day
                """.formatted(COUNTS), (ResultSet rs) -> {
                    perDay.put(rs.getString("day"), counts(rs));
                }, since, until);
        List<DayRow> byDay = new ArrayList<>();
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            Counts c = perDay.getOrDefault(d.toString(), Counts.ZERO);
            byDay.add(new DayRow(d.toString(), c.total(), c.answered(), c.notFound(), c.blocked()));
        }

        double hitRate = all.total() == 0 ? 0 : Math.round(cached * 1000.0 / all.total()) / 1000.0;
        return new Metrics(from.toString(), to.toString(), days, all.total(), all.answered(), all.notFound(),
                all.blocked(), cached, hitRate, num(t.get("llm_calls")), pct(t.get("p50"), t.get("p95")),
                pct(t.get("c50"), t.get("c95")), byDept, byDay);
    }

    /** 최신순. 질문·이유는 직원이 쓴 글이 섞이므로 화면은 글자로만 그려야 함 (docs/api.md 7-2장) */
    public List<QuestionRow> recent(int limit) {
        return jdbc.query("""
                SELECT id, created_at, employee_id, dept, question, status, cached, model, latency_ms, cited_doc_ids, reason
                FROM question_logs ORDER BY created_at DESC, id DESC LIMIT ?
                """, (rs, n) -> new QuestionRow(rs.getLong("id"), seoulTime(rs.getObject("created_at", OffsetDateTime.class)),
                rs.getString("employee_id"), rs.getString("dept"), rs.getString("question"), rs.getString("status"),
                rs.getBoolean("cached"), rs.getString("model"), rs.getLong("latency_ms"),
                textArray(rs.getArray("cited_doc_ids")), rs.getString("reason")), limit);
    }

    /** 2026-11-30T10:21:00+09:00 (초까지, 항상 +09:00) */
    static String seoulTime(OffsetDateTime t) {
        return t.atZoneSameInstant(SEOUL).toOffsetDateTime().truncatedTo(ChronoUnit.SECONDS)
                .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }

    private static Counts counts(Map<String, Object> m) {
        return new Counts(num(m.get("total")), num(m.get("answered")), num(m.get("not_found")), num(m.get("blocked")));
    }

    private static Counts counts(ResultSet rs) throws SQLException {
        return new Counts(rs.getLong("total"), rs.getLong("answered"), rs.getLong("not_found"), rs.getLong("blocked"));
    }

    private static long num(Object o) {
        return o == null ? 0 : ((Number) o).longValue();
    }

    /** 데이터가 없으면 null (화면은 "—") */
    private static Percentiles pct(Object p50, Object p95) {
        if (p50 == null || p95 == null) {
            return null;
        }
        return new Percentiles(Math.round(((Number) p50).doubleValue()), Math.round(((Number) p95).doubleValue()));
    }

    private static List<String> textArray(Array a) throws SQLException {
        return a == null ? List.of() : List.of((String[]) a.getArray());
    }
}
