package com.rolegate.gateway.ratelimit;

/**
 * 固定窗口相关的纯函数工具，与 Lua 脚本内的分桶逻辑保持一致：
 * bucketStart = floor(now / window) * window。
 */
public final class FixedWindowKeys {

    private FixedWindowKeys() {
    }

    /**
     * 计算给定时刻所属固定窗口的起点（秒）。
     */
    public static long bucketStart(long nowEpochSecond, long windowSeconds) {
        if (windowSeconds <= 0) {
            throw new IllegalArgumentException("windowSeconds 必须大于 0");
        }
        return Math.floorDiv(nowEpochSecond, windowSeconds) * windowSeconds;
    }

    /**
     * 计算超限时距离当前窗口结束的等待秒数，最小为 1。
     */
    public static long retryAfter(long nowEpochSecond, long windowSeconds) {
        long start = bucketStart(nowEpochSecond, windowSeconds);
        long remaining = windowSeconds - (nowEpochSecond - start);
        return Math.max(1, remaining);
    }

    /**
     * 拼接计数器 key：前缀 + 主体 + ":" + 窗口起点。
     */
    public static String counterKey(String prefix, String subject,
                                    long nowEpochSecond, long windowSeconds) {
        return prefix + subject + ":" + bucketStart(nowEpochSecond, windowSeconds);
    }
}
