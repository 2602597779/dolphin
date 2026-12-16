package com.dolphin.notify;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/** 客户结果通知配置:{@code dolphin.customer.notify.*}。 */
@ConfigurationProperties(prefix = "dolphin.customer.notify")
public class CustomerNotificationProperties {

    /** 总开关:关闭后不落 outbox、不外发(已有待办保留) */
    private boolean enabled = true;

    /** 单条最大尝试次数,超过后转 DEAD 等待人工重放 */
    private int maxAttempts = 5;

    /** 定时任务每批消费条数 */
    private int batchSize = 20;

    /** webhook 读超时 */
    private Duration timeout = Duration.ofSeconds(5);

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(int maxAttempts) {
        this.maxAttempts = maxAttempts;
    }

    public int getBatchSize() {
        return batchSize;
    }

    public void setBatchSize(int batchSize) {
        this.batchSize = batchSize;
    }

    public Duration getTimeout() {
        return timeout;
    }

    public void setTimeout(Duration timeout) {
        this.timeout = timeout;
    }
}
