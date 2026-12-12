package com.dolphin.ratelimit;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * API 限流与租户配额配置({@code dolphin.rate-limit.*})。
 *
 * <p>语义:按凭证(客户租户/运营人员)做固定窗口计数,超限返回 429 + Retry-After;
 * 客户提交工单另受"每租户每日配额"约束,防止单租户刷爆受理队列。
 *
 * <p>计数存储可切换:{@code local}=进程内(单实例精确,默认);{@code redis}=共享计数
 * (多实例一致)。Redis 不可用时按 {@code fallback} 降级为本地计数或直接拒绝。
 */
@ConfigurationProperties(prefix = "dolphin.rate-limit")
public class RateLimitProperties {

    /** 总开关;false=完全放行(仅建议本地排障时关闭) */
    private boolean enabled = true;

    /** 计数存储:local=进程内(默认) | redis=多实例共享 */
    private String store = "local";

    /** Redis 不可用时的策略:local=降级本地计数(默认,可用性优先) | deny=拒绝请求(配额严格) */
    private String fallback = "local";

    /** Redis 连接参数 */
    private Redis redis = new Redis();

    /** 单凭证单窗口允许的请求数 */
    private int capacity = 120;

    /** 固定窗口长度 */
    private Duration window = Duration.ofMinutes(1);

    /** 每租户每日提交工单上限;0=不限 */
    private int tenantDailyQuota = 500;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getCapacity() {
        return capacity;
    }

    public void setCapacity(int capacity) {
        this.capacity = capacity;
    }

    public Duration getWindow() {
        return window;
    }

    public void setWindow(Duration window) {
        this.window = window;
    }

    public int getTenantDailyQuota() {
        return tenantDailyQuota;
    }

    public void setTenantDailyQuota(int tenantDailyQuota) {
        this.tenantDailyQuota = tenantDailyQuota;
    }

    public String getStore() {
        return store;
    }

    public void setStore(String store) {
        this.store = store;
    }

    public String getFallback() {
        return fallback;
    }

    public void setFallback(String fallback) {
        this.fallback = fallback;
    }

    public Redis getRedis() {
        return redis;
    }

    public void setRedis(Redis redis) {
        this.redis = redis;
    }

    /** Redis 连接参数(仅 store=redis 时使用) */
    public static class Redis {

        private String host = "localhost";
        private int port = 6379;
        private String password = "";
        private int database = 0;
        private Duration timeout = Duration.ofSeconds(2);
        private String keyPrefix = "dolphin:rate-limit:";

        public String getHost() {
            return host;
        }

        public void setHost(String host) {
            this.host = host;
        }

        public int getPort() {
            return port;
        }

        public void setPort(int port) {
            this.port = port;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }

        public int getDatabase() {
            return database;
        }

        public void setDatabase(int database) {
            this.database = database;
        }

        public Duration getTimeout() {
            return timeout;
        }

        public void setTimeout(Duration timeout) {
            this.timeout = timeout;
        }

        public String getKeyPrefix() {
            return keyPrefix;
        }

        public void setKeyPrefix(String keyPrefix) {
            this.keyPrefix = keyPrefix;
        }
    }
}
