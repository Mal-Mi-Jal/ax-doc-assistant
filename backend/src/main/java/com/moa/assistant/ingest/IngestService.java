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

import com.moa.assistant.ops.AnswerCache;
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
    private final AnswerCache cache;

    public IngestService(JdbcTemplate jdbc, TransactionTemplate tx, EmbeddingModel embeddingModel, AnswerCache cache) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.embeddingModel = embeddingModel;
        this.cache = cache;
    }

    /**
     * @param docsDir  data/docs 폴더
     * @param repoRoot source_path를 저장소 기준 경로로 적기 위한 기준 폴더 (보통 docsDir/../..)
     */
    public IngestReport ingestAll(Path docsDir, Path repoRoot) {
        // 1단계: 전부 읽고 검증만 (DB에 아무것도 안 씀). 하나라도 틀리면 여기서 멈춰서 "반만 반영"되지 않게
        // (Gemini 교차 검토 2026-11-24: 20번째 파일에서 오류가 나면 1~19번만 커밋되고 삭제는 안 되던 문제)
        List<MarkdownDocument> docs = new ArrayList<>();
        Map<String, List<DocumentChunk>> chunksById = new HashMap<>();
        Set<String> seen = new HashSet<>();
        List<String> problems = new ArrayList<>();
        for (Path file : listMarkdownFiles(docsDir)) {
            try {
                MarkdownDocument doc = MarkdownDocumentParser.parse(repoRoot, file);
                if (!seen.add(doc.id())) {
                    problems.add("문서 id 중복: " + doc.id() + " (" + doc.sourcePath() + ")");
                    continue;
                }
                List<DocumentChunk> chunks = MarkdownDocumentParser.chunk(doc);
                if (chunks.isEmpty()) {
                    problems.add("본문 절이 하나도 없음: " + doc.sourcePath());
                    continue;
                }
                docs.add(doc);
                chunksById.put(doc.id(), chunks);
            } catch (IllegalArgumentException e) {
                problems.add(e.getMessage());
            }
        }
        if (!problems.isEmpty()) {
            throw new IllegalStateException("ingest 전 검증 실패 " + problems.size() + "건 (DB는 그대로):\n- "
                    + String.join("\n- ", problems));
        }

        // 2단계: 바뀐 것만 임베딩·저장
        Map<String, String[]> existing = new HashMap<>();  // id -> {content_hash, source_path, 범위(PUBLIC/부서)}
        jdbc.query("SELECT id, content_hash, source_path, COALESCE(dept, 'PUBLIC') FROM documents",
                rs -> { existing.put(rs.getString(1), new String[] {rs.getString(2), rs.getString(3), rs.getString(4)}); });

        int added = 0, updated = 0, unchanged = 0, moved = 0, chunkCount = 0;
        List<String> changed = new ArrayList<>();
        Set<String> changedScopes = new java.util.TreeSet<>();  // 답변 캐시를 무효로 할 권한 범위

        // 저장 중 하나라도 실패해도, 이미 DB에 들어간 문서의 캐시는 반드시 무효로 (finally).
        // 안 그러면 다음 실행 땐 "그대로"로 건너뛰어 무효화가 영영 안 됨 (Gemini 검토 HIGH, 2026-11-27)
        List<String> removed = List.of();
        try {
            for (MarkdownDocument doc : docs) {
                String[] old = existing.get(doc.id());
                if (old != null && doc.contentHash().equals(old[0])) {
                    if (!doc.sourcePath().equals(old[1])) {
                        // 내용은 같고 파일 이름·위치만 바뀜 → 임베딩 없이 경로만 (폴더가 바뀌면 권한도 바뀌어 해시가 달라지므로 여기 안 옴)
                        jdbc.update("UPDATE documents SET source_path = ? WHERE id = ?", doc.sourcePath(), doc.id());
                        moved++;
                        log.info("ingest 경로만 갱신 {} → {}", old[1], doc.sourcePath());
                    } else {
                        unchanged++;
                    }
                    continue;
                }
                String oldHash = old == null ? null : old[0];
                List<DocumentChunk> chunks = chunksById.get(doc.id());
                List<float[]> vectors = embed(doc, chunks);  // 느린 Ollama 호출은 트랜잭션 밖에서
                tx.executeWithoutResult(status -> save(doc, chunks, vectors));
                chunkCount += chunks.size();
                changed.add(doc.id());
                changedScopes.add(doc.dept() == null ? "PUBLIC" : doc.dept());  // 새 범위
                if (old != null) {
                    changedScopes.add(old[2]);  // 옛 범위도 (전사 → 인사 전용으로 옮긴 문서면 전사 캐시도 무효)
                }
                if (oldHash == null) {
                    added++;
                } else {
                    updated++;
                }
                log.info("ingest {} {} ({}개 조각)", oldHash == null ? "추가" : "갱신", doc.id(), chunks.size());
            }

            // 10일차 메모 (Gemini 검토): 관리자 업로드가 생기면 이 "폴더에 없으면 삭제"가 업로드 문서를 지울 수 있음
            // → 업로드 문서와 폴더 문서를 구분하거나 advisory lock으로 직렬화할 것
            removed = existing.keySet().stream().filter(id -> !seen.contains(id)).sorted().toList();
            for (String id : removed) {
                jdbc.update("DELETE FROM documents WHERE id = ?", id);
                changedScopes.add(existing.get(id)[2]);
                log.info("ingest 삭제 {}", id);
            }
            changed.addAll(removed);
        } finally {
            // 답변 캐시 무효화 (원칙 2): 바뀐 범위의 버전을 올림 → 그 범위가 들어간 캐시 키는 다시 쓰이지 않음 (8일차)
            invalidate(changedScopes);
        }
        return new IngestReport(added, updated, unchanged, moved, removed.size(), chunkCount, List.copyOf(changed));
    }

    /** 캐시 무효화. Redis가 안 되면 크게 남김: DB는 이미 바뀌어 다음 실행이 다시 해 주지 않으므로 사람이 직접 쳐야 함 */
    private void invalidate(java.util.Collection<String> scopes) {
        if (scopes.isEmpty()) {
            return;
        }
        try {
            cache.bumpVersions(scopes);
        } catch (RuntimeException e) {
            log.error("답변 캐시 무효화 실패 (Redis) — 옛 답이 최대 24시간 남을 수 있음. Redis가 돌아오면 직접 실행: {}",
                    scopes.stream().map(x -> "redis-cli INCR ask:version:" + x).toList(), e);
            throw e;
        }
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

    public record IngestReport(int added, int updated, int unchanged, int moved, int deleted, int chunks,
                               List<String> changedDocIds) {
    }
}
