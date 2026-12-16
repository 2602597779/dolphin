package com.dolphin.ticket.service;

/**
 * 工单结果事件(结单/转人工),用于外发客户通知。
 *
 * <p>只承载客户可见结论与归属租户,不携带内部诊断/审计字段;消费方按状态过滤。
 */
public record TicketOutcomeEvent(String ticketId, String tenantId, String status, String message) {
}
