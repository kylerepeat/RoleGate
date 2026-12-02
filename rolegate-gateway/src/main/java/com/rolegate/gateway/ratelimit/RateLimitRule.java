package com.rolegate.gateway.ratelimit;

/**
 * 一个角色的限流规则。规则以 JSON 形式存在 Redis Hash 的 field 中，
 * 管理端修改后立即生效，限流脚本每次请求实时读取。
 *
 * @param role          角色标识（anonymous / user / member / 后续扩展角色）
 * @param description   角色说明，仅用于页面展示
 * @param limit         时间窗口内允许的最大请求数
 * @param windowSeconds 时间窗口大小（秒），固定窗口算法
 * @param enabled       是否启用；false 表示该角色完全放行
 */
public record RateLimitRule(
        String role,
        String description,
        long limit,
        long windowSeconds,
        boolean enabled
) {
}
