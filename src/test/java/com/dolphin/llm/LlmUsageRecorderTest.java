package com.dolphin.llm;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Token/成本采集:token 分方向累计、成本按价格表估算、无 usage/无价格不误报。 */
class LlmUsageRecorderTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final LlmPricingProperties pricing = pricing("m1", 2.0, 4.0);
    private final LlmUsageRecorder recorder = new LlmUsageRecorder(registry, pricing);

    @Test
    void recordsTokensCallsAndEstimatedCost() {
        recorder.record("m1", "triage", 1000, 500);

        assertThat(tokens("prompt", "m1", "triage")).isEqualTo(1000.0);
        assertThat(tokens("completion", "m1", "triage")).isEqualTo(500.0);
        assertThat(counter("dolphin.llm.calls", "m1", "triage")).isEqualTo(1.0);
        // 1000/1000*2 + 500/1000*4 = 4.0
        assertThat(counter("dolphin.llm.cost", "m1", "triage")).isEqualTo(4.0);
    }

    @Test
    void unknownModelStillCountsTokensButNoCost() {
        recorder.record("unknown-model", "reply", 200, 100);

        assertThat(tokens("prompt", "unknown-model", "reply")).isEqualTo(200.0);
        assertThat(tokens("completion", "unknown-model", "reply")).isEqualTo(100.0);
        assertThat(registry.find("dolphin.llm.cost").counter()).isNull();
    }

    @Test
    void zeroOrMissingUsageIsIgnored() {
        recorder.record("m1", "triage", 0, 0);
        recorder.record("m1", "triage", null, null);

        assertThat(registry.find("dolphin.llm.calls").counter()).isNull();
    }

    @Test
    void llmGuardExposesActionToDecoratorAndRestoresIt() {
        LlmGuardProperties properties = new LlmGuardProperties();
        LlmGuard guard = new LlmGuard(properties, registry);

        String during = guard.call(LlmUsageContext::currentAction, "diagnosis-x");

        assertThat(during).isEqualTo("diagnosis-x");
        assertThat(LlmUsageContext.currentAction()).isEqualTo("unknown");
    }

    private double tokens(String direction, String model, String action) {
        return registry.get("dolphin.llm.tokens")
                .tag("direction", direction)
                .tag("model", model)
                .tag("action", action)
                .counter().count();
    }

    private double counter(String name, String model, String action) {
        return registry.get(name).tag("model", model).tag("action", action).counter().count();
    }

    private static LlmPricingProperties pricing(String model, double input, double output) {
        LlmPricingProperties.Price price = new LlmPricingProperties.Price();
        price.setModel(model);
        price.setInputPer1k(input);
        price.setOutputPer1k(output);
        LlmPricingProperties properties = new LlmPricingProperties();
        properties.setPricing(List.of(price));
        return properties;
    }
}
