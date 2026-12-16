package com.dolphin.ticket.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 质检驳回后的补偿:把重开的工单重新放回人工池。
 *
 * <p>此前只把状态改成 ESCALATED,工单不在池里、没人认领;监听事件后重新入池,
 * 质检闭环才真正走完。人工池按工单号 upsert,重复事件不会产生多条任务。
 */
@Component
public class QualityReviewRejectedListener {

    private static final Logger log = LoggerFactory.getLogger(QualityReviewRejectedListener.class);

    private final HumanTicketPool humanTicketPool;

    public QualityReviewRejectedListener(HumanTicketPool humanTicketPool) {
        this.humanTicketPool = humanTicketPool;
    }

    @EventListener
    public void onRejected(QualityReviewRejectedEvent event) {
        try {
            humanTicketPool.add(event.ticketId(), "质检驳回", event.opinion());
            log.info("[quality] 质检驳回已重新入人工池 ticketId={}", event.ticketId());
        } catch (Exception e) {
            log.error("[quality] 质检驳回重新入池失败 ticketId={}", event.ticketId(), e);
        }
    }
}
