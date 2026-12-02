package com.rolegate.gateway.ratelimit;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FixedWindowKeysTest {

    @Test
    void bucketStartAlignsToWindowBoundary() {
        // 10 秒窗口：0..9 同桶，10..19 同桶
        assertThat(FixedWindowKeys.bucketStart(0, 10)).isZero();
        assertThat(FixedWindowKeys.bucketStart(9, 10)).isZero();
        assertThat(FixedWindowKeys.bucketStart(10, 10)).isEqualTo(10);
        assertThat(FixedWindowKeys.bucketStart(19, 10)).isEqualTo(10);
        assertThat(FixedWindowKeys.bucketStart(20, 10)).isEqualTo(20);
    }

    @Test
    void sameWindowSharesBucketAcrossRequests() {
        // 模拟同一窗口内连续 5 个请求，必须落在同一个桶，计数才能累加触发限流
        long first = FixedWindowKeys.bucketStart(100, 10);
        for (long now = 100; now < 110; now++) {
            assertThat(FixedWindowKeys.bucketStart(now, 10)).isEqualTo(first);
        }
        // 下一秒跨入新桶
        assertThat(FixedWindowKeys.bucketStart(110, 10)).isEqualTo(110);
    }

    @Test
    void nonStandardWindowSizeAlsoAligns() {
        assertThat(FixedWindowKeys.bucketStart(0, 15)).isZero();
        assertThat(FixedWindowKeys.bucketStart(14, 15)).isZero();
        assertThat(FixedWindowKeys.bucketStart(15, 15)).isEqualTo(15);
        assertThat(FixedWindowKeys.bucketStart(29, 15)).isEqualTo(15);
    }

    @Test
    void retryAfterCountsDownToWindowEnd() {
        assertThat(FixedWindowKeys.retryAfter(100, 10)).isEqualTo(10);
        assertThat(FixedWindowKeys.retryAfter(103, 10)).isEqualTo(7);
        assertThat(FixedWindowKeys.retryAfter(109, 10)).isEqualTo(1);
    }

    @Test
    void retryAfterNeverBelowOne() {
        assertThat(FixedWindowKeys.retryAfter(109, 10)).isEqualTo(1);
    }

    @Test
    void counterKeyContainsSubjectAndBucketStart() {
        String key = FixedWindowKeys.counterKey(
                "rolegate:ratelimit:counter:", "anonymous:127.0.0.1", 107, 10);
        assertThat(key).isEqualTo("rolegate:ratelimit:counter:anonymous:127.0.0.1:100");
    }

    @Test
    void counterKeyStableWithinWindow() {
        String prefix = "p:";
        String keyAt100 = FixedWindowKeys.counterKey(prefix, "member", 100, 10);
        String keyAt109 = FixedWindowKeys.counterKey(prefix, "member", 109, 10);
        assertThat(keyAt100).isEqualTo(keyAt109);
    }

    @Test
    void invalidWindowRejected() {
        assertThatThrownBy(() -> FixedWindowKeys.bucketStart(100, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
