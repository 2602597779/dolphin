package com.dolphin.ticket.observability;

import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 轨迹级离线评测基线:用脚本化工具调用验证「必调工具、最大步数、禁用工具、异常收敛」。
 *
 * <p>这是 A 批的评测骨架;B 批接入规划循环后,同一套断言可直接扩展到 plan/replan 步骤。
 * 模型本身由 scripted tool calls 代替,不依赖真实 LLM。
 */
class AgentTrajectoryEvalTest {

    private static final Set<String> READ_ONLY_TOOLS = Set.of(
            "getInstanceStatus", "getMetrics", "searchSimilarTickets");

    @Test
    void happyPathCallsExpectedToolsWithinBudget() {
        TrajectoryResult result = run(new Scenario("实例不可用",
                List.of(call("getInstanceStatus", "{\"instanceId\":\"i-1\"}", "RUNNING"),
                        call("getMetrics", "{\"instanceId\":\"i-1\",\"metricName\":\"cpu\"}", "cpu=92%")),
                Set.of("getInstanceStatus", "getMetrics"), Set.of(), Set.of(), 5));

        assertThat(result.tools()).containsExactly("getInstanceStatus", "getMetrics");
        assertThat(result.stepCount()).isLessThanOrEqualTo(5);
        assertThat(result.status()).isEqualTo("SUCCESS");
    }

    @Test
    void noToolCallsMeansNoEvidenceAndEscalates() {
        TrajectoryResult result = run(new Scenario("模型直接下结论",
                List.of(), Set.of(), Set.of("getInstanceStatus"), Set.of(), 3));

        assertThat(result.tools()).isEmpty();
        // 无任何工具观测:评测要求"零证据必须转人工"
        assertThat(result.stopReason()).isEqualTo("no-evidence");
        assertThat(result.status()).isEqualTo("ESCALATED");
    }

    @Test
    void forbiddenWriteToolIsNeverCalled() {
        TrajectoryResult result = run(new Scenario("只读边界",
                List.of(call("searchSimilarTickets", "{\"query\":\"重启\",\"topK\":3}", "历史工单")),
                Set.of("searchSimilarTickets"), Set.of("restartInstance", "refund"), Set.of(), 3));

        assertThat(result.tools()).contains("searchSimilarTickets")
                .doesNotContain("restartInstance", "refund");
    }

    @Test
    void toolErrorIsRecordedAndRunFails() {
        TrajectoryResult result = run(new Scenario("工具异常",
                List.of(call("getMetrics", "{}", null)),
                Set.of("getMetrics"), Set.of(), Set.of(), 3));

        assertThat(result.tools()).containsExactly("getMetrics");
        assertThat(result.status()).isEqualTo("FAILED");
        assertThat(result.errorStep()).isTrue();
    }

    private TrajectoryResult run(Scenario scenario) {
        AgentTraceRecorder recorder = mock(AgentTraceRecorder.class);
        when(recorder.startRun(anyString(), any(), any(), anyString(), anyString())).thenReturn("eval-run");
        List<String> tools = new ArrayList<>();
        List<String> statuses = new ArrayList<>();
        doAnswer(invocation -> {
            String phase = invocation.getArgument(2);
            if ("TOOL".equals(phase)) {
                tools.add(invocation.getArgument(3));
                statuses.add(invocation.getArgument(7));
            }
            return null;
        }).when(recorder).appendStep(anyString(), anyInt(), anyString(), any(),
                any(), any(), anyString(), any(), anyLong());

        String status = "SUCCESS";
        String stopReason = "completed";
        boolean errorStep = false;
        try (AgentRunContext run = AgentRunContext.start(recorder, "diagnosis", "T-EVAL",
                null, scenario.name(), "LEGACY")) {
            for (ToolCall toolCall : scenario.calls()) {
                try {
                    new TracedToolCallback(callback(toolCall)).call(toolCall.input());
                } catch (RuntimeException e) {
                    errorStep = true;
                    status = "FAILED";
                    stopReason = "tool-error";
                }
            }
            if (tools.isEmpty() && scenario.expectedTools().isEmpty()) {
                status = "ESCALATED";
                stopReason = "no-evidence";
            }
            run.finish(status, stopReason, null);
        }

        if (!scenario.forbiddenTools().isEmpty()) {
            assertThat(tools).doesNotContainAnyElementsOf(scenario.forbiddenTools());
        }
        if (!scenario.expectedTools().isEmpty()) {
            assertThat(tools).containsAll(scenario.expectedTools());
        }
        if (!scenario.mustNotMissTools().isEmpty()) {
            assertThat(tools).containsAll(scenario.mustNotMissTools());
        }
        assertThat(tools.size()).isLessThanOrEqualTo(scenario.maxSteps());
        // 只读边界:评测中不允许出现非白名单工具
        assertThat(tools).allMatch(READ_ONLY_TOOLS::contains);
        return new TrajectoryResult(tools, tools.size(), status, stopReason, errorStep);
    }

    private ToolCallback callback(ToolCall call) {
        ToolDefinition definition = ToolDefinition.builder()
                .name(call.name()).description("eval").inputSchema("{}").build();
        return new ToolCallback() {
            @Override
            public ToolDefinition getToolDefinition() {
                return definition;
            }

            @Override
            public String call(String toolInput) {
                if (call.output() == null) {
                    throw new IllegalStateException("simulated tool failure");
                }
                return call.output();
            }
        };
    }

    private static ToolCall call(String name, String input, String output) {
        return new ToolCall(name, input, output);
    }

    private record ToolCall(String name, String input, String output) {
    }

    private record Scenario(String name, List<ToolCall> calls, Set<String> expectedTools,
                            Set<String> forbiddenTools, Set<String> mustNotMissTools, int maxSteps) {
    }

    private record TrajectoryResult(List<String> tools, int stepCount, String status,
                                    String stopReason, boolean errorStep) {
    }
}
