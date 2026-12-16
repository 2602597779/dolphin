package com.dolphin.change;

import com.dolphin.ticket.service.ApprovalDecisionRecordedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 工单审批决策 → 变更单状态联动。
 *
 * <p>监听 ticket 包的领域事件而非直接依赖 ApprovalService,保持依赖方向单向(change → ticket);
 * 回写失败只告警,不影响工单审批主流程(工单决策已落库,变更可人工补偿)。
 */
@Component
public class ChangeDecisionListener {

    private static final Logger log = LoggerFactory.getLogger(ChangeDecisionListener.class);

    private final ChangeService changeService;

    public ChangeDecisionListener(ChangeService changeService) {
        this.changeService = changeService;
    }

    @EventListener
    public void onDecision(ApprovalDecisionRecordedEvent event) {
        try {
            changeService.applyTicketDecision(event.ticketId(), event.approved(),
                    event.approver(), event.reason());
        } catch (Exception e) {
            log.warn("[change] 工单审批联动变更失败 ticketId={}: {}", event.ticketId(), e.getMessage());
        }
    }
}
