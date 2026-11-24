package com.moa.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** 2일차 끝 기준: 앱이 진짜 Postgres(pgvector)·Redis에 붙고, Flyway가 테이블과 권한 규칙을 만들었는지. */
@Import({TestcontainersConfiguration.class, FakeEmbeddingConfiguration.class})
@SpringBootTest
class InfraConnectionTests {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    StringRedisTemplate redis;

    @Test
    void flywayCreatedTablesAndPgvector() {
        List<String> tables = jdbc.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'", String.class);
        assertThat(tables).contains("users", "documents", "chunks", "flyway_schema_history");

        Integer vector = jdbc.queryForObject("SELECT count(*) FROM pg_extension WHERE extname = 'vector'", Integer.class);
        assertThat(vector).isEqualTo(1);
    }

    // @Transactional을 붙이지 않음: Postgres는 트랜잭션 안에서 오류가 한 번 나면 나머지 SQL을 전부 거부(25P02)해서
    // 두 번째 검사가 엉뚱한 이유로 실패한다. 두 INSERT 모두 거절되므로 남는 행도 없다.
    @Test
    void publicDocumentWithDeptIsRejectedByDatabase() {
        assertThatThrownBy(() -> insertDocument("pub-bad", "PUBLIC", "HR"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertDocument("hr-bad", "DEPT", null))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @Transactional
    void vectorColumnStoresBgeM3SizedEmbeddingAndComputesDistance() {
        insertDocument("pub-test", "PUBLIC", null);
        String v = vectorLiteral(1024);
        jdbc.update("INSERT INTO chunks (document_id, chunk_index, section, content, embedding) VALUES (?, 0, ?, ?, ?::vector)",
                "pub-test", "제1조 (목적)", "테스트 조각", v);

        Double distance = jdbc.queryForObject(
                "SELECT embedding <=> ?::vector FROM chunks WHERE document_id = 'pub-test'", Double.class, v);
        assertThat(distance).isCloseTo(0.0, org.assertj.core.data.Offset.offset(1e-6));  // 자기 자신과의 코사인 거리 = 0
    }

    @Test
    void redisStoresValueWithExpiry() {
        redis.opsForValue().set("test:ping", "pong", Duration.ofSeconds(60));
        assertThat(redis.opsForValue().get("test:ping")).isEqualTo("pong");
        assertThat(redis.getExpire("test:ping")).isPositive();  // 만료 시간이 붙어 있어야 계속 쌓이지 않음
        redis.delete("test:ping");
    }

    private void insertDocument(String id, String visibility, String dept) {
        jdbc.update("""
                INSERT INTO documents (id, title, visibility, dept, version, updated_on, status, source_path, content_hash)
                VALUES (?, '테스트', ?, ?, 1, DATE '2026-11-24', 'active', 'test.md', repeat('0', 64))
                """, id, visibility, dept);
    }

    private static String vectorLiteral(int dims) {
        return IntStream.range(0, dims).mapToObj(i -> String.valueOf((i % 7 + 1) / 10.0))
                .collect(Collectors.joining(",", "[", "]"));
    }
}
