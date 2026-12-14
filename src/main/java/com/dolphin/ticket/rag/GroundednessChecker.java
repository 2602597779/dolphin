package com.dolphin.ticket.rag;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 确定性 Groundedness 检查:回答中的关键事实是否能在检索证据里找到出处。
 *
 * <p>抽取两类高风险事实做核对:
 * <ul>
 *   <li>资源/订单等 ID:{@code i-abc123}、{@code sg-demo}、{@code RF-1};</li>
 *   <li>两位以上数字(端口、错误码、配额、价格等),跳过列表序号。</li>
 * </ul>
 * 任一事实在证据中找不到即记为 unsupported。这是**词面代理指标**,不证明语义蕴含;
 * 但能拦住「编造实例 ID/端口/错误码」这类最容易造成事故的幻觉。
 *
 * <p>无证据时不判负(no_evidence),避免把「模型基于通用知识回答」误报成幻觉;
 * 指标 outcome 区分 grounded / unsupported / no_evidence,便于观察真实退化。
 */
@Component
public class GroundednessChecker {

    private static final Pattern RESOURCE_ID =
            Pattern.compile("\\b[a-zA-Z]{1,8}-[a-zA-Z0-9]{2,}\\b");

    /** 两位以上数字(含小数);跳过列表序号与单个数字 */
    private static final Pattern SIGNIFICANT_NUMBER =
            Pattern.compile("(?<![\\w-])\\d{2,}(?:\\.\\d+)?(?![\\w-])");

    /** 行首列表序号:1. / 1、 / 1) */
    private static final Pattern LIST_MARKER =
            Pattern.compile("(?m)^\\s*\\d+[.、)]\\s*");

    private final Counter grounded;
    private final Counter unsupported;
    private final Counter noEvidence;
    private final DistributionSummary coverage;

    public GroundednessChecker(MeterRegistry meterRegistry) {
        this.grounded = Counter.builder("dolphin.knowledge.groundedness")
                .tag("outcome", "grounded").register(meterRegistry);
        this.unsupported = Counter.builder("dolphin.knowledge.groundedness")
                .tag("outcome", "unsupported").register(meterRegistry);
        this.noEvidence = Counter.builder("dolphin.knowledge.groundedness")
                .tag("outcome", "no_evidence").register(meterRegistry);
        this.coverage = DistributionSummary.builder("dolphin.knowledge.groundedness.fact_coverage")
                .description("回答关键事实在证据中的覆盖率(0~1)")
                .register(meterRegistry);
    }

    /**
     * @param answer   模型回答
     * @param evidence 检索到并交给模型的证据片段
     */
    public Result check(String answer, List<String> evidence) {
        boolean hasEvidence = evidence != null
                && evidence.stream().anyMatch(e -> e != null && !e.isBlank());
        if (!hasEvidence) {
            noEvidence.increment();
            coverage.record(1.0);
            return new Result(false, true, 1.0, List.of());
        }
        if (answer == null || answer.isBlank()) {
            grounded.increment();
            coverage.record(1.0);
            return new Result(true, true, 1.0, List.of());
        }

        String corpus = String.join("\n", evidence).toLowerCase(Locale.ROOT);
        String cleaned = LIST_MARKER.matcher(answer).replaceAll(" ");
        Set<String> facts = extractFacts(cleaned);
        List<String> unsupportedFacts = new ArrayList<>();
        for (String fact : facts) {
            if (!corpus.contains(fact.toLowerCase(Locale.ROOT))) {
                unsupportedFacts.add(fact);
            }
        }
        double factCoverage = facts.isEmpty()
                ? 1.0 : (facts.size() - unsupportedFacts.size()) / (double) facts.size();
        boolean isGrounded = unsupportedFacts.isEmpty();
        if (isGrounded) {
            grounded.increment();
        } else {
            unsupported.increment();
        }
        coverage.record(factCoverage);
        return new Result(true, isGrounded, factCoverage, List.copyOf(unsupportedFacts));
    }

    private static Set<String> extractFacts(String text) {
        Set<String> facts = new LinkedHashSet<>();
        Matcher ids = RESOURCE_ID.matcher(text);
        while (ids.find()) {
            facts.add(ids.group());
        }
        Matcher numbers = SIGNIFICANT_NUMBER.matcher(text);
        while (numbers.find()) {
            facts.add(numbers.group());
        }
        return facts;
    }

    /** 检查结果:evidenceAvailable=是否提供了证据;grounded=无未支撑事实 */
    public record Result(boolean evidenceAvailable, boolean grounded, double factCoverage,
                         List<String> unsupportedFacts) {
    }
}
