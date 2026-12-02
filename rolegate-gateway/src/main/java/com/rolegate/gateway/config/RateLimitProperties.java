package com.rolegate.gateway.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.ArrayList;
import java.util.List;

/**
 * 限流相关可配置项。
 *
 * @param roleHeader       从哪个请求头识别角色，默认 X-Role
 * @param anonymousRole    未携带角色头（或为空）时使用的匿名角色标识
 * @param rulesKey         Redis Hash，保存全部角色限流规则
 * @param counterKeyPrefix Redis 计数 key 前缀
 * @param excludePaths     不限流的路径（精确匹配或前缀匹配，前缀以 * 结尾）
 * @param defaults         首次启动写入 Redis 的默认规则，已存在规则不会被覆盖
 */
@Validated
@ConfigurationProperties(prefix = "rolegate.ratelimit")
public record RateLimitProperties(
        String roleHeader,
        String anonymousRole,
        String rulesKey,
        String counterKeyPrefix,
        List<String> excludePaths,
        List<DefaultRule> defaults
) {

    public RateLimitProperties {
        if (roleHeader == null || roleHeader.isBlank()) {
            roleHeader = "X-Role";
        }
        if (anonymousRole == null || anonymousRole.isBlank()) {
            anonymousRole = "anonymous";
        }
        if (rulesKey == null || rulesKey.isBlank()) {
            rulesKey = "rolegate:ratelimit:rules";
        }
        if (counterKeyPrefix == null || counterKeyPrefix.isBlank()) {
            counterKeyPrefix = "rolegate:ratelimit:counter:";
        }
        if (excludePaths == null) {
            excludePaths = new ArrayList<>();
        }
        if (defaults == null) {
            defaults = new ArrayList<>();
        }
    }

    /**
     * 默认角色规则，仅在首次启动时用于初始化 Redis。
     */
    public record DefaultRule(
            @NotBlank String role,
            String description,
            long limit,
            long windowSeconds,
            Boolean enabled
    ) {
        public boolean isEnabled() {
            return enabled == null || enabled;
        }
    }

    /**
     * 启动初始化校验，避免配置写错导致限流失效。
     */
    public void validateDefaults() {
        List<String> roles = new ArrayList<>();
        for (DefaultRule rule : defaults) {
            if (rule.role() == null || rule.role().isBlank()) {
                throw new IllegalStateException("rolegate.ratelimit.defaults 中存在 role 为空的规则");
            }
            if (rule.limit() <= 0) {
                throw new IllegalStateException("角色 " + rule.role() + " 的 limit 必须大于 0");
            }
            if (rule.windowSeconds() <= 0) {
                throw new IllegalStateException("角色 " + rule.role() + " 的 window-seconds 必须大于 0");
            }
            if (roles.contains(rule.role())) {
                throw new IllegalStateException("默认规则中角色重复: " + rule.role());
            }
            roles.add(rule.role());
        }
    }

    public boolean hasExcludedPath(@NotEmpty String path) {
        for (String pattern : excludePaths) {
            if (matches(path, pattern)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 轻量路径匹配，支持三种形式：
     * <ul>
     *     <li>精确匹配：/api/rules</li>
     *     <li>单段通配（结尾 *）：/api/rules* 匹配同前缀的任意路径</li>
     *     <li>多段通配（结尾 **）：/actuator/** 匹配该前缀下任意层级</li>
     * </ul>
     */
    private static boolean matches(String path, String pattern) {
        if (pattern.endsWith("/**")) {
            // /actuator/** 匹配 /actuator 本身及其下任意层级
            String prefix = pattern.substring(0, pattern.length() - 3);
            return path.equals(prefix.substring(0, prefix.length() - 1))
                    || path.startsWith(prefix);
        }
        if (pattern.endsWith("*")) {
            // /api/rules* 匹配同前缀的任意路径
            return path.startsWith(pattern.substring(0, pattern.length() - 1));
        }
        return pattern.equals(path);
    }
}
