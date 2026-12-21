package com.dolphin.llm;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Token 与成本采集:把模型返回的 usage 转成可聚合的指标。
 *
 * <p>指标(Prometheus 端自动转下划线):
 * <ul>
 *   <li>{@code dolphin.llm.tokens{direction=prompt|completion,model,action}}:token 用量;</li>
 *   <li>{@code dolphin.llm.cost{model,action}}:按价格表估算的成本;</li>
 *   <li>{@code dolphin.llm.calls{model,action}}:带 usage 的调用次数(无 usage 的调用不计)。</li>
 * </ul>
 *
 * <p>诚实边界:成本是估算,不含缓存折扣/阶梯价/币种换算;未配置价格的模型成本为 0,
 * token 仍照常累计;重试的每次尝试都会计费,因此用量会包含失败重试成本。
 */
@Component
public class LlmUsageRecorder {

    private static final Logger log = LoggerFactory.getLogger(LlmUsageRecorder.class);

    private final MeterRegistry meterRegistry;
    private final LlmPricingProperties pricing;

    public LlmUsageRecorder(MeterRegistry meterRegistry, LlmPricingProperties pricing) {
        this.meterRegistry = meterRegistry;
        this.pricing = pricing;
    }

    public void record(String model, String action, Integer promptTokens, Integer completionTokens) {
        int prompt = promptTokens == null ? 0 : Math.max(0, promptTokens);
        int completion = completionTokens == null ? 0 : Math.max(0, completionTokens);
        if (prompt == 0 && completion == 0) {
            return;
        }
        String resolvedModel = model == null || model.isBlank() ? "unknown" : model;
        String resolvedAction = action == null || action.isBlank() ? "unknown" : action;

        counter("dolphin.llm.tokens", "prompt", resolvedModel, resolvedAction).increment(prompt);
        counter("dolphin.llm.tokens", "completion", resolvedModel, resolvedAction).increment(completion);
        counter("dolphin.llm.calls", null, resolvedModel, resolvedAction).increment();

        double cost = estimateCost(resolvedModel, prompt, completion);
        if (cost > 0) {
            counter("dolphin.llm.cost", null, resolvedModel, resolvedAction).increment(cost);
        }
        // 若当前线程有 Agent 轨迹上下文,把用量归因到该 run/step
        LlmUsageContext.notifyUsage(prompt, completion, cost);
        log.debug("[llm-usage] model={} action={} prompt={} completion={} cost={}",
                resolvedModel, resolvedAction, prompt, completion, cost);
    }

    private Counter counter(String name, String direction, String model, String action) {
        Counter.Builder builder = Counter.builder(name)
                .tag("model", model)
                .tag("action", action);
        if (direction != null) {
            builder.tag("direction", direction);
        }
        return builder.register(meterRegistry);
    }

    private double estimateCost(String model, int prompt, int completion) {
        Optional<LlmPricingProperties.Price> price = pricing.forModel(model);
        if (price.isEmpty()) {
            return 0.0;
        }
        LlmPricingProperties.Price p = price.get();
        return prompt / 1000.0 * p.getInputPer1k() + completion / 1000.0 * p.getOutputPer1k();
    }
}
