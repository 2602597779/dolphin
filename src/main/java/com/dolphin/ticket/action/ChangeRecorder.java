package com.dolphin.ticket.action;

/**
 * 工单执行链与变更管理的衔接点(由 change 包实现)。
 *
 * <p>接口定义在 ticket 侧、实现放在 change 侧,保证依赖方向单向(ticket → 接口,
 * change → ticket),避免 ticket↔change 包依赖成环。
 */
public interface ChangeRecorder {

    /** 需审批写操作进入人工审批前落变更单(幂等:活跃变更复用) */
    void prepareForAction(String ticketId, String action, String displayName, String target,
                          String riskLevel, String plan, String rollbackPlan);

    /** 执行结果回写变更单状态(无变更单时为 no-op) */
    void recordExecutionResult(String ticketId, boolean success, String result);
}
