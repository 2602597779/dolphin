package com.dolphin.change;

import com.dolphin.ticket.action.ChangeRecorder;
import org.springframework.stereotype.Component;

/** {@link ChangeRecorder} 的变更侧实现:把工单执行链的准备/结果转给 {@link ChangeService}。 */
@Component
public class ActionChangeRecorder implements ChangeRecorder {

    private final ChangeService changeService;

    public ActionChangeRecorder(ChangeService changeService) {
        this.changeService = changeService;
    }

    @Override
    public void prepareForAction(String ticketId, String action, String displayName, String target,
                                 String riskLevel, String plan, String rollbackPlan) {
        changeService.openForAction(ticketId, action, displayName, target, riskLevel, plan, rollbackPlan);
    }

    @Override
    public void recordExecutionResult(String ticketId, boolean success, String result) {
        changeService.applyExecutionResult(ticketId, success, result);
    }
}
