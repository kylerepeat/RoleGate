package com.rolegate.gateway.config;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 保证限流 Lua 脚本资源存在且包含关键指令，
 * 避免打包时漏掉 scripts/ratelimit.lua 导致运行期才报错。
 */
class RateLimitScriptResourceTest {

    @Test
    void luaScriptIsPackagedOnClasspath() throws Exception {
        ClassPathResource resource = new ClassPathResource("scripts/ratelimit.lua");
        assertThat(resource.exists()).isTrue();
    }

    @Test
    void luaScriptImplementsFixedWindowLogic() throws Exception {
        ClassPathResource resource = new ClassPathResource("scripts/ratelimit.lua");
        String content = resource.getContentAsString(StandardCharsets.UTF_8);

        // 规则读取
        assertThat(content).contains("HGET");
        // 计数自增与过期
        assertThat(content).contains("INCR");
        assertThat(content).contains("EXPIRE");
        // 四种状态码齐全
        assertThat(content).contains("return {0,").contains("return {1,")
                .contains("return {2,").contains("return {3,");
        // 禁用判定与超限重试时间
        assertThat(content).contains("rule.enabled");
        assertThat(content).contains("retryAfter");
        // 固定窗口起点按 window 对齐，保证窗口内共享同一计数器
        assertThat(content).contains("math.floor(now / window) * window");
        // 计数 key 在 Lua 内基于窗口起点拼接（而非每秒一个 key）
        assertThat(content).contains("counterKey = keyPrefix .. subject");
        assertThat(content).contains("tostring(bucketStart)");
    }
}
