package com.rolegate.gateway.config;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RateLimitPropertiesTest {

    @Test
    void blankValuesFallBackToDefaults() {
        RateLimitProperties props = new RateLimitProperties(
                " ", " ", " ", " ", null, null);

        assertThat(props.roleHeader()).isEqualTo("X-Role");
        assertThat(props.anonymousRole()).isEqualTo("anonymous");
        assertThat(props.rulesKey()).isEqualTo("rolegate:ratelimit:rules");
        assertThat(props.counterKeyPrefix()).isEqualTo("rolegate:ratelimit:counter:");
        assertThat(props.excludePaths()).isEmpty();
        assertThat(props.defaults()).isEmpty();
    }

    @Test
    void nullListsBecomeEmptyLists() {
        RateLimitProperties props = new RateLimitProperties(
                "X-Role", "anonymous", "k", "p:", null, null);

        assertThat(props.excludePaths()).isEmpty();
        assertThat(props.defaults()).isEmpty();
    }

    @Test
    void excludePathSupportsExactAndPrefixMatch() {
        RateLimitProperties props = new RateLimitProperties(
                "X-Role", "anonymous", "k", "p:",
                List.of("/api/rules*", "/actuator/**"), List.of());

        assertThat(props.hasExcludedPath("/api/rules")).isTrue();
        assertThat(props.hasExcludedPath("/api/rules/anonymous/reset")).isTrue();
        assertThat(props.hasExcludedPath("/actuator")).isTrue();
        assertThat(props.hasExcludedPath("/actuator/health")).isTrue();
        assertThat(props.hasExcludedPath("/actuator/info/sub")).isTrue();
        assertThat(props.hasExcludedPath("/app/api/echo")).isFalse();
    }

    @Test
    void excludePathSupportsExactMatchAndFavicon() {
        RateLimitProperties props = new RateLimitProperties(
                "X-Role", "anonymous", "k", "p:",
                List.of("/favicon.ico"), List.of());

        assertThat(props.hasExcludedPath("/favicon.ico")).isTrue();
        assertThat(props.hasExcludedPath("/favicon.icon")).isFalse();
        assertThat(props.hasExcludedPath("/app/favicon.ico")).isFalse();
    }

    @Test
    void defaultRuleEnabledDefaultsToTrueWhenNull() {
        RateLimitProperties.DefaultRule rule =
                new RateLimitProperties.DefaultRule("vip", "VIP", 10, 5, null);

        assertThat(rule.isEnabled()).isTrue();
    }

    @Test
    void defaultRuleExplicitlyDisabled() {
        RateLimitProperties.DefaultRule rule =
                new RateLimitProperties.DefaultRule("vip", "VIP", 10, 5, false);

        assertThat(rule.isEnabled()).isFalse();
    }

    @Test
    void validateDefaultsRejectsNonPositiveLimit() {
        RateLimitProperties props = propsWith(
                new RateLimitProperties.DefaultRule("vip", "VIP", 0, 5, true));

        assertThatThrownBy(props::validateDefaults)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("limit");
    }

    @Test
    void validateDefaultsRejectsNonPositiveWindow() {
        RateLimitProperties props = propsWith(
                new RateLimitProperties.DefaultRule("vip", "VIP", 5, 0, true));

        assertThatThrownBy(props::validateDefaults)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("window-seconds");
    }

    @Test
    void validateDefaultsRejectsBlankRole() {
        RateLimitProperties props = propsWith(
                new RateLimitProperties.DefaultRule("  ", "blank", 5, 5, true));

        assertThatThrownBy(props::validateDefaults)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("role");
    }

    @Test
    void validateDefaultsRejectsDuplicateRoles() {
        RateLimitProperties props = propsWith(
                new RateLimitProperties.DefaultRule("vip", "first", 5, 5, true),
                new RateLimitProperties.DefaultRule("vip", "second", 8, 5, true));

        assertThatThrownBy(props::validateDefaults)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("重复");
    }

    @Test
    void validateDefaultsAcceptsHealthyConfig() {
        RateLimitProperties props = propsWith(
                new RateLimitProperties.DefaultRule("anonymous", "anon", 5, 10, true),
                new RateLimitProperties.DefaultRule("member", "member", 60, 10, true));

        props.validateDefaults();
    }

    private RateLimitProperties propsWith(RateLimitProperties.DefaultRule... rules) {
        return new RateLimitProperties(
                "X-Role", "anonymous", "k", "p:", List.of(), List.of(rules));
    }
}
