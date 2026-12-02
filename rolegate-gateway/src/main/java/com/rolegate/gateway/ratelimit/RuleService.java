package com.rolegate.gateway.ratelimit;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * 角色限流规则的管理与查询。规则存放在 Redis 中，
 * 保存后下一次请求即可读到新规则，无需重启网关。
 */
public interface RuleService {

    Flux<RateLimitRule> findAll();

    Mono<RateLimitRule> findByRole(String role);

    Mono<Boolean> exists(String role);

    /**
     * 新增规则；角色已存在时返回空 Mono（由调用方转 409）。
     */
    Mono<RateLimitRule> create(RateLimitRule rule);

    /**
     * 保存（新增或覆盖）规则。
     */
    Mono<RateLimitRule> save(RateLimitRule rule);

    /**
     * 删除规则，返回是否删除成功。
     */
    Mono<Boolean> delete(String role);

    /**
     * 清除该角色（或全部角色）当前窗口的计数器，立刻恢复满额。
     */
    Mono<Long> resetCounters(String role);
}
