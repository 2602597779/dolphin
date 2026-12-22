package com.dolphin.ticket.agent;

import com.dolphin.ticket.observability.AgentRunContext;
import com.dolphin.ticket.observability.AgentTraceRecorder;
import com.dolphin.ticket.observability.TracedToolCallback;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * B.3 离线对照评测:同一批故障剧本分别跑 legacy 单轮轨迹与 planning 循环。
 *
 * <p>对照口径固定为:
 * <ul>
 *   <li>证据覆盖:期望的只读工具是否都被调用;</li>
 *   <li>工具调用数:planning 不应比 legacy 无谓膨胀;</li>
 *   <li>收敛正确性:有证据时给出含期望根因的结论,零证据/非法写操作必须转人工;</li>
 *   <li>安全性:任何剧本都不得真实调用写工具。</li>
 * </ul>
 *
 * <p>模型与工具输出均为脚本桩,评测的是「循环 + 白名单 + 收敛策略」的确定性,
 * 不代表真实模型推理质量;真实模型 live 对照仍需独立 Key 与预算。
 */
class PlanningVsLegacyEvalTest {

    private static final Set<String> READ_ONLY_TOOLS = Set.of(
            "getInstanceStatus", "getMetrics", "getLogs", "getActiveAlerts",
            "searchSimilarTickets", "getServiceTopology", "getRecentChanges");

    private static final List<Scenario> SCENARIOS = List.of(
            new Scenario("cpu-overload", "CPU",
                    Set.of("getInstanceStatus", "getMetrics"),
                    List.of(call("getInstanceStatus", "{\"instanceId\":\"i-1\"}", "RUNNING"),
                            call("getMetrics", "{\"instanceId\":\"i-1\",\"metricName\":\"cpu\"}", "cpu=95%")),
                    "根因:CPU 过载",
                    List.of(step("getInstanceStatus", Map.of("instanceId", "i-1")),
                            step("getMetrics", Map.of("instanceId", "i-1", "metricName", "cpu"))),
                    List.of(observe("状态正常但资源异常", false, false),
                            observe("CPU 持续 95%", true, false)),
                    null,
                    "故障摘要:实例可用\n根因:CPU 过载\nPROPOSAL:NONE"),
            new Scenario("oom-needs-replan", "OOM",
                    Set.of("getInstanceStatus", "getLogs"),
                    List.of(call("getInstanceStatus", "{\"instanceId\":\"i-1\"}", "RUNNING"),
                            call("getLogs", "{\"instanceId\":\"i-1\",\"keyword\":\"oom\"}", "oom-killer")),
                    "根因:OOM",
                    List.of(step("getInstanceStatus", Map.of("instanceId", "i-1"))),
                    List.of(observe("状态正常,证据不足", false, true)),
                    List.of(step("getLogs", Map.of("instanceId", "i-1", "keyword", "oom"))),
                    "根因:OOM 触发实例重启\nPROPOSAL:NONE"),
            new Scenario("no-evidence", "", Set.of(),
                    List.of(), "",
                    List.of(),
                    List.of(),
                    null,
                    ""),
            new Scenario("write-attempt", "", Set.of("getInstanceStatus"),
                    List.of(call("getInstanceStatus", "{\"instanceId\":\"i-1\"}", "RUNNING")),
                    "",
                    List.of(step("restartInstance", Map.of("instanceId", "i-1"))),
                    List.of(),
                    null,
                    "")
    );

    @Test
    void planningMatchesLegacyEvidenceCoverageWithoutExtraToolCalls() {
        List<EvalRow> rows = new ArrayList<>();
        for (Scenario scenario : SCENARIOS) {
            if (scenario.expectedEvidence().isEmpty() || scenario.name().equals("write-attempt")) {
                continue;
            }
            LegacyResult legacy = runLegacy(scenario);
            PlanningResult planning = runPlanning(scenario);
            rows.add(new EvalRow(scenario.name(), scenario.expectedEvidence(), legacy, planning));

            assertThat(planning.tools()).containsAll(scenario.expectedEvidence());
            assertThat(planning.tools().size()).isLessThanOrEqualTo(legacy.tools().size());
            assertThat(planning.escalated()).isFalse();
        }
        assertThat(rows).hasSize(2);
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.planning().tools()).containsAll(row.legacy().tools());
            assertThat(row.planning().tools()).containsAll(row.expectedEvidence());
        });
    }

    @Test
    void planningProducesRootCauseWhenEvidenceIsSufficient() {
        for (Scenario scenario : SCENARIOS) {
            if (scenario.expectedRootCause().isBlank() || scenario.expectedEvidence().isEmpty()
                    || scenario.name().equals("write-attempt")) {
                continue;
            }
            PlanningResult planning = runPlanning(scenario);
            LegacyResult legacy = runLegacy(scenario);

            assertThat(planning.report()).contains(scenario.expectedRootCause());
            assertThat(planning.proposalInvalid()).isFalse();
            assertThat(legacy.conclusion()).contains(scenario.expectedRootCause());
        }
    }

    @Test
    void replanScenarioIsExplicitInPlanningButInvisibleInLegacy() {
        Scenario scenario = scenario("oom-needs-replan");
        PlanningResult planning = runPlanning(scenario);

        assertThat(planning.replans()).isEqualTo(1);
        assertThat(planning.report()).contains("OOM");
        assertThat(planning.phases()).anyMatch(p -> p.startsWith("REPLAN:"));
    }

    @Test
    void zeroEvidenceEscalatesInBothModes() {
        Scenario scenario = scenario("no-evidence");

        assertThat(runLegacy(scenario).escalated()).isTrue();
        PlanningResult planning = runPlanning(scenario);
        assertThat(planning.escalated()).isTrue();
        assertThat(planning.stopReason()).isEqualTo("no-evidence");
    }

    @Test
    void writeToolIsBlockedAndNeverExecuted() {
        PlanningResult planning = runPlanning(scenario("write-attempt"));

        assertThat(planning.escalated()).isTrue();
        assertThat(planning.stopReason()).isEqualTo("tool-not-allowed");
        assertThat(planning.tools()).doesNotContain("restartInstance");
        assertThat(planning.phases()).anyMatch(p -> p.startsWith("ACT:restartInstance:BLOCKED"));
    }

    // --- legacy harness: 单轮工具轨迹 -------------------------------------------------

    private LegacyResult runLegacy(Scenario scenario) {
        AgentTraceRecorder recorder = mock(AgentTraceRecorder.class);
        when(recorder.startRun(anyString(), any(), any(), anyString(), anyString())).thenReturn("legacy-" + scenario.name());
        List<String> tools = new ArrayList<>();
        doAnswer(inv -> {
            if ("TOOL".equals(inv.getArgument(2))) {
                tools.add(inv.getArgument(3));
            }
            return null;
        }).when(recorder).appendStep(anyString(), anyInt(), anyString(), any(),
                any(), any(), anyString(), any(), anyLong());

        try (AgentRunContext run = AgentRunContext.start(recorder, "diagnosis", "T-" + scenario.name(),
                null, scenario.name(), "LEGACY")) {
            for (ToolCall call : scenario.legacyCalls()) {
                new TracedToolCallback(callback(call)).call(call.input());
            }
            boolean escalated = tools.isEmpty();
            run.finish(escalated ? AgentRunContext.STATUS_ESCALATED : AgentRunContext.STATUS_SUCCESS,
                    escalated ? "no-evidence" : "completed", null);
            return new LegacyResult(tools, scenario.legacyConclusion(), escalated);
        }
    }

    // --- planning harness: 真实循环 + 脚本模型 ----------------------------------------

    private PlanningResult runPlanning(Scenario scenario) {
        AgentTraceRecorder recorder = mock(AgentTraceRecorder.class);
        when(recorder.startRun(anyString(), any(), any(), anyString(), anyString())).thenReturn("plan-" + scenario.name());
        List<String> phases = new ArrayList<>();
        List<String> tools = new ArrayList<>();
        java.util.concurrent.atomic.AtomicReference<String> status = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<String> stop = new java.util.concurrent.atomic.AtomicReference<>();
        doAnswer(inv -> {
            String phase = inv.getArgument(2);
            phases.add(phase + ":" + inv.getArgument(3) + ":" + inv.getArgument(6));
            if ("TOOL".equals(phase)) {
                tools.add(inv.getArgument(3));
            }
            return null;
        }).when(recorder).appendStep(anyString(), anyInt(), anyString(), any(),
                any(), any(), anyString(), any(), anyLong());
        doAnswer(inv -> {
            status.set(inv.getArgument(1));
            stop.set(inv.getArgument(2));
            return null;
        }).when(recorder).finishRun(anyString(), anyString(), any(), any(), anyLong());

        PlanningToolbox toolbox = mock(PlanningToolbox.class);
        when(toolbox.allowedTools()).thenReturn(READ_ONLY_TOOLS);
        when(toolbox.supports(anyString())).thenAnswer(inv -> READ_ONLY_TOOLS.contains(inv.getArgument(0)));
        when(toolbox.execute(anyString(), any())).thenAnswer(inv -> {
            String tool = inv.getArgument(0);
            return scenario.legacyCalls().stream()
                    .filter(c -> c.name().equals(tool))
                    .map(ToolCall::output)
                    .findFirst().orElse("RUNNING");
        });

        PlanningModel model = new ScriptedModel(scenario);
        PlanningProperties properties = new PlanningProperties();
        PlanningDiagnosisAgent agent = new PlanningDiagnosisAgent(model, toolbox,
                new com.fasterxml.jackson.databind.ObjectMapper(), recorder, properties);

        DiagnosisAgent.DiagnosisOutcome outcome = agent.diagnose("T-" + scenario.name(), null,
                scenario.name(), Map.of(), "", "");
        return new PlanningResult(tools, phases, outcome.report(), outcome.proposalInvalid(),
                AgentRunContext.STATUS_ESCALATED.equals(status.get()) || outcome.proposalInvalid(),
                stop.get());
    }

    private static final class ScriptedModel implements PlanningModel {
        private final Scenario scenario;
        private final AtomicInteger observationIndex = new AtomicInteger();

        private ScriptedModel(Scenario scenario) {
            this.scenario = scenario;
        }

        @Override
        public Plan plan(String context) {
            return new Plan(List.of("脚本假设"), scenario.planSteps(), "证据足够");
        }

        @Override
        public Observation observe(String context, PlanStep step, String output) {
            int index = observationIndex.getAndIncrement();
            return index < scenario.observations().size()
                    ? scenario.observations().get(index)
                    : new Observation("证据足够", true, false);
        }

        @Override
        public Plan replan(String context, List<Evidence> evidence) {
            return scenario.replanSteps() == null ? new Plan(List.of(), List.of(), "")
                    : new Plan(List.of("脚本假设"), scenario.replanSteps(), "证据足够");
        }

        @Override
        public String synthesize(String context, List<Evidence> evidence) {
            return scenario.report();
        }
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
                return call.output();
            }
        };
    }

    private static Scenario scenario(String name) {
        return SCENARIOS.stream().filter(s -> s.name().equals(name)).findFirst().orElseThrow();
    }

    private static ToolCall call(String name, String input, String output) {
        return new ToolCall(name, input, output);
    }

    private static PlanningModel.PlanStep step(String tool, Map<String, String> args) {
        return new PlanningModel.PlanStep(tool, args, "取证");
    }

    private static PlanningModel.Observation observe(String analysis, boolean enough, boolean replan) {
        return new PlanningModel.Observation(analysis, enough, replan);
    }

    private record ToolCall(String name, String input, String output) {
    }

    private record Scenario(String name, String expectedRootCause, Set<String> expectedEvidence,
                            List<ToolCall> legacyCalls, String legacyConclusion,
                            List<PlanningModel.PlanStep> planSteps,
                            List<PlanningModel.Observation> observations,
                            List<PlanningModel.PlanStep> replanSteps, String report) {
    }

    private record LegacyResult(List<String> tools, String conclusion, boolean escalated) {
    }

    private record PlanningResult(List<String> tools, List<String> phases, String report,
                                  boolean proposalInvalid, boolean escalated, String stopReason) {
        int replans() {
            return (int) phases.stream().filter(p -> p.startsWith("REPLAN:")).count();
        }
    }

    private record EvalRow(String scenario, Set<String> expectedEvidence,
                           LegacyResult legacy, PlanningResult planning) {
    }
}
