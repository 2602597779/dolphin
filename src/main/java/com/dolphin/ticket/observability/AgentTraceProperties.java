package com.dolphin.ticket.observability;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Agent 轨迹配置:{@code dolphin.agent.trace.*}。 */
@Component
@ConfigurationProperties(prefix = "dolphin.agent.trace")
public class AgentTraceProperties {

    /** 总开关:关闭后 recorder 为空实现,Agent 行为不变 */
    private boolean enabled = true;

    /** 单字段摘要最大字符数(超出截断) */
    private int maxSummaryChars = 2048;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getMaxSummaryChars() {
        return maxSummaryChars;
    }

    public void setMaxSummaryChars(int maxSummaryChars) {
        this.maxSummaryChars = maxSummaryChars;
    }
}
