package com.dolphin.ratelimit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/** 限流装配:注册 {@code dolphin.rate-limit.*} 配置,按 store 选择本地/Redis 计数实现。 */
@Configuration
@EnableConfigurationProperties(RateLimitProperties.class)
public class RateLimitConfig {

    private static final Logger log = LoggerFactory.getLogger(RateLimitConfig.class);

    @Bean
    public RateLimitStore rateLimitStore(RateLimitProperties properties, Clock clock) {
        if ("redis".equalsIgnoreCase(properties.getStore())) {
            log.info("[rate-limit] 计数存储=redis {}:{} db={}",
                    properties.getRedis().getHost(), properties.getRedis().getPort(),
                    properties.getRedis().getDatabase());
            return new RedisRateLimitStore(properties.getRedis());
        }
        return new LocalRateLimitStore(clock);
    }
}
