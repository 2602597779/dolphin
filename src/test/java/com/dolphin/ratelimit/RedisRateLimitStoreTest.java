package com.dolphin.ratelimit;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Redis 计数:EVAL 参数、{count,pttl} 解析与异常响应。 */
class RedisRateLimitStoreTest {

    private final RateLimitProperties.Redis config = new RateLimitProperties.Redis();

    @Test
    void sendsEvalWithKeyPrefixAndTtlAndParsesReply() {
        config.setKeyPrefix("p:");
        AtomicReference<String[]> captured = new AtomicReference<>();
        RedisConnection connection = args -> {
            captured.set(args);
            return List.of(3L, 42_000L);
        };
        RedisRateLimitStore store = new RedisRateLimitStore(config, connection);

        RateLimitStore.Result result = store.increment("api:op-1", Duration.ofSeconds(30));

        assertThat(result.count()).isEqualTo(3);
        assertThat(result.ttlMillis()).isEqualTo(42_000L);
        assertThat(captured.get()[0]).isEqualTo("EVAL");
        assertThat(captured.get()[2]).isEqualTo("1");
        assertThat(captured.get()[3]).isEqualTo("p:api:op-1");
        assertThat(captured.get()[4]).isEqualTo("30000");
    }

    @Test
    void malformedReplyIsRejected() {
        RedisRateLimitStore store = new RedisRateLimitStore(config, args -> "unexpected");

        assertThatThrownBy(() -> store.increment("k", Duration.ofSeconds(1)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("响应格式异常");
    }
}
