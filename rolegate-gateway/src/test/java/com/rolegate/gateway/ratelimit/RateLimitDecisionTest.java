package com.rolegate.gateway.ratelimit;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RateLimitDecisionTest {

    @Test
    void allowedStatusesAreTreatedAsAllowed() {
        RateLimitDecision allowed = new RateLimitDecision(
                RateLimitDecision.Status.ALLOWED, 4, 0, 5, 10);
        RateLimitDecision disabled = new RateLimitDecision(
                RateLimitDecision.Status.DISABLED, -1, 0, 5, 10);

        assertThat(allowed.allowed()).isTrue();
        assertThat(disabled.allowed()).isTrue();
    }

    @Test
    void rejectedAndNoRuleAreNotAllowed() {
        RateLimitDecision rejected = new RateLimitDecision(
                RateLimitDecision.Status.REJECTED, 0, 8, 5, 10);
        RateLimitDecision noRule = new RateLimitDecision(
                RateLimitDecision.Status.NO_RULE, 0, 0, 0, 0);

        assertThat(rejected.allowed()).isFalse();
        assertThat(noRule.allowed()).isFalse();
    }

    @Test
    void rejectedCarriesRetryAfterAndQuotaInfo() {
        RateLimitDecision rejected = new RateLimitDecision(
                RateLimitDecision.Status.REJECTED, 0, 7, 20, 10);

        assertThat(rejected.retryAfterSec()).isEqualTo(7);
        assertThat(rejected.limit()).isEqualTo(20);
        assertThat(rejected.windowSeconds()).isEqualTo(10);
        assertThat(rejected.remaining()).isZero();
    }

    @Test
    void noRuleFactoryProducesNoRuleStatus() {
        assertThat(RateLimitDecision.noRule("ghost").status())
                .isEqualTo(RateLimitDecision.Status.NO_RULE);
    }

    @Test
    void allStatusesExist() {
        assertThat(RateLimitDecision.Status.values())
                .containsExactly(
                        RateLimitDecision.Status.ALLOWED,
                        RateLimitDecision.Status.REJECTED,
                        RateLimitDecision.Status.NO_RULE,
                        RateLimitDecision.Status.DISABLED);
    }

    @Test
    void invalidStatusIsNotSilentlyAccepted() {
        assertThatThrownBy(() -> RateLimitDecision.Status.valueOf("NOT_EXIST"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
