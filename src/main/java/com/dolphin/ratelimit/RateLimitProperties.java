package com.dolphin.ratelimit;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * API 限流与租户配额配置({@code dolphin.rate-limit.*})。
 *
 * <p>语义:按凭证(客户租户/运营人员)做固定窗口计数,超限返回 429 + Retry-After;
 * 客户提交工单另受"每租户每日配额"约束,防止单租户刷爆受理队列。
 *
 * <p>诚实边界:计数在进程内(单实例精确),多实例部署时每节点各自计数,
 * 实际放行量 = 配置值 × 节点数;生产应换 Redis 令牌桶/网关限流,接口不变。
 */
@ConfigurationProperties(prefix = "dolphin.rate-limit")
public class RateLimitProperties {

    /** 总开关;false=完全放行(仅建议本地排障时关闭) */
    private boolean enabled = true;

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
}
