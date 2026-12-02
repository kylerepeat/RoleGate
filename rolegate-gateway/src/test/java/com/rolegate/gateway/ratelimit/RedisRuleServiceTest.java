package com.rolegate.gateway.ratelimit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rolegate.gateway.config.RateLimitProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.ReactiveHashOperations;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.ScanOptions;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RedisRuleServiceTest {

    private static final String RULES_KEY = "rolegate:ratelimit:rules";

    @Mock
    private ReactiveStringRedisTemplate redisTemplate;
    @Mock
    private ReactiveHashOperations<String, String, String> hashOps;

    private ObjectMapper objectMapper;
    private RateLimitProperties properties;
    private RedisRuleService service;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        properties = new RateLimitProperties(
                "X-Role", "anonymous", RULES_KEY,
                "rolegate:ratelimit:counter:", List.of(), List.of());
        service = new RedisRuleService(redisTemplate, objectMapper, properties);
        lenient().when(redisTemplate.<String, String>opsForHash()).thenReturn(hashOps);
    }

    @Test
    void findByRoleDeserializesStoredJson() {
        when(hashOps.get(RULES_KEY, "member"))
                .thenReturn(Mono.just(RuleFixture.memberJson(objectMapper)));

        StepVerifier.create(service.findByRole("member"))
                .assertNext(rule -> {
                    assertThat(rule.role()).isEqualTo("member");
                    assertThat(rule.limit()).isEqualTo(60);
                    assertThat(rule.windowSeconds()).isEqualTo(10);
                    assertThat(rule.enabled()).isTrue();
                    assertThat(rule.description()).contains("会员");
                })
                .verifyComplete();
        verify(hashOps).get(RULES_KEY, "member");
    }

    @Test
    void findByRoleReturnsEmptyWhenMissing() {
        when(hashOps.get(RULES_KEY, "ghost")).thenReturn(Mono.empty());

        StepVerifier.create(service.findByRole("ghost"))
                .verifyComplete();
    }

    @Test
    void findAllReturnsRulesSortedByRole() {
        when(hashOps.entries(RULES_KEY)).thenReturn(Flux.just(
                Map.entry("user", RuleFixture.userJson(objectMapper)),
                Map.entry("anonymous", RuleFixture.anonymousJson(objectMapper)),
                Map.entry("member", RuleFixture.memberJson(objectMapper))));

        StepVerifier.create(service.findAll().map(RateLimitRule::role))
                .expectNext("anonymous", "member", "user")
                .verifyComplete();
    }

    @Test
    void createSavesWhenRoleDoesNotExist() {
        RateLimitRule vip = new RateLimitRule("vip", "VIP", 100, 10, true);
        when(hashOps.hasKey(RULES_KEY, "vip")).thenReturn(Mono.just(false));
        when(hashOps.put(eq(RULES_KEY), eq("vip"), any(String.class))).thenReturn(Mono.just(true));

        StepVerifier.create(service.create(vip))
                .assertNext(saved -> assertThat(saved.role()).isEqualTo("vip"))
                .verifyComplete();
    }

    @Test
    void createReturnsEmptyWhenRoleAlreadyExists() {
        RateLimitRule member = RuleFixture.member();
        when(hashOps.hasKey(RULES_KEY, "member")).thenReturn(Mono.just(true));

        StepVerifier.create(service.create(member))
                .verifyComplete();
        verify(hashOps, never()).put(any(), any(), any());
    }

    @Test
    void existsDelegatesToHash() {
        when(hashOps.hasKey(RULES_KEY, "anonymous")).thenReturn(Mono.just(true));

        StepVerifier.create(service.exists("anonymous"))
                .expectNext(true)
                .verifyComplete();
    }

    @Test
    void deleteReturnsTrueWhenHashFieldRemoved() {
        when(hashOps.remove(RULES_KEY, "ghost")).thenReturn(Mono.just(1L));

        StepVerifier.create(service.delete("ghost"))
                .expectNext(true)
                .verifyComplete();
    }

    @Test
    void deleteReturnsFalseWhenRoleMissing() {
        when(hashOps.remove(RULES_KEY, "ghost")).thenReturn(Mono.just(0L));

        StepVerifier.create(service.delete("ghost"))
                .expectNext(false)
                .verifyComplete();
    }

    @Test
    void saveSerializesRuleAsJson() {
        RateLimitRule rule = new RateLimitRule("vip", "VIP", 42, 15, false);
        when(hashOps.put(eq(RULES_KEY), eq("vip"), any(String.class)))
                .thenAnswer(invocation -> {
                    String json = invocation.getArgument(2);
                    RateLimitRule parsed = objectMapper.readValue(json, RateLimitRule.class);
                    assertThat(parsed.limit()).isEqualTo(42);
                    assertThat(parsed.windowSeconds()).isEqualTo(15);
                    assertThat(parsed.enabled()).isFalse();
                    return Mono.just(true);
                });

        StepVerifier.create(service.save(rule))
                .expectNext(rule)
                .verifyComplete();
    }

    @Test
    void resetCountersReturnsZeroWhenNoKeysMatch() {
        when(redisTemplate.scan(any(ScanOptions.class)))
                .thenReturn(Flux.empty());

        StepVerifier.create(service.resetCounters("anonymous"))
                .expectNext(0L)
                .verifyComplete();
    }

    @Test
    void resetCountersDeletesMatchedKeys() {
        when(redisTemplate.scan(any(ScanOptions.class)))
                .thenReturn(Flux.just(
                        "rolegate:ratelimit:counter:member:100",
                        "rolegate:ratelimit:counter:member:110"));
        when(redisTemplate.delete(any(reactor.core.publisher.Flux.class))).thenReturn(Mono.just(2L));

        StepVerifier.create(service.resetCounters("member"))
                .expectNext(2L)
                .verifyComplete();
    }

    @Test
    void resetAllCountersUsesWildcardPattern() {
        when(redisTemplate.scan(any(ScanOptions.class)))
                .thenReturn(Flux.just("rolegate:ratelimit:counter:user:100"));
        when(redisTemplate.delete(any(reactor.core.publisher.Flux.class))).thenReturn(Mono.just(1L));

        StepVerifier.create(service.resetCounters(null))
                .expectNext(1L)
                .verifyComplete();
    }

    /** 测试夹具，集中构造规则与对应 JSON。 */
    private static final class RuleFixture {
        static RateLimitRule member() {
            return new RateLimitRule("member", "会员用户", 60, 10, true);
        }

        static String memberJson(ObjectMapper mapper) {
            return json(mapper, member());
        }

        static String userJson(ObjectMapper mapper) {
            return json(mapper, new RateLimitRule("user", "普通登录用户", 20, 10, true));
        }

        static String anonymousJson(ObjectMapper mapper) {
            return json(mapper, new RateLimitRule("anonymous", "匿名用户", 5, 10, true));
        }

        static String json(ObjectMapper mapper, RateLimitRule rule) {
            try {
                return mapper.writeValueAsString(rule);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
