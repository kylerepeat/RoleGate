package com.rolegate.gateway.ratelimit;

/**
 * 一次限流判定的结果。
 *
 * @param status        判定状态
 * @param remaining     当前窗口剩余可用次数（拒绝时为 0，禁用时为 -1）
 * @param retryAfterSec 被拒绝时建议的重试等待秒数；放行时为 0
 * @param limit         命中规则的窗口额度；无规则时为 0
 * @param windowSeconds 命中规则的窗口秒数；无规则时为 0
 */
public record RateLimitDecision(
        Status status,
        long remaining,
        long retryAfterSec,
        long limit,
        long windowSeconds
) {

    public enum Status {
        /** 放行 */
        ALLOWED,
        /** 已超限，拒绝（429） */
        REJECTED,
        /** 角色没有配置规则 */
        NO_RULE,
        /** 规则被禁用，直接放行 */
        DISABLED
    }

    public boolean allowed() {
        return status == Status.ALLOWED || status == Status.DISABLED;
    }

    public static RateLimitDecision noRule(String role) {
        return new RateLimitDecision(Status.NO_RULE, 0L, 0L, 0L, 0L);
    }
}
