package com.rolegate.gateway.ratelimit;

import com.rolegate.gateway.config.RateLimitProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RedisRateLimiterTest {

    @Mock
    private ReactiveStringRedisTemplate redisTemplate;
    @Mock
    private RedisScript<List> script;

    private RateLimitProperties properties;
    private RedisRateLimiter limiter;

    @BeforeEach
    void setUp() {
        properties = new RateLimitProperties(
                "X-Role", "anonymous", "rolegate:ratelimit:rules",
                "rolegate:ratelimit:counter:", List.of(), List.of());
        limiter = new RedisRateLimiter(redisTemplate, script, properties);
    }

    @Test
    @SuppressWarnings("unchecked")
    void allowedResponseMapsToAllowedDecision() {
        when(redisTemplate.execute(any(RedisScript.class), any(List.class), any(List.class)))
                .thenReturn(Flux.just(List.of(0L, 4L, 0L, 5L, 10L)));

        StepVerifier.create(limiter.check("anonymous", "anonymous:127.0.0.1"))
                .assertNext(decision -> {
                    assertThat(decision.status()).isEqualTo(RateLimitDecision.Status.ALLOWED);
                    assertThat(decision.allowed()).isTrue();
                    assertThat(decision.remaining()).isEqualTo(4);
                    assertThat(decision.limit()).isEqualTo(5);
                    assertThat(decision.windowSeconds()).isEqualTo(10);
                    assertThat(decision.retryAfterSec()).isZero();
                })
                .verifyComplete();
    }

    @Test
    @SuppressWarnings("unchecked")
    void rejectedResponseMapsToRejectedDecision() {
        when(redisTemplate.execute(any(RedisScript.class), any(List.class), any(List.class)))
                .thenReturn(Flux.just(List.of(1L, 0L, 7L, 5L, 10L)));

        StepVerifier.create(limiter.check("anonymous", "anonymous:127.0.0.1"))
                .assertNext(decision -> {
                    assertThat(decision.status()).isEqualTo(RateLimitDecision.Status.REJECTED);
                    assertThat(decision.allowed()).isFalse();
                    assertThat(decision.remaining()).isZero();
                    assertThat(decision.retryAfterSec()).isEqualTo(7);
                    assertThat(decision.limit()).isEqualTo(5);
                })
                .verifyComplete();
    }

    @Test
    @SuppressWarnings("unchecked")
    void noRuleResponseMapsToNoRuleDecision() {
        when(redisTemplate.execute(any(RedisScript.class), any(List.class), any(List.class)))
                .thenReturn(Flux.just(List.of(2L, 0L, 0L, 0L, 0L)));

        StepVerifier.create(limiter.check("ghost", "ghost"))
                .assertNext(decision ->
                        assertThat(decision.status()).isEqualTo(RateLimitDecision.Status.NO_RULE))
                .verifyComplete();
    }

    @Test
    @SuppressWarnings("unchecked")
    void disabledResponseMapsToDisabledDecision() {
        when(redisTemplate.execute(any(RedisScript.class), any(List.class), any(List.class)))
                .thenReturn(Flux.just(List.of(3L, -1L, 0L, 99L, 10L)));

        StepVerifier.create(limiter.check("member", "member"))
                .assertNext(decision -> {
                    assertThat(decision.status()).isEqualTo(RateLimitDecision.Status.DISABLED);
                    assertThat(decision.allowed()).isTrue();
                    assertThat(decision.limit()).isEqualTo(99);
                })
                .verifyComplete();
    }

    @Test
    @SuppressWarnings("unchecked")
    void integerPayloadsAreAlsoAccepted() {
        when(redisTemplate.execute(any(RedisScript.class), any(List.class), any(List.class)))
                .thenReturn(Flux.just(List.of(0, 19, 0, 20, 10)));

        StepVerifier.create(limiter.check("user", "user"))
                .assertNext(decision -> {
                    assertThat(decision.status()).isEqualTo(RateLimitDecision.Status.ALLOWED);
                    assertThat(decision.remaining()).isEqualTo(19);
                    assertThat(decision.limit()).isEqualTo(20);
                })
                .verifyComplete();
    }

    @Test
    @SuppressWarnings("unchecked")
    void malformedScriptResponseRaisesError() {
        when(redisTemplate.execute(any(RedisScript.class), any(List.class), any(List.class)))
                .thenReturn(Flux.just(List.of(0L, 1L)));

        StepVerifier.create(limiter.check("user", "user"))
                .expectError(IllegalStateException.class)
                .verify();
    }

    @Test
    @SuppressWarnings("unchecked")
    void unknownStatusCodeRaisesError() {
        when(redisTemplate.execute(any(RedisScript.class), any(List.class), any(List.class)))
                .thenReturn(Flux.just(List.of(99L, 0L, 0L, 5L, 10L)));

        StepVerifier.create(limiter.check("user", "user"))
                .expectError(IllegalStateException.class)
                .verify();
    }

    @Test
    @SuppressWarnings("unchecked")
    void scriptInvocationPassesRulesKeyAndSubjectArguments() {
        when(redisTemplate.execute(any(RedisScript.class), any(List.class), any(List.class)))
                .thenReturn(Flux.just(List.of(0L, 4L, 0L, 5L, 10L)));

        limiter.check("anonymous", "anonymous:10.0.0.8").block();

        ArgumentCaptor<List<String>> keysCaptor = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<List<String>> argsCaptor = ArgumentCaptor.forClass(List.class);
        org.mockito.Mockito.verify(redisTemplate)
                .execute(eq(script), keysCaptor.capture(), argsCaptor.capture());

        List<String> keys = keysCaptor.getValue();
        assertThat(keys).containsExactly("rolegate:ratelimit:rules");

        List<String> args = argsCaptor.getValue();
        assertThat(args).hasSize(5);
        assertThat(args.get(0)).isEqualTo("anonymous");
        assertThat(args.get(1)).isEqualTo("rolegate:ratelimit:counter:");
        assertThat(args.get(2)).isEqualTo("anonymous:10.0.0.8");
        assertThat(Long.parseLong(args.get(3))).isPositive();
        assertThat(args.get(4)).isEqualTo("2");
    }
}
