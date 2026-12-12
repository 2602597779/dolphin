package com.dolphin.cloud;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 熔断状态机:阈值打开、快速失败、4xx 不计数、半开单探测与恢复。 */
class CloudCircuitBreakerTest {

    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-12T00:00:00Z"));
    private final Clock clock = new MutableClock(now);

    @Test
    void opensAtThresholdAndFailsFastUntilOpenDurationElapsed() {
        CloudCircuitBreaker breaker = CloudCircuitBreaker.of(true, 2, Duration.ofSeconds(30), clock);
        breaker.onResponse(500);
        assertThatCode(breaker::acquire).doesNotThrowAnyException();
        breaker.onResponse(503);

        assertThatThrownBy(breaker::acquire)
                .isInstanceOf(CloudCircuitBreaker.CircuitOpenException.class)
                .hasMessageContaining("熔断");

        now.set(now.get().plusSeconds(31));
        assertThatCode(breaker::acquire).doesNotThrowAnyException();
        assertThat(breaker.state()).isEqualTo(CloudCircuitBreaker.State.HALF_OPEN);
    }

    @Test
    void halfOpenAllowsOnlyOneProbe() {
        CloudCircuitBreaker breaker = openedBreaker();

        breaker.acquire();
        assertThatThrownBy(breaker::acquire)
                .isInstanceOf(CloudCircuitBreaker.CircuitOpenException.class)
                .hasMessageContaining("半开");
    }

    @Test
    void halfOpenProbeFailureReopensImmediately() {
        CloudCircuitBreaker breaker = openedBreaker();
        breaker.acquire();
        breaker.onNetworkFailure();

        assertThat(breaker.state()).isEqualTo(CloudCircuitBreaker.State.OPEN);
        assertThatThrownBy(breaker::acquire)
                .isInstanceOf(CloudCircuitBreaker.CircuitOpenException.class);
    }

    @Test
    void halfOpenProbeSuccessClosesAndResetsFailures() {
        CloudCircuitBreaker breaker = CloudCircuitBreaker.of(true, 2, Duration.ofSeconds(30), clock);
        breaker.onResponse(500);
        breaker.onResponse(500);
        now.set(now.get().plusSeconds(31));
        breaker.acquire();
        breaker.onResponse(200);

        assertThat(breaker.state()).isEqualTo(CloudCircuitBreaker.State.CLOSED);
        assertThatCode(breaker::acquire).doesNotThrowAnyException();
        // 关闭后失败计数已清零:单次失败不足以再次打开(阈值 2)
        breaker.onResponse(500);
        assertThatCode(breaker::acquire).doesNotThrowAnyException();
    }

    @Test
    void clientErrorCountsAsHealthyAndResetsConsecutiveFailures() {
        CloudCircuitBreaker breaker = CloudCircuitBreaker.of(true, 2, Duration.ofSeconds(30), clock);
        breaker.onResponse(500);
        breaker.onResponse(404);
        breaker.onResponse(500);
        breaker.onResponse(429);

        assertThat(breaker.state()).isEqualTo(CloudCircuitBreaker.State.CLOSED);
        assertThatCode(breaker::acquire).doesNotThrowAnyException();
    }

    @Test
    void disabledNeverBlocks() {
        CloudCircuitBreaker breaker = CloudCircuitBreaker.disabled();
        for (int i = 0; i < 100; i++) {
            breaker.onResponse(500);
            breaker.onNetworkFailure();
        }
        assertThatCode(breaker::acquire).doesNotThrowAnyException();
    }

    private CloudCircuitBreaker openedBreaker() {
        CloudCircuitBreaker breaker = CloudCircuitBreaker.of(true, 1, Duration.ofSeconds(30), clock);
        breaker.onResponse(500);
        now.set(now.get().plusSeconds(31));
        return breaker;
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> now;

        private MutableClock(AtomicReference<Instant> now) {
            this.now = now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    }
}
