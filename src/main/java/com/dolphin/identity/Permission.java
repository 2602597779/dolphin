package com.dolphin.identity;

/**
 * 可授权动作。角色到权限的映射见 {@link PermissionMatrix}。
 *
 * <p>资源级归属(这张单是不是你的、这个任务是不是你认领的)不在这里表达,
 * 由 {@code com.dolphin.ticket.auth.AuthorizationService} 显式校验。
 */
public enum Permission {
    /** 查看任意租户工单(运营) */
    TICKET_READ_ANY,
    /** 审批任意工单的待执行动作(运营) */
    TICKET_APPROVE,
    /** 审批自己租户的工单(客户) */
    TICKET_APPROVE_OWN,
    /** 指派处理人/团队、维护标签(运营) */
    TICKET_ASSIGN,
    /** 查看人工池 */
    HUMAN_LIST,
    /** 认领人工任务 */
    HUMAN_CLAIM,
    /** 完结本人认领的人工任务 */
    HUMAN_RESOLVE_OWN,
    /** 查看运营指标 */
    METRICS_READ,
    /** 知识库读取(列表/详情/检索) */
    KNOWLEDGE_READ,
    /** 知识库摄取(建草稿/上传/触发流水线) */
    KNOWLEDGE_INGEST,
    /** 知识审核(提交后的通过/驳回) */
    KNOWLEDGE_REVIEW,
    /** 知识治理(归档/恢复/ACL/重建索引/删除) */
    KNOWLEDGE_MANAGE,
    /** 查看变更单(客户仅本租户关联工单;运营按 team 范围) */
    CHANGE_READ,
    /** 创建/提交/执行/验证/回滚/取消变更 */
    CHANGE_MANAGE,
    /** 审批变更(会签链中的一票) */
    CHANGE_APPROVE,
    /** 维护 SLA 策略(时限/暂停开关) */
    SLA_MANAGE,
    /** 客户通知运维(outbox 回查/重放/消费) */
    NOTIFICATION_MANAGE,
    /** 用户/角色管理(预留) */
    USER_MANAGE,
    /** Agent/工具注册表与运行策略维护 */
    PLATFORM_MANAGE,
    /** 查看事故 */
    INCIDENT_READ,
    /** 确认/解决事故 */
    INCIDENT_MANAGE
}
