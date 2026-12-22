package com.dolphin.ticket.agent.multi;

import com.dolphin.ticket.agent.DiagnosisAgent;
import org.springframework.stereotype.Component;

/**
 * 确定性评审 Agent:只做规则裁决,不调用模型。
 *
 * <p>评审关注「这份诊断能不能进入后续审批/执行链」,不重复诊断本身:
 * 契约非法、报告为空、动作建议置信度低于阈值 → 拒绝并转人工;
 * 无写操作建议 → 通过(只影响回复质量,不影响执行安全)。
 */
@Component
public class ProposalReviewer {

    public record Verdict(boolean approved, String reason) {
    }

    private final MultiAgentProperties properties;

    public ProposalReviewer(MultiAgentProperties properties) {
        this.properties = properties;
    }

    public Verdict review(DiagnosisAgent.DiagnosisOutcome outcome) {
        if (outcome == null || outcome.proposalInvalid()) {
            return new Verdict(false, "诊断建议不可信,转人工");
        }
        if (outcome.report() == null || outcome.report().isBlank()) {
            return new Verdict(false, "诊断报告为空,证据不足");
        }
        if (outcome.proposal() == null) {
            return new Verdict(true, "无写操作建议,报告可供回复");
        }
        if (outcome.proposal().confidence() < properties.getReviewMinConfidence()) {
            return new Verdict(false, "动作建议置信度 " + outcome.proposal().confidence()
                    + " 低于评审阈值 " + properties.getReviewMinConfidence());
        }
        return new Verdict(true, "诊断与动作建议通过评审");
    }
}
