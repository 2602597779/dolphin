package com.dolphin.ticket.agent;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * Prompt 活跃版本覆盖(前缀 {@code dolphin.prompts})。
 *
 * <p>示例:{@code dolphin.prompts.active.triage=v2}。未配置的 Prompt 使用
 * {@code prompts/manifest.yml} 中的 active 版本;配置了不存在的版本启动即失败。
 */
@Component
@ConfigurationProperties(prefix = "dolphin.prompts")
public class PromptProperties {

    /** promptId → 版本号(如 triage → v2) */
    private Map<String, String> active = new HashMap<>();

    public Map<String, String> getActive() {
        return active;
    }

    public void setActive(Map<String, String> active) {
        this.active = active == null ? new HashMap<>() : active;
    }
}
