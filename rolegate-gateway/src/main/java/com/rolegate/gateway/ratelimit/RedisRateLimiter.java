package com.rolegate.gateway.ratelimit;

import com.rolegate.gateway.config.RateLimitProperties;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.List;

/**
 * 基于 Redis + Lua 的固定窗口限流器。
 * 规则与计数都在 Redis：规则改完无需重启，计数原子自增不会超发。
 * 注意显式指定 bean 名，避免与 Spring Cloud Gateway 内置的 redisRateLimiter 冲突。
 */
@Component("roleBasedRedisRateLimiter")
public class RedisRateLimiter {

    /** 计数 key 比窗口多保留几秒，避免边界时刻 key 提前过期。 */
    private static final long TTL_EXTRA_SECONDS = 2L;

    private final ReactiveStringRedisTemplate redisTemplate;
    private final RedisScript<List> script;
    private final RateLimitProperties properties;

    public RedisRateLimiter(ReactiveStringRedisTemplate redisTemplate,
                            RedisScript<List> rateLimitScript,
                            RateLimitProperties properties) {
        this.redisTemplate = redisTemplate;
        this.script = rateLimitScript;
        this.properties = properties;
    }

    /**
     * 对一个限流主体做判定。
     *
     * @param role       角色标识，用于在规则 Hash 中查规则
     * @param subjectKey 限流主体 key，匿名角色为 anonymous:{ip}，命名角色为 role 本身
     */
    public Mono<RateLimitDecision> check(String role, String subjectKey) {
        long now = Instant.now().getEpochSecond();

        return redisTemplate.execute(
                        script,
                        List.of(properties.rulesKey()),
                        List.of(
                                role,
                                properties.counterKeyPrefix(),
                                subjectKey,
                                String.valueOf(now),
                                String.valueOf(TTL_EXTRA_SECONDS)))
                .next()
                .map(this::toDecision);
    }

    private RateLimitDecision toDecision(Object result) {
        if (!(result instanceof List<?> raw) || raw.size() < 5) {
            throw new IllegalStateException("限流脚本返回格式异常: " + result);
        }
        int statusCode = toLong(raw.get(0)).intValue();
        long remaining = toLong(raw.get(1));
        long retryAfter = toLong(raw.get(2));
        long limit = toLong(raw.get(3));
        long windowSeconds = toLong(raw.get(4));

        RateLimitDecision.Status status = switch (statusCode) {
            case 0 -> RateLimitDecision.Status.ALLOWED;
            case 1 -> RateLimitDecision.Status.REJECTED;
            case 2 -> RateLimitDecision.Status.NO_RULE;
            case 3 -> RateLimitDecision.Status.DISABLED;
            default -> throw new IllegalStateException("未知限流状态码: " + statusCode);
        };
        return new RateLimitDecision(status, remaining, retryAfter, limit, windowSeconds);
    }

    private static Long toLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        return Long.parseLong(String.valueOf(value));
    }
}
