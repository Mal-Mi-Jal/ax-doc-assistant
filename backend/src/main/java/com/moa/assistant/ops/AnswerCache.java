package com.moa.assistant.ops;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.time.Duration;
import java.util.Collection;
import java.util.HexFormat;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import com.moa.assistant.answer.AskResult;
import com.moa.assistant.search.AccessScope;

import tools.jackson.databind.json.JsonMapper;

/**
 * 답변 캐시 (CLAUDE.md 원칙 2, plan.md 6장 ②). <b>키에 권한 범위와 문서 버전을 넣는다.</b>
 * <pre>
 * ask:cache:&lt;부서&gt;:p&lt;전사 문서 버전&gt;:d&lt;부서 문서 버전&gt;:&lt;질문 해시&gt;
 * </pre>
 * <ul>
 *   <li>부서가 키에 있으므로 영업팀이 먼저 물어 저장된 답(영업 문서 인용)이 개발팀에게 나갈 수 없다 (캐시를 통한 유출 차단)</li>
 *   <li>한 직원이 볼 수 있는 범위 = 전사 공개 문서 + 자기 부서 문서. 그래서 버전도 그 둘. 문서가 바뀌면 ingest가 그 문서가 속한
 *       범위의 버전을 올림(INCR) → 옛 키는 다시 쓰이지 않고 TTL로 사라짐. "어떤 캐시를 지울지" 찾을 필요가 없고,
 *       인사 문서가 바뀌어도 개발팀 캐시는 그대로 (새 문서가 추가돼 검색 순위가 바뀌는 경우까지 안전하게 덮음)</li>
 *   <li>정확히 같은 질문만 (공백 정리·유니코드 정규화만). 비슷한 질문까지 묶으면 Agent 프로젝트의 캐시 오탐이 다시 생김</li>
 *   <li>ANSWERED·NOT_FOUND만 저장. BLOCKED는 일시적인 모델 실수일 수 있어 24시간 굳히지 않음</li>
 * </ul>
 */
@Component
public class AnswerCache {

    private static final Logger log = LoggerFactory.getLogger(AnswerCache.class);
    static final String VERSION_KEY = "ask:version:";  // ask:version:PUBLIC, ask:version:HR ...

    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final Duration ttl;
    private final boolean enabled;

    public AnswerCache(StringRedisTemplate redis, JsonMapper json,
                       @Value("${app.cache.ttl}") Duration ttl, @Value("${app.cache.enabled}") boolean enabled) {
        this.redis = redis;
        this.json = json;
        this.ttl = ttl;
        this.enabled = enabled;
    }

    public Optional<AskResult> get(AccessScope scope, String question) {
        if (!enabled) {
            return Optional.empty();
        }
        try {
            String v = redis.opsForValue().get(key(scope, question));
            return v == null ? Optional.empty() : Optional.of(json.readValue(v, AskResult.class));
        } catch (RuntimeException e) {
            log.warn("캐시 읽기 실패 → 캐시 없이 진행: {}", e.getMessage());  // Redis가 잠깐 안 돼도 답은 나가야 함
            return Optional.empty();
        }
    }

    public void put(AccessScope scope, String question, AskResult result) {
        if (!enabled || result.status() == AskResult.Status.BLOCKED) {
            return;
        }
        try {
            redis.opsForValue().set(key(scope, question), json.writeValueAsString(result), ttl);  // 만료 꼭 (안 붙이면 계속 쌓임)
        } catch (RuntimeException e) {
            log.warn("캐시 저장 실패: {}", e.getMessage());
        }
    }

    /**
     * 문서가 바뀐 범위의 버전을 올린다 (ingest가 부름). scopes: "PUBLIC" 또는 부서 코드.
     * 바뀐 문서의 <b>옛 범위와 새 범위 둘 다</b> 넘겨야 함 (전사 → 인사 전용으로 옮긴 문서는 전사 캐시도 무효)
     */
    public void bumpVersions(Collection<String> scopes) {
        for (String s : scopes) {
            redis.opsForValue().increment(VERSION_KEY + s);
        }
        if (!scopes.isEmpty()) {
            log.info("답변 캐시 무효화: 범위 {} 버전 올림", scopes);
        }
    }

    String key(AccessScope scope, String question) {
        return "ask:cache:" + scope.dept() + ":p" + version("PUBLIC") + ":d" + version(scope.dept()) + ":" + hash(normalize(question));
    }

    private long version(String scope) {
        String v = redis.opsForValue().get(VERSION_KEY + scope);
        return v == null ? 0 : Long.parseLong(v);
    }

    /** 정확히 같은 질문으로 볼 범위: 앞뒤 공백, 여러 칸 공백, 한글 자모 조합 방식(NFC)만 맞춤 */
    static String normalize(String q) {
        return Normalizer.normalize(q, Normalizer.Form.NFC).strip().replaceAll("\\s+", " ");
    }

    private static String hash(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
