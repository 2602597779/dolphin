package com.dolphin.ticket.agent.multi;

import com.dolphin.ticket.action.ActionProposal;
import com.dolphin.ticket.action.ActionRegistry;
import com.dolphin.ticket.agent.DiagnosisAgent;
import com.dolphin.ticket.infra.audit.AuditLogger;
import com.dolphin.ticket.observability.AgentRunContext;
import com.dolphin.ticket.observability.AgentTraceRecorder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 多 Agent 最小闭环:派发→调查→评审→裁决,以及评审拒绝/调查异常收敛。 */
class MultiAgentCoordinatorTest {

    private final AgentTraceRecorder recorder = mock(AgentTraceRecorder.class);
    private final AuditLogger auditLogger = mock(AuditLogger.class);
    private final ActionRegistry actionRegistry = mock(ActionRegistry.class);
    private final List<String> phases = new ArrayList<>();
    private final AtomicReference<String> finishStatus = new AtomicReference<>();
    private final AtomicReference<String> stopReason = new AtomicReference<>();

    private MultiAgentCoordinator coordinator;

    @BeforeEach
    void setUp() {
        MultiAgentProperties properties = new MultiAgentProperties();
        coordinator = new MultiAgentCoordinator(new ProposalReviewer(properties), actionRegistry,
                recorder, auditLogger);
        when(recorder.startRun(anyString(), any(), any(), anyString(), anyString())).thenReturn("run-multi");
        doAnswer(inv -> {
            phases.add(inv.getArgument(2) + ":" + inv.getArgument(6));
            return null;
        }).when(recorder).appendStep(anyString(), anyInt(), anyString(), any(),
                any(), any(), anyString(), any(), anyLong());
        doAnswer(inv -> {
            finishStatus.set(inv.getArgument(1));
            stopReason.set(inv.getArgument(2));
            return null;
        }).when(recorder).finishRun(anyString(), anyString(), any(), any(), anyLong());
    }

    @Test
    void approvedOutcomePassesThroughWithHandoffTrace() {
        when(actionRegistry.isKnown("restartInstance")).thenReturn(true);
        DiagnosisAgent.DiagnosisOutcome outcome = new DiagnosisAgent.DiagnosisOutcome(
                "根因:CPU 过载", new ActionProposal("restartInstance", "i-1", Map.of(), 0.9), false);

        DiagnosisAgent.DiagnosisOutcome result = coordinator.diagnose(
                (t, ten, raw, cls, sim, hist) -> outcome,
                "T1", "cust-001", "实例不可用", Map.of(), "", "");

        assertThat(result).isSameAs(outcome);
        assertThat(finishStatus.get()).isEqualTo(AgentRunContext.STATUS_SUCCESS);
        assertThat(stopReason.get()).isEqualTo("accepted");
        assertThat(phases).contains("DISPATCH:OK", "HANDOFF:OK", "REVIEW:OK",
                "REMEDIATE:OK", "VERIFY:OK", "DECISION:OK");
        verify(auditLogger).log(eq("T1"), eq("agent-handoff"),
                contains("COMMANDER->INVESTIGATOR"));
        verify(auditLogger).log(eq("T1"), eq("agent-handoff"),
                contains("INVESTIGATOR->REVIEWER"));
        verify(auditLogger).log(eq("T1"), eq("agent-handoff"),
                contains("REMEDIATOR->VERIFIER"));
    }

    @Test
    void unknownActionIsRejectedByVerifier() {
        when(actionRegistry.isKnown("restartInstance")).thenReturn(false);
        DiagnosisAgent.DiagnosisOutcome outcome = new DiagnosisAgent.DiagnosisOutcome(
                "根因:CPU 过载", new ActionProposal("restartInstance", "i-1", Map.of(), 0.9), false);

        DiagnosisAgent.DiagnosisOutcome result = coordinator.diagnose(
                (t, ten, raw, cls, sim, hist) -> outcome,
                "T6", null, "实例不可用", Map.of(), "", "");

        assertThat(result.proposalInvalid()).isTrue();
        assertThat(result.report()).contains("verifier-rejected");
        assertThat(finishStatus.get()).isEqualTo(AgentRunContext.STATUS_ESCALATED);
        assertThat(stopReason.get()).isEqualTo("verifier-rejected");
        assertThat(phases).contains("VERIFY:OK");
    }

    @Test
    void invalidProposalIsRejectedAndEscalated() {
        DiagnosisAgent.DiagnosisOutcome outcome = new DiagnosisAgent.DiagnosisOutcome(
                "诊断报告", null, true);

        DiagnosisAgent.DiagnosisOutcome result = coordinator.diagnose(
                (t, ten, raw, cls, sim, hist) -> outcome,
                "T2", null, "实例不可用", Map.of(), "", "");

        assertThat(result.proposalInvalid()).isTrue();
        assertThat(result.proposal()).isNull();
        assertThat(result.report()).contains("转人工").contains("review-rejected");
        assertThat(finishStatus.get()).isEqualTo(AgentRunContext.STATUS_ESCALATED);
        assertThat(stopReason.get()).isEqualTo("review-rejected");
    }

    @Test
    void lowConfidenceProposalIsRejected() {
        DiagnosisAgent.DiagnosisOutcome outcome = new DiagnosisAgent.DiagnosisOutcome(
                "根因:磁盘满", new ActionProposal("cleanDisk", "i-2", Map.of(), 0.4), false);

        DiagnosisAgent.DiagnosisOutcome result = coordinator.diagnose(
                (t, ten, raw, cls, sim, hist) -> outcome,
                "T3", null, "磁盘告警", Map.of(), "", "");

        assertThat(result.proposalInvalid()).isTrue();
        assertThat(finishStatus.get()).isEqualTo(AgentRunContext.STATUS_ESCALATED);
    }

    @Test
    void reportWithoutWriteProposalIsApproved() {
        DiagnosisAgent.DiagnosisOutcome outcome = new DiagnosisAgent.DiagnosisOutcome(
                "根因:配置说明缺失,无需写操作", null, false);

        DiagnosisAgent.DiagnosisOutcome result = coordinator.diagnose(
                (t, ten, raw, cls, sim, hist) -> outcome,
                "T4", null, "咨询", Map.of(), "", "");

        assertThat(result).isSameAs(outcome);
        assertThat(finishStatus.get()).isEqualTo(AgentRunContext.STATUS_SUCCESS);
    }

    @Test
    void investigatorFailureEscalates() {
        DiagnosisAgent.DiagnosisOutcome result = coordinator.diagnose(
                (t, ten, raw, cls, sim, hist) -> {
                    throw new IllegalStateException("model down");
                },
                "T5", null, "实例不可用", Map.of(), "", "");

        assertThat(result.proposalInvalid()).isTrue();
        assertThat(result.report()).contains("investigator-error");
        assertThat(finishStatus.get()).isEqualTo(AgentRunContext.STATUS_ESCALATED);
        assertThat(stopReason.get()).isEqualTo("investigator-error");
    }
}
