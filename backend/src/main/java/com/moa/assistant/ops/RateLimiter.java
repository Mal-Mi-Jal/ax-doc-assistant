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

    /**
     * INCR과 EXPIRE를 Redis 안에서 한 덩어리로 (Lua). 따로 보내면 그 사이 서버가 죽었을 때 만료 없는 키가 영원히 남아
     * 그 사람은 계속 429가 됨. 처음 센 순간에만 만료를 붙인다.
     */
    private static final RedisScript<Long> INCR_WITH_TTL = new DefaultRedisScript<>(
            "local n = redis.call('INCR', KEYS[1]) if n == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]) end return n",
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

    /** 질문 한 번을 센다. 넘으면 429 RATE_LIMITED (retryAfterSeconds = 이 1분 창이 끝날 때까지) */
    public void checkAsk(String employeeId) {
        hit("ask", employeeId, askPerMinute);
    }

    /** 로그인 전에: 이번 1분 동안 실패가 이미 한도에 닿았으면 비밀번호를 보지도 않고 429 (대입 공격 방지) */
    public void checkLoginAllowed(String employeeId) {
        Window w = Window.now();
        String v = redis.opsForValue().get(key("login-fail", employeeId, w));
        if (v != null && Long.parseLong(v) >= loginFailuresPerMinute) {
            throw limited(w);
        }
    }

    /** 로그인 실패 한 번을 센다 */
    public void recordLoginFailure(String employeeId) {
        Window w = Window.now();
        redis.execute(INCR_WITH_TTL, List.of(key("login-fail", employeeId, w)), String.valueOf(w.ttlSeconds()));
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
