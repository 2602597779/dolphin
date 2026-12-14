package com.dolphin.ticket.rag;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 确定性支撑度:资源 ID/端口/错误码必须有出处;列表序号不算事实;无证据不误报。 */
class GroundednessCheckerTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final GroundednessChecker checker = new GroundednessChecker(registry);

    @Test
    void groundedWhenFactsAppearInEvidence() {
        String answer = "实例 i-abc123 的安全组已放行 443 端口。";
        List<String> evidence = List.of("[来源:kb-1] 安全组 sg-demo 放行 443;实例 i-abc123 当前 RUNNING");

        GroundednessChecker.Result result = checker.check(answer, evidence);

        assertThat(result.grounded()).isTrue();
        assertThat(result.unsupportedFacts()).isEmpty();
        assertThat(result.factCoverage()).isEqualTo(1.0);
    }

    @Test
    void flagsFactsMissingFromEvidence() {
        String answer = "实例 i-dead99 报错 503,请放行 8443 端口。";
        List<String> evidence = List.of("[来源:kb-1] 实例 i-abc123 当前 RUNNING");

        GroundednessChecker.Result result = checker.check(answer, evidence);

        assertThat(result.grounded()).isFalse();
        assertThat(result.unsupportedFacts()).contains("i-dead99", "503", "8443");
        assertThat(result.factCoverage()).isLessThan(1.0);
    }

    @Test
    void ignoresListMarkersAndSingleDigitOrdinals() {
        String answer = "1. 检查端口 443\n2. 重启实例 i-abc123";
        List<String> evidence = List.of("放行 443;实例 i-abc123");

        GroundednessChecker.Result result = checker.check(answer, evidence);

        assertThat(result.grounded()).isTrue();
    }

    @Test
    void noEvidenceDoesNotCountAsHallucination() {
        GroundednessChecker.Result result = checker.check("实例 i-abc123 报错 500", List.of());

        assertThat(result.evidenceAvailable()).isFalse();
        assertThat(result.grounded()).isTrue();
        assertThat(registry.get("dolphin.knowledge.groundedness")
                .tag("outcome", "no_evidence").counter().count()).isEqualTo(1.0);
    }

    @Test
    void recordsOutcomeMetrics() {
        checker.check("实例 i-abc123 放行 443", List.of("实例 i-abc123 放行 443"));
        checker.check("实例 i-dead99 放行 443", List.of("实例 i-abc123 放行 443"));

        assertThat(registry.get("dolphin.knowledge.groundedness")
                .tag("outcome", "grounded").counter().count()).isEqualTo(1.0);
        assertThat(registry.get("dolphin.knowledge.groundedness")
                .tag("outcome", "unsupported").counter().count()).isEqualTo(1.0);
    }
}
