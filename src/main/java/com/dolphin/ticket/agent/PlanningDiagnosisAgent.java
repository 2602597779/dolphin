package com.dolphin.ticket.agent;

import com.dolphin.ticket.observability.AgentRunContext;
import com.dolphin.ticket.observability.AgentTraceRecorder;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;

/**
 * 规划式诊断 Agent:Plan → Act → Observe → Replan → Synthesize。
 *
 * <p>模型只提出计划/解释观测/综合结论;循环、工具白名单、步数/token/时长预算、
 * 重规划上限、终止条件全部由确定性 Java 控制。任何异常/预算耗尽/非法计划都 fail-closed
 * (proposalInvalid=true → 转人工),不会猜测执行。
 */
@Component
public class PlanningDiagnosisAgent {

    private static final Logger log = LoggerFactory.getLogger(PlanningDiagnosisAgent.class);

    private final PlanningModel model;
    private final PlanningToolbox toolbox;
    private final ObjectMapper objectMapper;
    private final AgentTraceRecorder traceRecorder;
    private final PlanningProperties properties;

    public PlanningDiagnosisAgent(PlanningModel model, PlanningToolbox toolbox,
                                  ObjectMapper objectMapper, AgentTraceRecorder traceRecorder,
                                  PlanningProperties properties) {
        this.model = model;
        this.toolbox = toolbox;
        this.objectMapper = objectMapper;
        this.traceRecorder = traceRecorder;
        this.properties = properties;
    }

    public DiagnosisAgent.DiagnosisOutcome diagnose(String ticketId, String tenantId,
                                                    String rawMessage,
                                                    Map<String, Object> classification,
                                                    String similarTickets, String history) {
        String context = "工单原文:" + rawMessage
                + "\n分诊结果:产品=" + classification.getOrDefault("product", "未知")
                + ",紧急度=" + classification.getOrDefault("urgency", "低")
                + (history == null || history.isBlank()
                        ? "" : "\n对话历史:\n" + history)
                + "\n已检索到的相似工单:\n"
                + (similarTickets == null || similarTickets.isBlank() ? "无" : similarTickets)
                + "\n可用只读工具:" + toolbox.allowedTools();

        try (AgentRunContext run = AgentRunContext.start(traceRecorder, "diagnosis",
                ticketId, tenantId, "规划式定位故障并给出可执行动作建议", "PLANNING")) {
            PlanningModel.Plan plan;
            try {
                plan = model.plan(context);
            } catch (Exception e) {
                run.step("PLAN", context, "计划生成失败: " + e.getMessage(), "ERROR");
                return invalid(run, AgentRunContext.STATUS_FAILED, "plan-error");
            }
            if (plan == null) {
                return invalid(run, AgentRunContext.STATUS_FAILED, "plan-empty");
            }
            run.step("PLAN", context, renderPlan(plan), "OK");

            Deque<PlanningModel.PlanStep> queue = new ArrayDeque<>(plan.steps());
            List<PlanningModel.Evidence> evidence = new ArrayList<>();
            int executed = 0;
            int replans = 0;

            while (!queue.isEmpty()) {
                if (executed >= properties.getMaxSteps()) {
                    return invalid(run, AgentRunContext.STATUS_BUDGET_EXHAUSTED, "budget-exhausted");
                }
                if (run.totalTokens() > properties.getMaxTokens()) {
                    return invalid(run, AgentRunContext.STATUS_BUDGET_EXHAUSTED, "budget-exhausted");
                }
                if (properties.getMaxDuration() != null
                        && run.elapsedMillis() > properties.getMaxDuration().toMillis()) {
                    return invalid(run, AgentRunContext.STATUS_BUDGET_EXHAUSTED, "budget-exhausted");
                }

                PlanningModel.PlanStep step = queue.poll();
                if (!toolbox.supports(step.tool())) {
                    run.phaseStep("ACT", step.tool(), step.tool(), "工具未注册,拒绝执行", "BLOCKED");
                    return invalid(run, AgentRunContext.STATUS_ESCALATED, "tool-not-allowed");
                }
                run.phaseStep("ACT", step.tool(), step.tool() + " " + step.args(),
                        step.purpose(), "OK");

                String output;
                try {
                    output = run.tool(step.tool(), step.args(),
                            () -> toolbox.execute(step.tool(), step.args()));
                } catch (Exception e) {
                    run.step("OBSERVE", step.tool(), "工具执行失败: " + e.getMessage(), "ERROR");
                    return invalid(run, AgentRunContext.STATUS_FAILED, "tool-error");
                }
                executed++;

                PlanningModel.Observation observation;
                try {
                    observation = model.observe(context, step, output);
                } catch (Exception e) {
                    run.step("OBSERVE", output, "观测解析失败: " + e.getMessage(), "ERROR");
                    return invalid(run, AgentRunContext.STATUS_FAILED, "observe-error");
                }
                evidence.add(new PlanningModel.Evidence(step.tool(), step.args(), output,
                        observation.analysis(), observation.enoughEvidence()));
                run.step("OBSERVE", output, observation.analysis(), "OK");

                if (observation.enoughEvidence()) {
                    break;
                }
                if (observation.replan()) {
                    if (replans >= properties.getMaxReplans()) {
                        return invalid(run, AgentRunContext.STATUS_ESCALATED, "replan-limit");
                    }
                    replans++;
                    PlanningModel.Plan next;
                    try {
                        next = model.replan(context, evidence);
                    } catch (Exception e) {
                        run.step("REPLAN", renderEvidence(evidence),
                                "重规划失败: " + e.getMessage(), "ERROR");
                        return invalid(run, AgentRunContext.STATUS_FAILED, "replan-error");
                    }
                    run.step("REPLAN", renderEvidence(evidence), renderPlan(next), "OK");
                    queue.addAll(next.steps());
                }
            }

            if (evidence.isEmpty()) {
                return invalid(run, AgentRunContext.STATUS_ESCALATED, "no-evidence");
            }

            String synthesis;
            try {
                synthesis = model.synthesize(context, evidence);
            } catch (Exception e) {
                run.step("SYNTHESIZE", renderEvidence(evidence),
                        "综合结论失败: " + e.getMessage(), "ERROR");
                return invalid(run, AgentRunContext.STATUS_FAILED, "synthesize-error");
            }
            DiagnosisAgent.DiagnosisOutcome outcome = DiagnosisAgent.toOutcome(synthesis, objectMapper);
            run.step("SYNTHESIZE", synthesis, outcome.report(),
                    outcome.proposalInvalid() ? "INVALID" : "OK");
            run.finish(outcome.proposalInvalid() ? AgentRunContext.STATUS_ESCALATED
                            : AgentRunContext.STATUS_SUCCESS,
                    outcome.proposalInvalid() ? "proposal-invalid" : "completed",
                    outcome.proposal() == null ? null : outcome.proposal().confidence());
            return outcome;
        } catch (Exception e) {
            log.warn("规划式诊断异常,转人工: ticketId={} error={}", ticketId, e.getMessage());
            return new DiagnosisAgent.DiagnosisOutcome("", null, true);
        }
    }

    private DiagnosisAgent.DiagnosisOutcome invalid(AgentRunContext run, String status, String stopReason) {
        run.finish(status, stopReason, null);
        return new DiagnosisAgent.DiagnosisOutcome("", null, true);
    }

    private String renderPlan(PlanningModel.Plan plan) {
        try {
            return objectMapper.writeValueAsString(plan);
        } catch (Exception e) {
            return String.valueOf(plan);
        }
    }

    private String renderEvidence(List<PlanningModel.Evidence> evidence) {
        StringBuilder sb = new StringBuilder();
        for (PlanningModel.Evidence e : evidence) {
            sb.append("- ").append(e.tool()).append(' ').append(e.args())
                    .append("\n  observation=").append(e.output())
                    .append("\n  analysis=").append(e.analysis()).append('\n');
        }
        return sb.toString();
    }
}
