package com.dolphin.ratelimit;

/** 最小 Redis 命令执行接口(仅限流用到的 RESP 子集),便于测试替换。 */
public interface RedisConnection {

    /** 执行一条命令并返回解析后的响应(String/Long/List/null) */
    Object execute(String... args);
}
