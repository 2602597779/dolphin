package com.dolphin.ticket.agent.multi;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 多 Agent 协作配置:{@code dolphin.agent.multi-agent.*}。 */
@Component
@ConfigurationProperties(prefix = "dolphin.agent.multi-agent")
public class MultiAgentProperties {

    /** 总开关:关闭时完全走原有单 Agent 诊断路径 */
    private boolean enabled = false;

    /** 评审通过的最低动作建议置信度 */
    private double reviewMinConfidence = 0.6;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public double getReviewMinConfidence() {
        return reviewMinConfidence;
    }

    public void setReviewMinConfidence(double reviewMinConfidence) {
        this.reviewMinConfidence = reviewMinConfidence;
    }
}
