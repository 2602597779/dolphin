package com.dolphin.ticket.agent;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

/** 规划式诊断配置:{@code dolphin.agent.planning.*}。 */
@Component
@ConfigurationProperties(prefix = "dolphin.agent.planning")
public class PlanningProperties {

    /** 总开关:关闭时走原有单轮诊断 */
    private boolean enabled = false;

    /** 最大工具执行步数 */
    private int maxSteps = 5;

    /** 最大重规划次数 */
    private int maxReplans = 2;

    /** 单次 run 最大 token(按模型 usage 累计,超出停止并转人工) */
    private int maxTokens = 6000;

    /** 单次 run 最大时长 */
    private Duration maxDuration = Duration.ofSeconds(20);

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getMaxSteps() {
        return maxSteps;
    }

    public void setMaxSteps(int maxSteps) {
        this.maxSteps = maxSteps;
    }

    public int getMaxReplans() {
        return maxReplans;
    }

    public void setMaxReplans(int maxReplans) {
        this.maxReplans = maxReplans;
    }

    public int getMaxTokens() {
        return maxTokens;
    }

    public void setMaxTokens(int maxTokens) {
        this.maxTokens = maxTokens;
    }

    public Duration getMaxDuration() {
        return maxDuration;
    }

    public void setMaxDuration(Duration maxDuration) {
        this.maxDuration = maxDuration;
    }
}
