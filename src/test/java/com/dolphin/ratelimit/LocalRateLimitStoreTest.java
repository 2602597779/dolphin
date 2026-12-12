package com.dolphin.ratelimit;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/** 本地固定窗口计数:自增、窗口重置与 TTL。 */
class LocalRateLimitStoreTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-11T00:00:00Z"));
    private final LocalRateLimitStore store = new LocalRateLimitStore(clock);

    @Test
    void incrementsWithinWindowAndResetsAfterTtl() {
        RateLimitStore.Result first = store.increment("k", Duration.ofSeconds(30));
        RateLimitStore.Result second = store.increment("k", Duration.ofSeconds(30));

        assertThat(first.count()).isEqualTo(1);
        assertThat(second.count()).isEqualTo(2);
        assertThat(second.ttlMillis()).isBetween(29_000L, 30_000L);

        clock.advance(Duration.ofSeconds(31));

        assertThat(store.increment("k", Duration.ofSeconds(30)).count()).isEqualTo(1);
    }

    @Test
    void differentKeysAreIndependent() {
        store.increment("a", Duration.ofMinutes(1));
        store.increment("a", Duration.ofMinutes(1));

        assertThat(store.increment("b", Duration.ofMinutes(1)).count()).isEqualTo(1);
    }

    private static final class MutableClock extends Clock {

        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        void advance(Duration duration) {
            instant = instant.plus(duration);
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
            return instant;
        }
    }
}
