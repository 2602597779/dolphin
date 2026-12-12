package com.dolphin.ratelimit;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 进程内固定窗口计数(默认实现,单实例精确)。
 *
 * <p>窗口从首次请求开始计时;超过 10,000 个 key 时清理已过期窗口,避免长期运行无限增长。
 */
public class LocalRateLimitStore implements RateLimitStore {

    private final Clock clock;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    public LocalRateLimitStore(Clock clock) {
        this.clock = clock;
    }

    @Override
    public Result increment(String key, Duration ttl) {
        long now = clock.millis();
        long ttlMillis = Math.max(1, ttl.toMillis());
        Window window = windows.compute(key, (k, old) ->
                old == null || now >= old.resetAt()
                        ? new Window(1, now + ttlMillis)
                        : new Window(old.count() + 1, old.resetAt()));
        cleanupIfNeeded(now);
        return new Result(window.count(), Math.max(0, window.resetAt() - now));
    }

    private void cleanupIfNeeded(long now) {
        if (windows.size() > 10_000) {
            windows.entrySet().removeIf(entry -> now >= entry.getValue().resetAt());
        }
    }

    private record Window(long count, long resetAt) {
    }
}
