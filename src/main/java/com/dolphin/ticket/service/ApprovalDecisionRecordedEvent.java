package com.dolphin.ticket.service;

/**
 * 工单人工审批决策已留痕(领域事件)。
 *
 * <p>用事件而非直接依赖解耦:ticket 包不反向依赖 change 包,
 * 变更单联动由 change 包的监听器消费(避免 ticket↔change 包依赖成环)。
 */
public record ApprovalDecisionRecordedEvent(String ticketId, boolean approved,
                                            String approver, String reason) {
}
