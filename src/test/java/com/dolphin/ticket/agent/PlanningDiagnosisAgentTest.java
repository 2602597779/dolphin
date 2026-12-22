package com.dolphin.ticket.agent;

import com.dolphin.ticket.observability.AgentTraceRecorder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 规划式诊断的确定性循环:计划→工具→观察→重规划→综合,以及预算/非法工具/异常/无证据收敛。
 */
class PlanningDiagnosisAgentTest {

    private final PlanningModel model = mock(PlanningModel.class);
    private final PlanningToolbox toolbox = mock(PlanningToolbox.class);
    private final AgentTraceRecorder recorder = mock(AgentTraceRecorder.class);

    private PlanningProperties properties;
    private PlanningDiagnosisAgent agent;
    private final List<String> phases = new java.util.ArrayList<>();
    private final AtomicReference<String> finishStatus = new AtomicReference<>();
    private final AtomicReference<String> stopReason = new AtomicReference<>();

    @BeforeEach
    void setUp() {
        properties = new PlanningProperties();
        agent = new PlanningDiagnosisAgent(model, toolbox, new com.fasterxml.jackson.databind.ObjectMapper(),
                recorder, properties);
        when(recorder.startRun(anyString(), any(), any(), anyString(), anyString())).thenReturn("run-b");
        when(toolbox.allowedTools()).thenReturn(Set.of("getInstanceStatus", "getMetrics",
                "getLogs", "getActiveAlerts", "searchSimilarTickets"));
        when(toolbox.supports(anyString())).thenAnswer(inv ->
                Set.of("getInstanceStatus", "getMetrics", "getLogs", "getActiveAlerts",
                        "searchSimilarTickets").contains(inv.getArgument(0)));
        when(toolbox.execute(anyString(), any())).thenReturn("RUNNING");
        doAnswer(inv -> {
            phases.add(inv.getArgument(2) + ":" + inv.getArgument(3)
                    + ":" + inv.getArgument(6));
            return null;
        }).when(recorder).appendStep(anyString(), anyInt(), anyString(), any(), any(),
                any(), anyString(), any(), anyLong());
        doAnswer(inv -> {
            finishStatus.set(inv.getArgument(1));
            stopReason.set(inv.getArgument(2));
            return null;
        }).when(recorder).finishRun(anyString(), anyString(), any(), any(), anyLong());
    }

    @Test
    void happyPathPlansExecutesObservesAndSynthesizes() {
        when(model.plan(anyString())).thenReturn(plan(step("getInstanceStatus", Map.of("instanceId", "i-1")),
                step("getMetrics", Map.of("instanceId", "i-1", "metricName", "cpu"))));
        when(model.observe(anyString(), any(), anyString()))
                .thenReturn(new PlanningModel.Observation("实例不可达", false, false))
                .thenReturn(new PlanningModel.Observation("CPU 异常", true, false));
        when(model.synthesize(anyString(), any())).thenReturn(
                "故障摘要:实例不可达\n根因:CPU 过载\nPROPOSAL:{\"action\":\"restartInstance\","
                        + "\"target\":\"i-1\",\"params\":{},\"confidence\":0.9}");

        DiagnosisAgent.DiagnosisOutcome outcome = agent.diagnose("T1", "cust-001", "实例连不上",
                Map.of("product", "ECS", "urgency", "高"), "相似工单", "");

        assertThat(outcome.proposalInvalid()).isFalse();
        assertThat(outcome.proposal().action()).isEqualTo("restartInstance");
        assertThat(finishStatus.get()).isEqualTo("SUCCESS");
        assertThat(stopReason.get()).isEqualTo("completed");
        assertThat(phases).contains("PLAN:null:OK", "ACT:getInstanceStatus:OK",
                "TOOL:getInstanceStatus:OK", "OBSERVE:null:OK", "SYNTHESIZE:null:OK");
        // 两个工具各一次 TOOL 步骤
        assertThat(phases.stream().filter(p -> p.startsWith("TOOL:")).count()).isEqualTo(2);
    }

    @Test
    void replanAddsStepsAndRecordsReplanPhase() {
        when(model.plan(anyString())).thenReturn(plan(step("getInstanceStatus", Map.of("instanceId", "i-1"))));
        when(model.observe(anyString(), any(), anyString()))
                .thenReturn(new PlanningModel.Observation("状态正常,证据不足", false, true))
                .thenReturn(new PlanningModel.Observation("日志显示 OOM", true, false));
        when(model.replan(anyString(), any())).thenReturn(
                plan(step("getLogs", Map.of("instanceId", "i-1", "keyword", "oom"))));
        when(model.synthesize(anyString(), any())).thenReturn("报告\nPROPOSAL:NONE");

        DiagnosisAgent.DiagnosisOutcome outcome = agent.diagnose("T2", null, "实例异常",
                Map.of(), "", "");

        assertThat(outcome.proposalInvalid()).isFalse();
        assertThat(phases).anyMatch(p -> p.startsWith("REPLAN:"));
        assertThat(phases).anyMatch(p -> p.startsWith("TOOL:getLogs:"));
        assertThat(finishStatus.get()).isEqualTo("SUCCESS");
    }

    @Test
    void unsupportedToolFailsClosed() {
        when(model.plan(anyString())).thenReturn(plan(step("restartInstance", Map.of("instanceId", "i-1"))));

        DiagnosisAgent.DiagnosisOutcome outcome = agent.diagnose("T3", null, "实例异常",
                Map.of(), "", "");

        assertThat(outcome.proposalInvalid()).isTrue();
        assertThat(finishStatus.get()).isEqualTo("ESCALATED");
        assertThat(stopReason.get()).isEqualTo("tool-not-allowed");
        assertThat(phases).anyMatch(p -> p.startsWith("ACT:restartInstance:BLOCKED"));
    }

    @Test
    void toolErrorFailsClosed() {
        when(model.plan(anyString())).thenReturn(plan(step("getMetrics", Map.of("instanceId", "i-1"))));
        doThrow(new IllegalStateException("cloud timeout")).when(toolbox)
                .execute(eq("getMetrics"), any());

        DiagnosisAgent.DiagnosisOutcome outcome = agent.diagnose("T4", null, "实例异常",
                Map.of(), "", "");

        assertThat(outcome.proposalInvalid()).isTrue();
        assertThat(finishStatus.get()).isEqualTo("FAILED");
        assertThat(stopReason.get()).isEqualTo("tool-error");
        assertThat(phases).anyMatch(p -> p.startsWith("TOOL:getMetrics:ERROR"));
    }

    @Test
    void emptyPlanMeansNoEvidenceAndEscalates() {
        when(model.plan(anyString())).thenReturn(plan());

        DiagnosisAgent.DiagnosisOutcome outcome = agent.diagnose("T5", null, "实例异常",
                Map.of(), "", "");

        assertThat(outcome.proposalInvalid()).isTrue();
        assertThat(finishStatus.get()).isEqualTo("ESCALATED");
        assertThat(stopReason.get()).isEqualTo("no-evidence");
    }

    @Test
    void stepBudgetExhaustionStopsBeforeNextStep() {
        properties.setMaxSteps(1);
        when(model.plan(anyString())).thenReturn(plan(
                step("getInstanceStatus", Map.of("instanceId", "i-1")),
                step("getMetrics", Map.of("instanceId", "i-1"))));
        when(model.observe(anyString(), any(), anyString()))
                .thenReturn(new PlanningModel.Observation("还不够", false, false));

        DiagnosisAgent.DiagnosisOutcome outcome = agent.diagnose("T6", null, "实例异常",
                Map.of(), "", "");

        assertThat(outcome.proposalInvalid()).isTrue();
        assertThat(finishStatus.get()).isEqualTo("BUDGET_EXHAUSTED");
        assertThat(stopReason.get()).isEqualTo("budget-exhausted");
        assertThat(phases.stream().filter(p -> p.startsWith("TOOL:")).count()).isEqualTo(1);
    }

    @Test
    void invalidSynthesisContractEscalates() {
        when(model.plan(anyString())).thenReturn(plan(step("getInstanceStatus", Map.of("instanceId", "i-1"))));
        when(model.observe(anyString(), any(), anyString()))
                .thenReturn(new PlanningModel.Observation("实例不可达", true, false));
        when(model.synthesize(anyString(), any())).thenReturn("没有契约行的报告");

        DiagnosisAgent.DiagnosisOutcome outcome = agent.diagnose("T7", null, "实例异常",
                Map.of(), "", "");

        assertThat(outcome.proposalInvalid()).isTrue();
        assertThat(finishStatus.get()).isEqualTo("ESCALATED");
        assertThat(stopReason.get()).isEqualTo("proposal-invalid");
    }

    @Test
    void planFailureFailsClosed() {
        when(model.plan(anyString())).thenThrow(new IllegalStateException("bad json"));

        DiagnosisAgent.DiagnosisOutcome outcome = agent.diagnose("T8", null, "实例异常",
                Map.of(), "", "");

        assertThat(outcome.proposalInvalid()).isTrue();
        assertThat(finishStatus.get()).isEqualTo("FAILED");
        assertThat(stopReason.get()).isEqualTo("plan-error");
    }

    @Test
    void durationBudgetIsConfigurable() {
        properties.setMaxDuration(Duration.ofMillis(-1));
        when(model.plan(anyString())).thenReturn(plan(step("getInstanceStatus", Map.of("instanceId", "i-1"))));

        DiagnosisAgent.DiagnosisOutcome outcome = agent.diagnose("T9", null, "实例异常",
                Map.of(), "", "");

        assertThat(outcome.proposalInvalid()).isTrue();
        assertThat(stopReason.get()).isEqualTo("budget-exhausted");
    }

    private static PlanningModel.Plan plan(PlanningModel.PlanStep... steps) {
        return new PlanningModel.Plan(List.of("根因假设"), List.of(steps), "证据足够");
    }

    private static PlanningModel.PlanStep step(String tool, Map<String, String> args) {
        return new PlanningModel.PlanStep(tool, args, "取证");
    }
}
