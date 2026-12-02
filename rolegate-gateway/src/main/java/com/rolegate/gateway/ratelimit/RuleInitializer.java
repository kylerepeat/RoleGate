package com.rolegate.gateway.ratelimit;

import com.rolegate.gateway.config.RateLimitProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 首次启动时把默认角色规则写入 Redis；Redis 中已存在的规则一律不覆盖，
 * 保证用户在页面上做的修改在重启后依然保留。
 * <p>
 * Redis 暂不可用时只告警、不拖垮应用：限流过滤器本身对 Redis 异常做了降级放行，
 * 等 Redis 恢复后规则即可正常读取或通过管理接口补写。
 */
@Component
public class RuleInitializer {

    private static final Logger log = LoggerFactory.getLogger(RuleInitializer.class);

    private final RuleService ruleService;
    private final RateLimitProperties properties;

    public RuleInitializer(RuleService ruleService, RateLimitProperties properties) {
        this.ruleService = ruleService;
        this.properties = properties;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void initDefaultRules() {
        properties.validateDefaults();
        for (RateLimitProperties.DefaultRule defaultRule : properties.defaults()) {
            try {
                ruleService.findByRole(defaultRule.role())
                        .doOnNext(existing -> log.debug("角色 {} 已存在规则，跳过初始化: {}",
                                defaultRule.role(), existing))
                        .switchIfEmpty(ruleService.save(toRule(defaultRule))
                                .doOnNext(saved -> log.info("写入默认限流规则: {}", saved)))
                        .block();
            } catch (Exception e) {
                log.warn("默认规则初始化失败（角色 {}），将在 Redis 恢复后重试或由管理接口补写: {}",
                        defaultRule.role(), e.getMessage());
            }
        }
    }

    private RateLimitRule toRule(RateLimitProperties.DefaultRule defaultRule) {
        return new RateLimitRule(
                defaultRule.role(),
                defaultRule.description(),
                defaultRule.limit(),
                defaultRule.windowSeconds(),
                defaultRule.isEnabled());
    }
}
