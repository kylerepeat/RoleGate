package com.rolegate.gateway.ratelimit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rolegate.gateway.config.RateLimitProperties;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;

@Service
public class RedisRuleService implements RuleService {

    private final ReactiveStringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final RateLimitProperties properties;

    public RedisRuleService(ReactiveStringRedisTemplate redisTemplate,
                            ObjectMapper objectMapper,
                            RateLimitProperties properties) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    @Override
    public Flux<RateLimitRule> findAll() {
        return redisTemplate.<String, String>opsForHash()
                .entries(properties.rulesKey())
                .map(Map.Entry::getValue)
                .map(this::deserialize)
                .sort((a, b) -> a.role().compareToIgnoreCase(b.role()));
    }

    @Override
    public Mono<RateLimitRule> findByRole(String role) {
        return redisTemplate.<String, String>opsForHash()
                .get(properties.rulesKey(), role)
                .map(this::deserialize);
    }

    @Override
    public Mono<Boolean> exists(String role) {
        return redisTemplate.<String, String>opsForHash()
                .hasKey(properties.rulesKey(), role);
    }

    @Override
    public Mono<RateLimitRule> create(RateLimitRule rule) {
        return exists(rule.role())
                .flatMap(exists -> Boolean.TRUE.equals(exists)
                        ? Mono.<RateLimitRule>empty()
                        : save(rule));
    }

    @Override
    public Mono<RateLimitRule> save(RateLimitRule rule) {
        return redisTemplate.<String, String>opsForHash()
                .put(properties.rulesKey(), rule.role(), serialize(rule))
                .thenReturn(rule);
    }

    @Override
    public Mono<Boolean> delete(String role) {
        return redisTemplate.<String, String>opsForHash()
                .remove(properties.rulesKey(), role)
                .map(removed -> removed > 0);
    }

    @Override
    public Mono<Long> resetCounters(String role) {
        String pattern = role == null || role.isBlank()
                ? properties.counterKeyPrefix() + "*"
                : properties.counterKeyPrefix() + role + ":*";
        ScanOptions options = ScanOptions.scanOptions().match(pattern).count(200).build();
        return redisTemplate.scan(options)
                .collectList()
                .flatMap(keys -> keys.isEmpty()
                        ? Mono.just(0L)
                        : redisTemplate.delete(Flux.fromIterable(keys)));
    }

    private String serialize(RateLimitRule rule) {
        try {
            return objectMapper.writeValueAsString(rule);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("限流规则序列化失败: " + rule.role(), e);
        }
    }

    private RateLimitRule deserialize(String json) {
        try {
            return objectMapper.readValue(json, RateLimitRule.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("限流规则反序列化失败: " + json, e);
        }
    }
}
