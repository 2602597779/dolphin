package com.dolphin.ticket.agent.multi;

import com.dolphin.ticket.action.ActionProposal;
import com.dolphin.ticket.action.ActionRegistry;
import com.dolphin.ticket.agent.DiagnosisAgent;
import com.dolphin.ticket.infra.audit.AuditLogger;
import com.dolphin.ticket.observability.AgentRunContext;
import com.dolphin.ticket.observability.AgentTraceRecorder;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 多 Agent 协作最小闭环:COMMANDER 派发 → INVESTIGATOR 调查 → REVIEWER 评审 → COMMANDER 裁决。
 *
 * <p>调查角色复用既有 legacy/planning 诊断(通过 {@link Investigator} 注入),因此不重复实现推理;
 * 评审是确定性规则({@link ProposalReviewer}),不引入新的模型调用。评审不通过时收敛为
 * proposalInvalid=true,沿既有路由转人工;通过时行为与单 Agent 完全一致。
 *
 * <p>每次协作的 handoff 与角色产出同时写入 {@link AgentBoard} 与 V20 轨迹(agent_name=
 * {@code diagnosis-multi},mode={@code MULTI}),可回放「谁在什么时候把什么交给了谁」。
 */
@Component
public class MultiAgentCoordinator {

    /** 调查角色:与既有诊断 Agent 的签名一致 */
    @FunctionalInterface
    public interface Investigator {
        DiagnosisAgent.DiagnosisOutcome diagnose(String ticketId, String tenantId, String rawMessage,
                                                 Map<String, Object> classification,
                                                 String similarTickets, String history);
    }

    private final ProposalReviewer reviewer;
    private final ActionRegistry actionRegistry;
    private final AgentTraceRecorder traceRecorder;
    private final AuditLogger auditLogger;

    public MultiAgentCoordinator(ProposalReviewer reviewer, ActionRegistry actionRegistry,
                                 AgentTraceRecorder traceRecorder, AuditLogger auditLogger) {
        this.reviewer = reviewer;
        this.actionRegistry = actionRegistry;
        this.traceRecorder = traceRecorder;
        this.auditLogger = auditLogger;
    }

    public DiagnosisAgent.DiagnosisOutcome diagnose(Investigator investigator, String ticketId,
                                                    String tenantId, String rawMessage,
                                                    Map<String, Object> classification,
                                                    String similarTickets, String history) {
        AgentBoard board = new AgentBoard();
        try (AgentRunContext run = AgentRunContext.start(traceRecorder, "diagnosis-multi",
                ticketId, tenantId, "多 Agent 协作诊断:调查→评审→裁决", "MULTI")) {
            dispatch(board, run, ticketId);

            DiagnosisAgent.DiagnosisOutcome outcome;
            try {
                outcome = investigator.diagnose(ticketId, tenantId, rawMessage,
                        classification, similarTickets, history);
            } catch (RuntimeException e) {
                board.record(AgentRole.INVESTIGATOR, "RESULT", "调查失败: " + e.getMessage(), "ERROR");
                return escalate(board, run, ticketId, new DiagnosisAgent.DiagnosisOutcome("", null, true),
                        "investigator-error");
            }
            board.record(AgentRole.INVESTIGATOR, "RESULT", outcome.report(),
                    outcome.proposalInvalid() ? "INVALID" : "OK");
            board.handoff(AgentRole.INVESTIGATOR, AgentRole.REVIEWER, "提交诊断与动作建议评审");
            run.step("HANDOFF", "INVESTIGATOR -> REVIEWER", summarize(outcome), "OK");

            ProposalReviewer.Verdict verdict = reviewer.review(outcome);
            board.record(AgentRole.REVIEWER, "VERDICT", verdict.reason(),
                    verdict.approved() ? "APPROVED" : "REJECTED");
            run.step("REVIEW", verdict.reason(), verdict.approved() ? "通过" : "拒绝", "OK");

            if (!verdict.approved()) {
                board.handoff(AgentRole.REVIEWER, AgentRole.COMMANDER, verdict.reason());
                return escalate(board, run, ticketId, outcome, "review-rejected");
            }

            if (outcome.proposal() != null) {
                // 仅生成处置意图,不执行;真实执行仍由审批令牌 + ActionExecutor 完成
                board.handoff(AgentRole.REVIEWER, AgentRole.REMEDIATOR, "评审通过,生成处置意图");
                String intent = renderIntent(outcome.proposal());
                board.record(AgentRole.REMEDIATOR, "INTENT", intent, "OK");
                run.step("REMEDIATE", intent, "待审批执行", "OK");

                board.handoff(AgentRole.REMEDIATOR, AgentRole.VERIFIER, "校验处置意图");
                String verify = verifyIntent(outcome.proposal());
                boolean verified = verify == null;
                board.record(AgentRole.VERIFIER, "VERDICT", verified ? "处置意图合法" : verify,
                        verified ? "VERIFIED" : "REJECTED");
                run.step("VERIFY", intent, verified ? "通过" : verify, "OK");
                if (!verified) {
                    board.handoff(AgentRole.VERIFIER, AgentRole.COMMANDER, verify);
                    return escalate(board, run, ticketId, outcome, "verifier-rejected");
                }
                board.handoff(AgentRole.VERIFIER, AgentRole.COMMANDER, "处置意图校验通过");
            } else {
                board.handoff(AgentRole.REVIEWER, AgentRole.COMMANDER, verdict.reason());
            }
            board.record(AgentRole.COMMANDER, "DECISION", "通过评审,进入既有审批/执行链", "OK");
            run.step("DECISION", "COMMANDER", "通过评审,进入既有审批/执行链", "OK");
            run.finish(AgentRunContext.STATUS_SUCCESS, "accepted",
                    outcome.proposal() == null ? null : outcome.proposal().confidence());
            audit(ticketId, board);
            return outcome;
        }
    }

    private void dispatch(AgentBoard board, AgentRunContext run, String ticketId) {
        board.record(AgentRole.COMMANDER, "DISPATCH", "接收工单并派发调查", "OK");
        board.handoff(AgentRole.COMMANDER, AgentRole.INVESTIGATOR, "按分诊结果调查故障");
        run.step("DISPATCH", "ticket=" + ticketId, "COMMANDER -> INVESTIGATOR", "OK");
    }

    private DiagnosisAgent.DiagnosisOutcome escalate(AgentBoard board, AgentRunContext run,
                                                     String ticketId,
                                                     DiagnosisAgent.DiagnosisOutcome outcome,
                                                     String stopReason) {
        board.record(AgentRole.COMMANDER, "DECISION", "转人工: " + stopReason, "ESCALATED");
        run.step("DECISION", "COMMANDER", "转人工: " + stopReason, "ESCALATED");
        run.finish(AgentRunContext.STATUS_ESCALATED, stopReason, null);
        audit(ticketId, board);
        String report = outcome.report() == null ? "" : outcome.report();
        return new DiagnosisAgent.DiagnosisOutcome(report + "\n\n[评审] 转人工: " + stopReason,
                null, true);
    }

    private String verifyIntent(ActionProposal proposal) {
        if (!actionRegistry.isKnown(proposal.action())) {
            return "动作未注册: " + proposal.action();
        }
        if (proposal.target() == null || proposal.target().isBlank()) {
            return "处置目标为空";
        }
        return null;
    }

    private static String renderIntent(ActionProposal proposal) {
        return "action=" + proposal.action() + " target=" + proposal.target()
                + " params=" + proposal.params() + " confidence=" + proposal.confidence();
    }

    private void audit(String ticketId, AgentBoard board) {
        auditLogger.log(ticketId == null || ticketId.isBlank() ? "-" : ticketId,
                "agent-handoff", board.summary());
    }

    private static String summarize(DiagnosisAgent.DiagnosisOutcome outcome) {
        String report = outcome.report() == null ? "" : outcome.report();
        String head = report.length() > 120 ? report.substring(0, 120) + "..." : report;
        return "report=" + head + " proposalInvalid=" + outcome.proposalInvalid()
                + " proposal=" + (outcome.proposal() == null ? "NONE" : outcome.proposal().action());
    }
}
