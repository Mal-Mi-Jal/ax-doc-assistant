package com.moa.assistant.ingest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Date;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.moa.assistant.search.KeywordTokenizer;

/**
 * data/docs 아래 md 문서를 조각내고 임베딩해서 documents / chunks 테이블에 넣는다 (plan.md 8장 3일차).
 * <ul>
 *   <li>파일 내용(앞머리 포함) 해시가 같으면 건너뜀 → 몇 번을 돌려도 결과가 같음</li>
 *   <li>바뀐 문서는 조각을 전부 지우고 새로 넣음. 폴더에서 사라진 문서는 DB에서도 지움 (조각은 FK CASCADE)</li>
 *   <li>권한은 조각에 따로 적지 않음. 조각은 documents.visibility / dept를 조인으로 물려받음</li>
 * </ul>
 * Spring AI는 {@link EmbeddingModel}(bge-m3 호출)에만 쓴다. Spring AI의 VectorStore는 자기 테이블에 메타데이터 JSON으로
 * 권한을 넣는 구조라, 권한을 문서 테이블 조인(WHERE)으로 거르려는 설계(plan.md 6장 ①)와 맞지 않아 쓰지 않음.
 */
@Service
public class IngestService {

    public static final int EMBEDDING_DIMENSIONS = 1024;  // bge-m3, V1__init.sql의 vector(1024)

    private static final Logger log = LoggerFactory.getLogger(IngestService.class);

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final EmbeddingModel embeddingModel;

    public IngestService(JdbcTemplate jdbc, TransactionTemplate tx, EmbeddingModel embeddingModel) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.embeddingModel = embeddingModel;
    }

    /**
     * @param docsDir  data/docs 폴더
     * @param repoRoot source_path를 저장소 기준 경로로 적기 위한 기준 폴더 (보통 docsDir/../..)
     */
    public IngestReport ingestAll(Path docsDir, Path repoRoot) {
        List<Path> files = listMarkdownFiles(docsDir);
        Map<String, String> existingHashes = new HashMap<>();
        jdbc.query("SELECT id, content_hash FROM documents",
                rs -> { existingHashes.put(rs.getString(1), rs.getString(2)); });

        int added = 0, updated = 0, unchanged = 0, chunkCount = 0;
        List<String> changed = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        for (Path file : files) {
            MarkdownDocument doc = MarkdownDocumentParser.parse(repoRoot, file);
            if (!seen.add(doc.id())) {
                throw new IllegalStateException("문서 id 중복: " + doc.id() + " (" + doc.sourcePath() + ")");
            }
            String oldHash = existingHashes.get(doc.id());
            if (doc.contentHash().equals(oldHash)) {
                unchanged++;
                continue;
            }
            List<DocumentChunk> chunks = MarkdownDocumentParser.chunk(doc);
            List<float[]> vectors = embed(doc, chunks);  // 느린 Ollama 호출은 트랜잭션 밖에서
            tx.executeWithoutResult(status -> save(doc, chunks, vectors));
            chunkCount += chunks.size();
            changed.add(doc.id());
            if (oldHash == null) {
                added++;
            } else {
                updated++;
            }
            log.info("ingest {} {} ({}개 조각)", oldHash == null ? "추가" : "갱신", doc.id(), chunks.size());
        }

        List<String> removed = existingHashes.keySet().stream().filter(id -> !seen.contains(id)).sorted().toList();
        for (String id : removed) {
            jdbc.update("DELETE FROM documents WHERE id = ?", id);
            log.info("ingest 삭제 {}", id);
        }
        changed.addAll(removed);
        // 8일차: 여기서 changed 문서가 들어간 답변 캐시를 지운다 (plan.md 6장 ②)
        return new IngestReport(added, updated, unchanged, removed.size(), chunkCount, List.copyOf(changed));
    }

    private List<float[]> embed(MarkdownDocument doc, List<DocumentChunk> chunks) {
        List<String> texts = chunks.stream().map(c -> c.embeddingText(doc.title())).toList();
        List<float[]> vectors = embeddingModel.embed(texts);
        if (vectors.size() != chunks.size()) {
            throw new IllegalStateException("임베딩 개수가 조각 수와 다름: " + doc.id());
        }
        for (float[] v : vectors) {
            if (v.length != EMBEDDING_DIMENSIONS) {
                throw new IllegalStateException("임베딩 차원이 " + v.length + " (기대 " + EMBEDDING_DIMENSIONS
                        + "). 모델 설정(spring.ai.ollama.embedding.options.model)을 확인: " + doc.id());
            }
        }
        return vectors;
    }

    private void save(MarkdownDocument doc, List<DocumentChunk> chunks, List<float[]> vectors) {
        jdbc.update("""
                INSERT INTO documents (id, title, visibility, dept, version, updated_on, status, source_path, content_hash)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (id) DO UPDATE SET
                    title = EXCLUDED.title, visibility = EXCLUDED.visibility, dept = EXCLUDED.dept,
                    version = EXCLUDED.version, updated_on = EXCLUDED.updated_on, status = EXCLUDED.status,
                    source_path = EXCLUDED.source_path, content_hash = EXCLUDED.content_hash, ingested_at = now()
                """,
                doc.id(), doc.title(), doc.visibility(), doc.dept(), doc.version(), Date.valueOf(doc.updated()),
                doc.status(), doc.sourcePath(), doc.contentHash());
        jdbc.update("DELETE FROM chunks WHERE document_id = ?", doc.id());
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < chunks.size(); i++) {
            DocumentChunk c = chunks.get(i);
            // 키워드 토큰: 임베딩과 같은 글(문서 제목 > 절 제목 + 본문)에서 만든다 → "휴가 규정"으로 찾아도 걸림
            String tokens = KeywordTokenizer.toPgArray(KeywordTokenizer.tokenize(c.embeddingText(doc.title())));
            rows.add(new Object[] {doc.id(), c.index(), c.section(), c.content(), toVectorLiteral(vectors.get(i)), tokens});
        }
        jdbc.batchUpdate("""
                INSERT INTO chunks (document_id, chunk_index, section, content, embedding, search_tokens)
                VALUES (?, ?, ?, ?, ?::vector, ?::text[])
                """, rows);
    }

    /** float[] → pgvector 문자열 '[0.1,0.2,…]' (별도 pgvector 자바 라이브러리 없이 ::vector로 변환) */
    public static String toVectorLiteral(float[] v) {
        StringBuilder sb = new StringBuilder(v.length * 10).append('[');
        for (int i = 0; i < v.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(v[i]);
        }
        return sb.append(']').toString();
    }

    private static List<Path> listMarkdownFiles(Path docsDir) {
        if (!Files.isDirectory(docsDir)) {
            throw new IllegalArgumentException("문서 폴더가 없음: " + docsDir.toAbsolutePath());
        }
        try (Stream<Path> s = Files.walk(docsDir, 2)) {
            return s.filter(p -> p.toString().endsWith(".md")).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public record IngestReport(int added, int updated, int unchanged, int deleted, int chunks, List<String> changedDocIds) {
    }
}
