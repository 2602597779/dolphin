package com.dolphin.ticket.tool;

import java.time.Instant;
import java.util.List;

/**
 * 诊断工具对「近期变更」的最小只读端口。
 *
 * <p>为什么不用 {@code ChangeService} 直连:change 模块已经依赖 ticket 模块
 * (审计、鉴权),若 ticket 再反向 import change 会形成新的模块环(R9 门禁)。
 * 端口定义在消费方,由 change 模块实现,依赖方向保持单一。
 *
 * <p>只暴露变更摘要,不含审批链/回滚原因等敏感细节。
 */
public interface RecentChangeQuery {

    List<ChangeSummary> recentForCi(String ciRef, Instant since);

    record ChangeSummary(Long id, String ticketId, String title, String status,
                         String riskLevel, Instant createdAt, Instant executedAt) {
    }
}
