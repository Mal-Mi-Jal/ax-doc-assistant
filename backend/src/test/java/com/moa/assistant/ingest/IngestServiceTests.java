package com.moa.assistant.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import com.moa.assistant.FakeEmbeddingConfiguration;
import com.moa.assistant.FakeEmbeddingConfiguration.FakeEmbeddingModel;
import com.moa.assistant.TestcontainersConfiguration;

/** 진짜 Postgres(pgvector) + 가짜 임베딩으로 ingest 흐름 검사. 실제 문서를 임시 폴더에 복사해서 바꿔 봄. */
@Import({TestcontainersConfiguration.class, FakeEmbeddingConfiguration.class})
@SpringBootTest
class IngestServiceTests {

    @Autowired
    IngestService ingest;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    FakeEmbeddingModel fakeEmbedding;

    @TempDir
    Path repo;

    Path docs;

    @BeforeEach
    void copyRealDocsAndCleanDb() throws IOException {
        docs = repo.resolve("data/docs");
        Path source = Path.of("..", "data", "docs").toAbsolutePath().normalize();
        try (Stream<Path> s = Files.walk(source)) {
            for (Path p : s.toList()) {
                Path target = docs.resolve(source.relativize(p).toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(p, target);
                }
            }
        }
        jdbc.update("DELETE FROM documents");  // 조각은 CASCADE로 같이 지워짐
    }

    @Test
    void ingestsAllDocumentsAndIsIdempotent() {
        IngestService.IngestReport first = ingest.ingestAll(docs, repo);
        assertThat(first.added()).isEqualTo(40);
        assertThat(count("SELECT count(*) FROM documents")).isEqualTo(40);
        assertThat(count("SELECT count(*) FROM chunks")).isEqualTo(first.chunks()).isGreaterThan(40 * 2);
        assertThat(count("SELECT count(*) FROM chunks WHERE embedding IS NULL")).isZero();
        assertThat(jdbc.queryForObject("SELECT source_path FROM documents WHERE id = 'pub-leave'", String.class))
                .isEqualTo("data/docs/public/pub-leave.md");

        int callsAfterFirst = fakeEmbedding.calls.get();
        IngestService.IngestReport second = ingest.ingestAll(docs, repo);
        assertThat(second.unchanged()).isEqualTo(40);
        assertThat(second.added() + second.updated() + second.deleted()).isZero();
        assertThat(fakeEmbedding.calls.get()).as("바뀐 게 없으면 임베딩을 다시 부르지 않음").isEqualTo(callsAfterFirst);
    }

    @Test
    void changedDocumentIsReplacedAndRemovedDocumentIsDeleted() throws IOException {
        ingest.ingestAll(docs, repo);

        Path leave = docs.resolve("public/pub-leave.md");
        Files.writeString(leave, Files.readString(leave).replace("3영업일 전까지", "5영업일 전까지"));
        Files.delete(docs.resolve("dev/dev-deploy-v1.md"));

        IngestService.IngestReport r = ingest.ingestAll(docs, repo);
        assertThat(r.updated()).isEqualTo(1);
        assertThat(r.deleted()).isEqualTo(1);
        assertThat(r.unchanged()).isEqualTo(38);
        assertThat(r.changedDocIds()).containsExactlyInAnyOrder("pub-leave", "dev-deploy-v1");

        assertThat(jdbc.queryForObject(
                "SELECT content FROM chunks WHERE document_id = 'pub-leave' AND section = '제3조 (신청 시기)'", String.class))
                .contains("5영업일 전까지").doesNotContain("3영업일 전까지");
        assertThat(count("SELECT count(*) FROM chunks WHERE document_id = 'dev-deploy-v1'")).isZero();
    }

    @Test
    void permissionChangeInFrontMatterTriggersReingest() throws IOException {
        ingest.ingestAll(docs, repo);
        // 본문은 그대로, 앞머리의 권한만 바꿈 → 해시가 바뀌어 다시 들어가야 함 (권한 변경을 놓치면 유출)
        Path org = docs.resolve("public/pub-org.md");
        Files.writeString(org, Files.readString(org)
                .replace("visibility: PUBLIC", "visibility: DEPT").replace("dept: null", "dept: HR"));

        IngestService.IngestReport r = ingest.ingestAll(docs, repo);
        assertThat(r.updated()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT dept FROM documents WHERE id = 'pub-org'", String.class)).isEqualTo("HR");
    }

    @Test
    void chunksInheritPermissionFromDocument() {
        ingest.ingestAll(docs, repo);

        // 4일차 검색 쿼리의 권한 부분 미리보기: 개발팀 직원이 볼 수 있는 조각 = PUBLIC 문서 + DEV 문서
        List<String> visibleToDev = jdbc.queryForList("""
                SELECT DISTINCT d.id FROM chunks c JOIN documents d ON d.id = c.document_id
                WHERE d.visibility = 'PUBLIC' OR d.dept = ?
                """, String.class, "DEV");
        assertThat(visibleToDev).hasSize(12 + 7)
                .allSatisfy(id -> assertThat(id).matches("(pub|dev)-.*"))
                .doesNotContain("sales-travel-special", "hr-salary-table", "fin-corp-card");
    }

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }
}
