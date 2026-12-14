package com.dolphin.llm;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 模型价格表(前缀 {@code dolphin.llm.pricing})。
 *
 * <p>价格只用于成本「估算」:按每 1K token 的输入/输出单价换算。未配置的模型成本记为 0,
 * token 仍然照常采集——先保证用量可观测,再按实际账单补价格。
 */
@Component
@ConfigurationProperties(prefix = "dolphin.llm")
public class LlmPricingProperties {

    private List<Price> pricing = new ArrayList<>();

    public List<Price> getPricing() {
        return pricing;
    }

    public void setPricing(List<Price> pricing) {
        this.pricing = pricing == null ? new ArrayList<>() : pricing;
    }

    /** 按模型名精确匹配价格(大小写敏感,与下游返回的 model 对齐) */
    public Optional<Price> forModel(String model) {
        if (model == null || model.isBlank()) {
            return Optional.empty();
        }
        return pricing.stream().filter(p -> model.equals(p.getModel())).findFirst();
    }

    public static class Price {

        private String model;
        private double inputPer1k;
        private double outputPer1k;

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public double getInputPer1k() {
            return inputPer1k;
        }

        public void setInputPer1k(double inputPer1k) {
            this.inputPer1k = inputPer1k;
        }

        public double getOutputPer1k() {
            return outputPer1k;
        }

        public void setOutputPer1k(double outputPer1k) {
            this.outputPer1k = outputPer1k;
        }
    }
}
