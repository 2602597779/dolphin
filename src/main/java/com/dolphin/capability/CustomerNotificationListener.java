package com.dolphin.capability;

import com.dolphin.notify.CustomerNotificationService;
import com.dolphin.ticket.service.TicketOutcomeEvent;
import com.dolphin.ticket.service.TicketService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 工单结果 → 客户通知 outbox 联动。
 *
 * <p>放在 capability 层:同时依赖 ticket(结果事件)与 notify(通知服务),
 * 让 ticket/notify 两个模块保持互不依赖,避免包依赖成环。
 *
 * <p>只处理 CLOSED/ESCALATED;监听器与业务事务同线程执行(outbox 行与状态同事务提交),
 * 外发由通知服务在提交后触发。失败只告警,不影响工单主流程。
 */
@Component
public class CustomerNotificationListener {

    private static final Logger log = LoggerFactory.getLogger(CustomerNotificationListener.class);

    private final CustomerNotificationService notificationService;

    public CustomerNotificationListener(CustomerNotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @EventListener
    public void onOutcome(TicketOutcomeEvent event) {
        if (!TicketService.STATUS_CLOSED.equals(event.status())
                && !TicketService.STATUS_ESCALATED.equals(event.status())) {
            return;
        }
        try {
            notificationService.enqueueOutcome(event.ticketId(), event.tenantId(),
                    event.status(), event.message());
        } catch (Exception e) {
            log.warn("[customer-notify] 落 outbox 失败 ticketId={}: {}", event.ticketId(), e.getMessage());
        }
    }
}
