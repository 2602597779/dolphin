package com.dolphin.ticket.service;

/**
 * 质检驳回事件:结单终稿被判定不合格、工单已重开为 ESCALATED。
 *
 * <p>用事件而不是让 {@link QualityReviewService} 直接依赖人工池,避免
 * 「人工池 → 质检服务 → 人工池」的构造环;监听方负责把工单重新放回人工队列。
 *
 * @param ticketId 工单号
 * @param opinion  质检意见(进入人工任务详情)
 */
public record QualityReviewRejectedEvent(String ticketId, String opinion) {
}
