package com.moa.assistant.search;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.moa.assistant.ingest.IngestService;

/**
 * 권한 필터 + 벡터 + 키워드 하이브리드 검색 (plan.md 6장 ①, 8장 4일차).
 * <ol>
 *   <li>벡터: bge-m3 질문 임베딩과 조각 임베딩의 코사인 거리 순</li>
 *   <li>키워드: {@link KeywordTokenizer} 토큰이 겹치는 조각, 드문 토큰일수록 큰 점수(IDF 합)</li>
 *   <li>하이브리드: 두 순위를 RRF(1/(60+순위)의 합)로 섞음</li>
 * </ol>
 * 두 쿼리 모두 {@link AccessScope#SQL_PREDICATE}로 <b>DB 안에서 먼저</b> 거른 뒤 순위를 매긴다.
 * 상위 k개를 뽑고 나서 거르면 권한 있는 좋은 조각이 밀려나고(재현율↓), 실수 한 번이면 샌다.
 */
@Service
public class SearchService {

    /** 각 방식에서 섞기 전에 가져오는 후보 수 */
    static final int CANDIDATES = 20;
    /** RRF 상수. 순위가 1등과 2등일 때 차이를 완만하게 (보통 60을 씀) */
    static final int RRF_K = 60;
    /**
     * RetiredPolicy.PENALIZE일 때 폐지 문서 점수에 곱하는 값. 0.3이면 양쪽 1위인 폐지 문서((1/61+1/61)×0.3=0.0098)도
     * 한쪽 20위인 현행 문서(1/80=0.0125)보다 뒤 → "현행 먼저, 폐지는 그 뒤". (Gemini 검토: 0.5면 0.01639 > 2위 현행 0.01613으로 역전)
     */
    static final double RETIRED_PENALTY = 0.3;

    public enum Mode { VECTOR, KEYWORD, HYBRID }

    /** 폐지된 옛 규정(status=retired)을 어떻게 다룰지. 평가셋으로 비교해서 기본값을 정한다 */
    public enum RetiredPolicy { INCLUDE, PENALIZE, EXCLUDE }

    public record Options(Mode mode, int topK, RetiredPolicy retired) {
        public static final Options DEFAULT = new Options(Mode.HYBRID, 5, RetiredPolicy.EXCLUDE);

        public Options {
            if (mode == null || retired == null || topK < 1) {
                throw new IllegalArgumentException("검색 옵션이 잘못됨: mode=" + mode + ", topK=" + topK + ", retired=" + retired);
            }
        }
    }

    /**
     * @param bestVectorScore 벡터 후보 전체 중 가장 높은 코사인 유사도 ("모름" 관문용). 최종 상위 k개가 전부 키워드로만 걸린
     *                        조각이어도 값이 있음 (Gemini 검토: 상위 k개의 vectorScore만 보면 null이 될 수 있음). KEYWORD 모드면 null
     */
    public record SearchResult(List<Hit> hits, Double bestVectorScore) {
    }

    public record Hit(long chunkId, String docId, String title, String visibility, String dept, String status,
                      String section, String content, Integer vectorRank, Integer keywordRank, Double vectorScore,
                      double score) {
    }

    private static final String COLUMNS =
            "c.id, d.id AS doc_id, d.title, d.visibility, d.dept, d.status, c.section, c.content";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final EmbeddingModel embeddingModel;

    /**
     * 자기 부서 전용 문서 점수에 곱하는 값 (9일차 실험, 기본 1.0 = 가산점 없음). 볼 수 있는 부서 문서는 언제나 자기 부서 것이라
     * dept가 있는 조각에만 곱하면 됨. 부서 특례(영업 숙박 12만 원 등)가 전사 규정보다 위로 오게 하려는 시도
     */
    private final double ownDeptBoost;

    public SearchService(JdbcTemplate jdbc, TransactionTemplate tx, EmbeddingModel embeddingModel,
                         @org.springframework.beans.factory.annotation.Value("${app.search.own-dept-boost:1.0}") double ownDeptBoost) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.embeddingModel = embeddingModel;
        this.ownDeptBoost = ownDeptBoost;
    }

    public List<Hit> search(String question, AccessScope scope, Options options) {
        return searchDetailed(question, scope, options).hits();
    }

    /** 질문 임베딩을 미리 만들어 둔 경우 (평가에서 같은 질문을 여러 방식으로 돌릴 때 bge-m3를 한 번만 부르려고) */
    public List<Hit> search(String question, float[] queryVector, AccessScope scope, Options options) {
        return searchDetailed(question, queryVector, scope, options).hits();
    }

    public SearchResult searchDetailed(String question, AccessScope scope, Options options) {
        float[] queryVector = options.mode() == Mode.KEYWORD ? null : embeddingModel.embed(question);
        return searchDetailed(question, queryVector, scope, options);
    }

    public SearchResult searchDetailed(String question, float[] queryVector, AccessScope scope, Options options) {
        boolean activeOnly = options.retired() == RetiredPolicy.EXCLUDE;
        int candidates = Math.max(CANDIDATES, options.topK());  // topK가 20보다 커도 잘리지 않게
        List<Row> vector = options.mode() == Mode.KEYWORD ? List.of() : vectorSearch(queryVector, scope, activeOnly, candidates);
        List<Row> keyword = options.mode() == Mode.VECTOR ? List.of() : keywordSearch(question, scope, activeOnly, candidates);
        Double best = vector.isEmpty() ? null : vector.get(0).vectorScore;  // 거리순이라 첫 행이 최고
        return new SearchResult(fuse(vector, keyword, options), best);
    }

    private List<Row> vectorSearch(float[] queryVector, AccessScope scope, boolean activeOnly, int limit) {
        if (queryVector == null || queryVector.length != IngestService.EMBEDDING_DIMENSIONS) {
            throw new IllegalArgumentException("질문 임베딩이 없거나 차원이 다름");
        }
        String v = IngestService.toVectorLiteral(queryVector);
        String sql = "SELECT " + COLUMNS + ", 1 - (c.embedding <=> ?::vector) AS vscore"
                + " FROM chunks c JOIN documents d ON d.id = c.document_id"
                + " WHERE " + AccessScope.SQL_PREDICATE + (activeOnly ? " AND d.status = 'active'" : "")
                + " ORDER BY c.embedding <=> ?::vector, c.id LIMIT ?";  // c.id: 거리가 같을 때 순서 고정
        return tx.execute(status -> {
            // HNSW 인덱스는 가까운 후보를 먼저 뽑고 WHERE로 거름 → 권한 필터 때문에 결과가 k개보다 모자랄 수 있음.
            // pgvector 0.8의 iterative scan: 모자라면 인덱스를 더 훑어서 채움 (순서는 정확하게)
            jdbc.execute("SET LOCAL hnsw.iterative_scan = strict_order");
            return jdbc.query(sql, ROW, v, scope.dept(), v, limit);
        });
    }

    // 메모 (Gemini 검토): visible CTE를 세 번 참조해 구체화되므로 GIN 인덱스를 못 탈 수 있음. 조각 200개에선 문제없음.
    // 문서가 늘면 EXPLAIN ANALYZE로 확인하고, chunks에 직접 @> 조건 + 권한 조건을 거는 형태로 바꿀 것
    private List<Row> keywordSearch(String question, AccessScope scope, boolean activeOnly, int limit) {
        List<String> tokens = KeywordTokenizer.tokenize(question);
        if (tokens.isEmpty()) {
            return List.of();
        }
        // visible: 볼 수 있는 조각만 / df: 토큰마다 그 토큰을 가진 조각 수 / 점수 = 겹친 토큰의 IDF 합
        // (BM25에서 단어 반복 횟수·길이 보정을 뺀 형태. 조각이 짧고 길이가 비슷해서 이 정도로 충분한지 평가로 확인)
        String sql = """
                WITH visible AS (
                    SELECT c.id, c.search_tokens FROM chunks c JOIN documents d ON d.id = c.document_id
                    WHERE %s %s
                ),
                q AS (SELECT DISTINCT unnest(?::text[]) AS tok),
                df AS (
                    SELECT q.tok, count(*) AS n FROM q JOIN visible v ON v.search_tokens @> ARRAY[q.tok] GROUP BY q.tok
                ),
                total AS (SELECT count(*) AS n FROM visible),
                scored AS (
                    SELECT v.id, sum(ln(1 + (total.n - df.n + 0.5) / (df.n + 0.5))) AS score
                    FROM visible v JOIN df ON v.search_tokens @> ARRAY[df.tok] CROSS JOIN total
                    GROUP BY v.id
                )
                SELECT %s, NULL::float8 AS vscore FROM scored s JOIN chunks c ON c.id = s.id JOIN documents d ON d.id = c.document_id
                ORDER BY s.score DESC, c.id LIMIT ?
                """.formatted(AccessScope.SQL_PREDICATE, activeOnly ? "AND d.status = 'active'" : "", COLUMNS);
        return jdbc.query(sql, ROW, scope.dept(), KeywordTokenizer.toPgArray(tokens), limit);
    }

    private List<Hit> fuse(List<Row> vector, List<Row> keyword, Options options) {
        Map<Long, Row> rows = new HashMap<>();
        Map<Long, Integer> vRank = new HashMap<>();
        Map<Long, Integer> kRank = new HashMap<>();
        for (int i = 0; i < vector.size(); i++) {
            rows.putIfAbsent(vector.get(i).chunkId, vector.get(i));
            vRank.put(vector.get(i).chunkId, i + 1);
        }
        for (int i = 0; i < keyword.size(); i++) {
            rows.putIfAbsent(keyword.get(i).chunkId, keyword.get(i));
            kRank.put(keyword.get(i).chunkId, i + 1);
        }
        List<Hit> hits = new ArrayList<>();
        for (Row r : rows.values()) {
            Integer vr = vRank.get(r.chunkId);
            Integer kr = kRank.get(r.chunkId);
            double score = (vr == null ? 0 : 1.0 / (RRF_K + vr)) + (kr == null ? 0 : 1.0 / (RRF_K + kr));
            if (options.retired() == RetiredPolicy.PENALIZE && "retired".equals(r.status)) {
                score *= RETIRED_PENALTY;
            }
            if (r.dept != null) {
                score *= ownDeptBoost;
            }
            hits.add(new Hit(r.chunkId, r.docId, r.title, r.visibility, r.dept, r.status, r.section, r.content, vr, kr,
                    r.vectorScore, score));
        }
        hits.sort(Comparator.comparingDouble(Hit::score).reversed().thenComparingLong(Hit::chunkId));
        return hits.size() > options.topK() ? List.copyOf(hits.subList(0, options.topK())) : List.copyOf(hits);
    }

    private record Row(long chunkId, String docId, String title, String visibility, String dept, String status,
                       String section, String content, Double vectorScore) {
    }

    private static final RowMapper<Row> ROW = (rs, n) -> new Row(rs.getLong("id"), rs.getString("doc_id"),
            rs.getString("title"), rs.getString("visibility"), rs.getString("dept"), rs.getString("status"),
            rs.getString("section"), rs.getString("content"), (Double) rs.getObject("vscore"));
}
