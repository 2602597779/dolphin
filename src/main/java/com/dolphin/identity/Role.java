package com.dolphin.identity;

/**
 * 固定角色枚举。
 *
 * <p>刻意不用"等级继承":APPROVER 与 AGENT 不是线性关系——审批人不一定能认领,
 * 坐席不一定能审批。角色到权限的映射集中在 {@link PermissionMatrix}。
 */
public enum Role {
    /** 客户(租户):仅能审批自己的工单等租户内动作 */
    CUSTOMER,
    /** 只读运营:看工单/人工池/指标 */
    VIEWER,
    /** 坐席:人工池认领与完结(仅本人认领的任务) */
    AGENT,
    /** 审批人:审批待执行动作 */
    APPROVER,
    /** 管理员:全部权限 */
    ADMIN
}
