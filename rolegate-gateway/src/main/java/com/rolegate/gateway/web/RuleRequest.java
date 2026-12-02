package com.rolegate.gateway.web;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 管理端新增/修改角色限流规则的请求体。
 */
public record RuleRequest(
        @NotBlank(message = "角色标识不能为空")
        @Size(max = 64, message = "角色标识最长 64 个字符")
        @Pattern(regexp = "[A-Za-z0-9_\\-]+", message = "角色标识只能包含字母、数字、下划线和中划线")
        String role,

        @Size(max = 128, message = "角色说明最长 128 个字符")
        String description,

        @Min(value = 1, message = "窗口额度必须大于 0")
        long limit,

        @Min(value = 1, message = "窗口秒数必须大于 0")
        long windowSeconds,

        Boolean enabled
) {
    public boolean isEnabled() {
        return enabled == null || enabled;
    }
}
