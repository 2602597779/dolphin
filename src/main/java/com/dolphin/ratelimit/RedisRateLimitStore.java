package com.dolphin.ratelimit;

import java.time.Duration;
import java.util.List;

/**
 * Redis 固定窗口计数(多实例共享)。
 *
 * <p>用一段 Lua 保证「首次自增才设过期」的原子性,避免 INCR 成功后进程崩溃导致 key 永不过期;
 * 同时回传 PTTL 供 429 的 Retry-After 使用。
 */
public class RedisRateLimitStore implements RateLimitStore {

    /** KEYS[1]=限流键, ARGV[1]=窗口毫秒;返回 {count, pttl} */
    private static final String SCRIPT = """
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then
              redis.call('PEXPIRE', KEYS[1], ARGV[1])
            end
            return {count, redis.call('PTTL', KEYS[1])}
            """;

    private final RateLimitProperties.Redis config;
    private final RedisConnection connection;

    public RedisRateLimitStore(RateLimitProperties.Redis config) {
        this(config, new SocketRedisConnection(config));
    }

    RedisRateLimitStore(RateLimitProperties.Redis config, RedisConnection connection) {
        this.config = config;
        this.connection = connection;
    }

    @Override
    public Result increment(String key, Duration ttl) {
        String fullKey = config.getKeyPrefix() + key;
        long ttlMillis = Math.max(1, ttl.toMillis());
        Object reply = connection.execute("EVAL", SCRIPT, "1", fullKey, String.valueOf(ttlMillis));
        if (!(reply instanceof List<?> values) || values.size() < 2
                || !(values.get(0) instanceof Long count)
                || !(values.get(1) instanceof Long pttl)) {
            throw new IllegalStateException("Redis 限流响应格式异常: " + reply);
        }
        return new Result(count, Math.max(0, pttl));
    }
}
