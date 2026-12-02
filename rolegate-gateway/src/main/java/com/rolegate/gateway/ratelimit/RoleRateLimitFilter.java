package com.rolegate.gateway.ratelimit;

import com.rolegate.gateway.config.RateLimitProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;

/**
 * 网关层按角色限流的入口过滤器。
 * <ol>
 *     <li>从请求头识别角色，缺省视为匿名角色（按客户端 IP 区分主体）</li>
 *     <li>用角色对应的 Redis 规则做原子计数判定</li>
 *     <li>超限直接返回 429，不再转发到下游服务</li>
 * </ol>
 * 规则实时从 Redis 读取，管理端修改后无需重启即可生效。
 */
@Component
public class RoleRateLimitFilter implements GlobalFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(RoleRateLimitFilter.class);

    static final String HEADER_LIMIT = "X-RateLimit-Limit";
    static final String HEADER_REMAINING = "X-RateLimit-Remaining";
    static final String HEADER_WINDOW = "X-RateLimit-Window-Seconds";
    static final String HEADER_ROLE = "X-RateLimit-Role";
    static final String HEADER_ENABLED = "X-RateLimit-Enabled";

    private final RedisRateLimiter rateLimiter;
    private final RateLimitProperties properties;

    public RoleRateLimitFilter(RedisRateLimiter rateLimiter, RateLimitProperties properties) {
        this.rateLimiter = rateLimiter;
        this.properties = properties;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        String path = request.getURI().getPath();

        // 管理接口、静态页面等不参与限流
        if (properties.hasExcludedPath(path)) {
            return chain.filter(exchange);
        }

        String role = resolveRole(request);
        String subjectKey = resolveSubjectKey(role, request);

        return rateLimiter.check(role, subjectKey)
                .flatMap(decision -> handleDecision(exchange, chain, role, subjectKey, decision))
                // Redis 故障时放行，避免限流组件故障导致整站不可用
                .onErrorResume(e -> {
                    log.warn("限流判定异常，降级放行: role={}, path={}", role, path, e);
                    exchange.getResponse().getHeaders().add(HEADER_ROLE, role);
                    return chain.filter(exchange);
                });
    }

    private Mono<Void> handleDecision(ServerWebExchange exchange, GatewayFilterChain chain,
                                      String role, String subjectKey, RateLimitDecision decision) {
        return switch (decision.status()) {
            case ALLOWED -> {
                addRateLimitHeaders(exchange.getResponse(), role, decision);
                yield chain.filter(exchange);
            }
            case DISABLED -> {
                ServerHttpResponse response = exchange.getResponse();
                response.getHeaders().add(HEADER_ROLE, role);
                response.getHeaders().add(HEADER_ENABLED, "false");
                yield chain.filter(exchange);
            }
            case REJECTED -> reject(exchange, role, decision);
            case NO_RULE -> handleNoRule(exchange, chain, role, subjectKey);
        };
    }

    /**
     * 命名角色没有规则时回退到匿名规则；匿名规则也缺失时返回 503，提示先配置规则。
     */
    private Mono<Void> handleNoRule(ServerWebExchange exchange, GatewayFilterChain chain,
                                    String role, String subjectKey) {
        String anonymous = properties.anonymousRole();
        if (!anonymous.equals(role)) {
            log.debug("角色 {} 未配置限流规则，回退到匿名规则", role);
            return rateLimiter.check(anonymous, subjectKey)
                    .flatMap(fallback -> {
                        if (fallback.status() == RateLimitDecision.Status.NO_RULE) {
                            return serviceUnavailable(exchange, "匿名角色缺少限流规则，请先在管理页面配置");
                        }
                        ServerHttpResponse response = exchange.getResponse();
                        response.getHeaders().add(HEADER_ROLE, anonymous + "(fallback)");
                        if (fallback.status() == RateLimitDecision.Status.REJECTED) {
                            return reject(exchange, anonymous, fallback);
                        }
                        addRateLimitHeaders(response, anonymous, fallback);
                        return chain.filter(exchange);
                    });
        }
        return serviceUnavailable(exchange, "角色 " + role + " 缺少限流规则，请先在管理页面配置");
    }

    private String resolveRole(ServerHttpRequest request) {
        String role = request.getHeaders().getFirst(properties.roleHeader());
        if (role == null || role.isBlank()) {
            return properties.anonymousRole();
        }
        return role.trim();
    }

    /**
     * 匿名角色按客户端 IP 分别计数；其它角色按角色名共享额度。
     */
    private String resolveSubjectKey(String role, ServerHttpRequest request) {
        if (properties.anonymousRole().equals(role)) {
            return role + ":" + clientIp(request);
        }
        return role;
    }

    private String clientIp(ServerHttpRequest request) {
        String forwarded = request.getHeaders().getFirst("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            int comma = forwarded.indexOf(',');
            return comma > 0 ? forwarded.substring(0, comma).trim() : forwarded.trim();
        }
        String realIp = request.getHeaders().getFirst("X-Real-IP");
        if (realIp != null && !realIp.isBlank()) {
            return realIp.trim();
        }
        return request.getRemoteAddress() != null
                ? request.getRemoteAddress().getAddress().getHostAddress()
                : "unknown";
    }

    private void addRateLimitHeaders(ServerHttpResponse response, String role, RateLimitDecision decision) {
        HttpHeaders headers = response.getHeaders();
        headers.add(HEADER_ROLE, role);
        headers.add(HEADER_LIMIT, String.valueOf(decision.limit()));
        headers.add(HEADER_REMAINING, String.valueOf(Math.max(decision.remaining(), 0)));
        headers.add(HEADER_WINDOW, String.valueOf(decision.windowSeconds()));
    }

    private Mono<Void> reject(ServerWebExchange exchange, String role, RateLimitDecision decision) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        response.getHeaders().add(HEADER_ROLE, role);
        response.getHeaders().add(HEADER_LIMIT, String.valueOf(decision.limit()));
        response.getHeaders().add(HEADER_REMAINING, "0");
        response.getHeaders().add(HEADER_WINDOW, String.valueOf(decision.windowSeconds()));
        response.getHeaders().add(HttpHeaders.RETRY_AFTER, String.valueOf(decision.retryAfterSec()));

        String body = """
                {"status":429,"error":"Too Many Requests",\
                "message":"角色 %s 的请求已超过每 %d 秒 %d 次的限制",\
                "role":"%s","retryAfterSec":%d}\
                """.formatted(role, decision.windowSeconds(), decision.limit(),
                role, decision.retryAfterSec());
        DataBuffer buffer = response.bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8));
        return response.writeWith(Mono.just(buffer));
    }

    private Mono<Void> serviceUnavailable(ServerWebExchange exchange, String message) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(HttpStatus.SERVICE_UNAVAILABLE);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        String body = """
                {"status":503,"error":"Service Unavailable","message":"%s"}\
                """.formatted(message);
        DataBuffer buffer = response.bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8));
        return response.writeWith(Mono.just(buffer));
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
