package com.rolegate.gateway.ratelimit;

import com.rolegate.gateway.config.RateLimitProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RoleRateLimitFilterTest {

    @Mock
    private RedisRateLimiter rateLimiter;
    @Mock
    private GatewayFilterChain chain;

    private RateLimitProperties properties;
    private RoleRateLimitFilter filter;

    @BeforeEach
    void setUp() {
        properties = new RateLimitProperties(
                "X-Role", "anonymous", "rolegate:ratelimit:rules",
                "rolegate:ratelimit:counter:",
                List.of("/api/rules*", "/actuator/**"), List.of());
        filter = new RoleRateLimitFilter(rateLimiter, properties);
        lenient().when(chain.filter(any())).thenReturn(Mono.empty());
    }

    @Test
    void missingRoleHeaderIsTreatedAsAnonymousWithIpSubject() {
        MockServerWebExchange exchange = exchange(
                MockServerHttpRequest.get("/app/api/echo"));
        when(rateLimiter.check(eq("anonymous"), eq("anonymous:127.0.0.1")))
                .thenReturn(Mono.just(allowed(5, 4, 10)));

        filter.filter(exchange, chain).block();

        verify(rateLimiter).check("anonymous", "anonymous:127.0.0.1");
        verify(chain).filter(exchange);
        assertThat(exchange.getResponse().getHeaders().getFirst(RoleRateLimitFilter.HEADER_ROLE))
                .isEqualTo("anonymous");
        assertThat(exchange.getResponse().getHeaders().getFirst(RoleRateLimitFilter.HEADER_REMAINING))
                .isEqualTo("4");
    }

    @Test
    void explicitRoleHeaderIsUsedAsRoleAndSubject() {
        MockServerWebExchange exchange = exchange(
                MockServerHttpRequest.get("/app/api/echo")
                        .header("X-Role", "member")
                        );
        when(rateLimiter.check("member", "member"))
                .thenReturn(Mono.just(allowed(60, 59, 10)));

        filter.filter(exchange, chain).block();

        verify(rateLimiter).check("member", "member");
        verify(chain).filter(exchange);
        assertThat(exchange.getResponse().getHeaders().getFirst(RoleRateLimitFilter.HEADER_LIMIT))
                .isEqualTo("60");
    }

    @Test
    void blankRoleHeaderFallsBackToAnonymous() {
        MockServerWebExchange exchange = exchange(
                MockServerHttpRequest.get("/app/api/echo")
                        .header("X-Role", "   ")
                        );
        when(rateLimiter.check(eq("anonymous"), any()))
                .thenReturn(Mono.just(allowed(5, 5, 10)));

        filter.filter(exchange, chain).block();

        verify(rateLimiter).check(eq("anonymous"), eq("anonymous:127.0.0.1"));
    }

    @Test
    void rejectedDecisionReturns429AndDoesNotCallChain() {
        MockServerWebExchange exchange = exchange(
                MockServerHttpRequest.get("/app/api/echo")
                        .header("X-Role", "anonymous")
                        );
        when(rateLimiter.check(eq("anonymous"), any()))
                .thenReturn(Mono.just(rejected(5, 10, 8)));

        filter.filter(exchange, chain).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(exchange.getResponse().getHeaders().getContentType())
                .isEqualTo(MediaType.APPLICATION_JSON);
        assertThat(exchange.getResponse().getHeaders().getFirst(HttpHeaders.RETRY_AFTER))
                .isEqualTo("8");
        assertThat(exchange.getResponse().getHeaders().getFirst(RoleRateLimitFilter.HEADER_REMAINING))
                .isEqualTo("0");
        verify(chain, never()).filter(any());
    }

    @Test
    void rejectedBodyContainsRoleAndQuota() {
        MockServerWebExchange exchange = exchange(
                MockServerHttpRequest.get("/app/api/echo"));
        when(rateLimiter.check(eq("anonymous"), any()))
                .thenReturn(Mono.just(rejected(5, 10, 3)));

        filter.filter(exchange, chain).block();

        String body = exchange.getResponse().getBodyAsString().block();
        assertThat(body).contains("429").contains("anonymous").contains("Too Many Requests");
    }

    @Test
    void excludedManagementPathBypassesRateLimiter() {
        MockServerWebExchange exchange = exchange(
                MockServerHttpRequest.get("/api/rules"));

        filter.filter(exchange, chain).block();

        verify(rateLimiter, never()).check(any(), any());
        verify(chain).filter(exchange);
    }

    @Test
    void excludedActuatorPrefixBypassesRateLimiter() {
        MockServerWebExchange exchange = exchange(
                MockServerHttpRequest.get("/actuator/health"));

        filter.filter(exchange, chain).block();

        verify(rateLimiter, never()).check(any(), any());
    }

    @Test
    void disabledRulePassesThroughWithoutQuotaHeaders() {
        MockServerWebExchange exchange = exchange(
                MockServerHttpRequest.get("/app/api/echo")
                        .header("X-Role", "vip")
                        );
        when(rateLimiter.check("vip", "vip"))
                .thenReturn(Mono.just(new RateLimitDecision(
                        RateLimitDecision.Status.DISABLED, -1, 0, 99, 10)));

        filter.filter(exchange, chain).block();

        verify(chain).filter(exchange);
        assertThat(exchange.getResponse().getHeaders().getFirst(RoleRateLimitFilter.HEADER_ENABLED))
                .isEqualTo("false");
        assertThat(exchange.getResponse().getHeaders().getFirst(RoleRateLimitFilter.HEADER_LIMIT))
                .isNull();
    }

    @Test
    void unknownNamedRoleFallsBackToAnonymousRule() {
        MockServerWebExchange exchange = exchange(
                MockServerHttpRequest.get("/app/api/echo")
                        .header("X-Role", "ghost")
                        );
        when(rateLimiter.check("ghost", "ghost"))
                .thenReturn(Mono.just(new RateLimitDecision(
                        RateLimitDecision.Status.NO_RULE, 0, 0, 0, 0)));
        when(rateLimiter.check("anonymous", "ghost"))
                .thenReturn(Mono.just(allowed(5, 3, 10)));

        filter.filter(exchange, chain).block();

        verify(rateLimiter).check("ghost", "ghost");
        verify(rateLimiter).check("anonymous", "ghost");
        verify(chain).filter(exchange);
        assertThat(exchange.getResponse().getHeaders().getFirst(RoleRateLimitFilter.HEADER_ROLE))
                .isEqualTo("anonymous(fallback)");
    }

    @Test
    void anonymousWithoutRuleReturns503() {
        MockServerWebExchange exchange = exchange(
                MockServerHttpRequest.get("/app/api/echo"));
        when(rateLimiter.check(eq("anonymous"), any()))
                .thenReturn(Mono.just(new RateLimitDecision(
                        RateLimitDecision.Status.NO_RULE, 0, 0, 0, 0)));

        filter.filter(exchange, chain).block();

        assertThat(exchange.getResponse().getStatusCode())
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        verify(chain, never()).filter(any());
    }

    @Test
    void unknownRoleFallbackAlsoRejectsWith429WhenAnonymousQuotaExhausted() {
        MockServerWebExchange exchange = exchange(
                MockServerHttpRequest.get("/app/api/echo")
                        .header("X-Role", "ghost")
                        );
        when(rateLimiter.check("ghost", "ghost"))
                .thenReturn(Mono.just(new RateLimitDecision(
                        RateLimitDecision.Status.NO_RULE, 0, 0, 0, 0)));
        when(rateLimiter.check("anonymous", "ghost"))
                .thenReturn(Mono.just(rejected(5, 10, 6)));

        filter.filter(exchange, chain).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        verify(chain, never()).filter(any());
    }

    @Test
    void redisFailureFailsOpenAndStillForwardsRequest() {
        MockServerWebExchange exchange = exchange(
                MockServerHttpRequest.get("/app/api/echo")
                        .header("X-Role", "member")
                        );
        when(rateLimiter.check("member", "member"))
                .thenReturn(Mono.error(new RuntimeException("redis down")));

        filter.filter(exchange, chain).block();

        verify(chain).filter(exchange);
        assertThat(exchange.getResponse().getStatusCode()).isNull();
    }

    @Test
    void forwardedForHeaderIsPreferredForAnonymousIp() {
        MockServerWebExchange exchange = exchange(
                MockServerHttpRequest.get("/app/api/echo")
                        .header("X-Forwarded-For", "203.0.113.7, 10.0.0.1")
                        );
        when(rateLimiter.check(eq("anonymous"), eq("anonymous:203.0.113.7")))
                .thenReturn(Mono.just(allowed(5, 5, 10)));

        filter.filter(exchange, chain).block();

        verify(rateLimiter).check("anonymous", "anonymous:203.0.113.7");
    }

    @Test
    void filterRunsAtHighestPrecedence() {
        assertThat(filter.getOrder()).isEqualTo(Integer.MIN_VALUE);
    }

    private MockServerWebExchange exchange(MockServerHttpRequest.BaseBuilder<?> builder) {
        MockServerHttpRequest request = builder
                .remoteAddress(new InetSocketAddress("127.0.0.1", 54321))
                .build();
        return MockServerWebExchange.from(request);
    }

    private RateLimitDecision allowed(long limit, long remaining, long window) {
        return new RateLimitDecision(RateLimitDecision.Status.ALLOWED,
                remaining, 0, limit, window);
    }

    private RateLimitDecision rejected(long limit, long window, long retryAfter) {
        return new RateLimitDecision(RateLimitDecision.Status.REJECTED,
                0, retryAfter, limit, window);
    }
}
