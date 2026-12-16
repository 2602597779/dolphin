package com.dolphin.ticket.service;

import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** 质检驳回事件:必须把重开的工单重新放回人工池。 */
class QualityReviewRejectedListenerTest {

    @Test
    void rejectedEventRequeuesTicketToHumanPool() {
        HumanTicketPool pool = mock(HumanTicketPool.class);
        QualityReviewRejectedListener listener = new QualityReviewRejectedListener(pool);

        listener.onRejected(new QualityReviewRejectedEvent("T9", "承诺了未审批动作"));

        verify(pool).add("T9", "质检驳回", "承诺了未审批动作");
    }
}
