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
    void permissionChangeByMovingToDeptFolderTriggersReingest() throws IOException {
        ingest.ingestAll(docs, repo);
        // 전사 문서를 인사팀 전용으로 바꿈: hr/ 폴더로 옮기고 앞머리 권한도 바꿈 → 해시가 바뀌어 다시 들어가야 함
        Path org = docs.resolve("public/pub-org.md");
        Files.writeString(docs.resolve("hr/pub-org.md"), Files.readString(org)
                .replace("visibility: PUBLIC", "visibility: DEPT").replace("dept: null", "dept: HR"));
        Files.delete(org);

        IngestService.IngestReport r = ingest.ingestAll(docs, repo);
        assertThat(r.updated()).isEqualTo(1);
        assertThat(jdbc.queryForMap("SELECT dept, source_path FROM documents WHERE id = 'pub-org'"))
                .containsEntry("dept", "HR").containsEntry("source_path", "data/docs/hr/pub-org.md");
    }

    @Test
    void renamedFileUpdatesOnlyPathWithoutReembedding() throws IOException {
        ingest.ingestAll(docs, repo);
        int calls = fakeEmbedding.calls.get();
        Files.move(docs.resolve("public/pub-leave.md"), docs.resolve("public/pub-leave-renamed.md"));

        IngestService.IngestReport r = ingest.ingestAll(docs, repo);
        assertThat(r.moved()).isEqualTo(1);
        assertThat(r.updated() + r.added() + r.deleted()).isZero();
        assertThat(fakeEmbedding.calls.get()).isEqualTo(calls);
        assertThat(jdbc.queryForObject("SELECT source_path FROM documents WHERE id = 'pub-leave'", String.class))
                .isEqualTo("data/docs/public/pub-leave-renamed.md");
    }

    @Test
    void wrongPermissionInDeptFolderIsRejectedAndNothingIsWritten() throws IOException {
        ingest.ingestAll(docs, repo);
        Path leave = docs.resolve("public/pub-leave.md");
        Files.writeString(leave, Files.readString(leave).replace("3영업일 전까지", "5영업일 전까지"));  // 정상 변경 하나
        Files.delete(docs.resolve("dev/dev-deploy-v1.md"));                                            // 정상 삭제 하나
        // 실수: 인사팀 폴더 문서에 PUBLIC을 적음 → 이대로 들어가면 급여 테이블이 전사에 노출
        Path salary = docs.resolve("hr/hr-salary-table.md");
        Files.writeString(salary, Files.readString(salary)
                .replace("visibility: DEPT", "visibility: PUBLIC").replace("dept: HR", "dept: null"));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> ingest.ingestAll(docs, repo))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("hr-salary-table");
        // 앞의 정상 변경·삭제도 하나도 반영되지 않아야 함 (반만 반영 금지)
        assertThat(jdbc.queryForObject(
                "SELECT content FROM chunks WHERE document_id = 'pub-leave' AND section = '제3조 (신청 시기)'", String.class))
                .contains("3영업일 전까지");
        assertThat(count("SELECT count(*) FROM documents WHERE id = 'dev-deploy-v1'")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT visibility FROM documents WHERE id = 'hr-salary-table'", String.class))
                .isEqualTo("DEPT");
    }

    @Test
    void duplicateIdAndEmptyDocumentAreRejected() throws IOException {
        Files.writeString(docs.resolve("public/pub-copy.md"), Files.readString(docs.resolve("public/pub-leave.md")));
        Files.writeString(docs.resolve("public/pub-empty.md"), """
                ---
                id: pub-empty
                title: 빈 문서
                visibility: PUBLIC
                dept: null
                version: 1
                updated: 2026-11-24
                status: active
                ---

                # 빈 문서
                """);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> ingest.ingestAll(docs, repo))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("id 중복: pub-leave").hasMessageContaining("본문 절이 하나도 없음");
        assertThat(count("SELECT count(*) FROM documents")).isZero();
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
