package com.dolphin.llm;

import com.dolphin.ticket.offline.ScriptedChatModel;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** ChatModel 装饰器:从响应元数据读 usage,按当前动作记录 token。 */
class UsageRecordingChatModelTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final LlmUsageRecorder recorder = new LlmUsageRecorder(registry, new LlmPricingProperties());
    private final UsageRecordingChatModel model =
            new UsageRecordingChatModel(new ScriptedChatModel(), recorder);

    @Test
    void recordsUsageWithActionFromContext() {
        String previous = LlmUsageContext.set("triage-test");
        try {
            model.call(new Prompt("ECS 实例连不上"));
        } finally {
            LlmUsageContext.restore(previous);
        }

        assertThat(registry.get("dolphin.llm.tokens")
                .tag("direction", "prompt")
                .tag("model", "offline-scripted-stub")
                .tag("action", "triage-test")
                .counter().count()).isGreaterThan(0.0);
        assertThat(registry.get("dolphin.llm.tokens")
                .tag("direction", "completion")
                .tag("model", "offline-scripted-stub")
                .tag("action", "triage-test")
                .counter().count()).isGreaterThan(0.0);
    }

    @Test
    void recordsUnknownActionWhenNoContext() {
        model.call(new Prompt("hello"));

        assertThat(registry.get("dolphin.llm.calls")
                .tag("model", "offline-scripted-stub")
                .tag("action", "unknown")
                .counter().count()).isEqualTo(1.0);
    }
}
