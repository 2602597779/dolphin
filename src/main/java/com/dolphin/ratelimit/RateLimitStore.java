package com.dolphin.ratelimit;

import java.time.Duration;

/**
 * 限流计数器存储:固定窗口自增。
 *
 * <p>单机实现用进程内 Map;多实例实现用 Redis(共享计数)。过滤器只依赖本接口,
 * 切换存储不改业务代码。
 */
public interface RateLimitStore {

    /**
     * 对 key 自增一次,首次自增时设置 TTL。
     *
     * @param key 限流键(调用方负责前缀/维度)
     * @param ttl 窗口长度
     * @return 自增后的计数 + 当前窗口剩余毫秒(用于 Retry-After)
     */
    Result increment(String key, Duration ttl);

    /** 计数结果 */
    record Result(long count, long ttlMillis) {
    }
}
