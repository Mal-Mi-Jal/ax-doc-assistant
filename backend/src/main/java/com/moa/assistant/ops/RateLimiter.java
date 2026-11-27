package com.moa.assistant.ops;

import java.time.Instant;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.moa.assistant.api.ApiException;

/**
 * Redis 사용량 제한 (plan.md 5장, 8일차). 1분 창(fixed window): 키 rate:&lt;종류&gt;:&lt;아이디&gt;:&lt;분 번호&gt;.
 * 서버가 여러 대여도 같은 Redis를 보므로 같이 센다 (Agent 프로젝트의 메모리 제한은 재시작하면 초기화되고 서버마다 따로였음).
 */
@Component
public class RateLimiter {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(RateLimiter.class);

    /**
     * INCR과 EXPIRE를 Redis 안에서 한 덩어리로 (Lua). 따로 보내면 그 사이 서버가 죽었을 때 만료 없는 키가 영원히 남아
     * 그 사람은 계속 429가 됨. 처음 센 순간에만 만료를 붙인다.
     */
    private static final RedisScript<Long> INCR_WITH_TTL = new DefaultRedisScript<>(
            // TTL < 0(만료 없음)이면 다시 붙임: 어떤 이유로든 만료 없는 키가 남아도 스스로 복구 (Gemini 검토 LOW)
            "local n = redis.call('INCR', KEYS[1]) "
                    + "if n == 1 or redis.call('TTL', KEYS[1]) < 0 then redis.call('EXPIRE', KEYS[1], ARGV[1]) end return n",
            Long.class);

    private final StringRedisTemplate redis;
    private final int askPerMinute;
    private final int loginFailuresPerMinute;

    public RateLimiter(StringRedisTemplate redis,
                       @Value("${app.rate-limit.ask-per-minute}") int askPerMinute,
                       @Value("${app.rate-limit.login-failures-per-minute}") int loginFailuresPerMinute) {
        this.redis = redis;
        this.askPerMinute = askPerMinute;
        this.loginFailuresPerMinute = loginFailuresPerMinute;
    }

    /**
     * 질문 한 번을 센다. 넘으면 429 RATE_LIMITED (retryAfterSeconds = 이 1분 창이 끝날 때까지).
     * <b>Redis가 안 되면 통과(fail-open)</b>하고 경고만: 사용량 제한은 보호 장치일 뿐이라, 잠깐의 Redis 장애로 답변 전체가 500이 되면 안 됨
     * (AnswerCache도 같은 정책. Gemini 검토 HIGH: 예전엔 여기서 먼저 500이 나서 캐시 쪽 대비가 소용없었음)
     */
    public void checkAsk(String employeeId) {
        try {
            hit("ask", employeeId, askPerMinute);
        } catch (RateLimitedException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("사용량 제한 확인 실패(Redis) → 이번 질문은 통과: {}", e.getMessage());
        }
    }

    /**
     * 로그인 시도를 <b>비밀번호를 보기 전에</b> 센다. 한도를 넘으면 429. 성공하면 {@link #loginSucceeded}로 초기화.
     * 먼저 세야 동시에 여러 요청을 보내도 BCrypt까지 가는 건 한도만큼뿐 (Gemini 검토 MEDIUM: 예전엔 확인과 기록 사이에 BCrypt가 끼어 있어 동시 요청이 다 통과).
     * Redis가 안 되면 실패 그대로(fail-closed): 로그인은 어차피 refresh 토큰을 Redis에 저장해야 해서 Redis 없이는 못 함
     */
    public void beginLoginAttempt(String employeeId) {
        hit("login-fail", employeeId, loginFailuresPerMinute);
    }

    /** 로그인 성공: 이 아이디의 이번 창 카운트를 지움 (실패만 쌓이게) */
    public void loginSucceeded(String employeeId) {
        try {
            redis.delete(key("login-fail", employeeId, Window.now()));
        } catch (RuntimeException e) {
            log.warn("로그인 카운트 초기화 실패: {}", e.getMessage());
        }
    }

    private void hit(String kind, String id, int limit) {
        Window w = Window.now();
        Long n = redis.execute(INCR_WITH_TTL, List.of(key(kind, id, w)), String.valueOf(w.ttlSeconds()));
        if (n != null && n > limit) {
            throw limited(w);
        }
    }

    private static String key(String kind, String id, Window w) {
        return "rate:" + kind + ":" + id + ":" + w.minute();
    }

    private static ApiException limited(Window w) {
        return new RateLimitedException(w.secondsLeft());
    }

    /** 1분 창. 만료는 창이 끝나고도 몇 초 여유를 둠 (시계가 조금 어긋나도 일찍 사라지지 않게) */
    record Window(long minute, int secondsLeft) {
        static Window now() {
            long epoch = Instant.now().getEpochSecond();
            return new Window(epoch / 60, (int) (60 - epoch % 60));
        }

        int ttlSeconds() {
            return secondsLeft + 5;
        }
    }

    /** docs/api.md 0-1장: 429일 때만 error 안에 retryAfterSeconds */
    public static class RateLimitedException extends ApiException {
        private final int retryAfterSeconds;

        RateLimitedException(int retryAfterSeconds) {
            super(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "요청이 너무 많아요. 잠시 후 다시 시도해 주세요.");
            this.retryAfterSeconds = retryAfterSeconds;
        }

        public int retryAfterSeconds() {
            return retryAfterSeconds;
        }
    }
}
