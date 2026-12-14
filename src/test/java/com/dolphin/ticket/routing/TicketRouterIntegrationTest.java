package com.dolphin.ticket.routing;

import com.dolphin.ticket.service.HumanTicketPool;
import com.dolphin.ticket.service.TicketService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 技能路由:转人工时按分类/子分类命中静态规则,落团队与处理人;未命中保持共享池。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:dolphin-routing;DB_CLOSE_DELAY=-1",
        "dolphin.rag.vector-store-path=target/dolphin-routing-vector-store.json"
})
@ActiveProfiles("offline")
class TicketRouterIntegrationTest {

    @Autowired
    private TicketService ticketService;
    @Autowired
    private HumanTicketPool humanTicketPool;

    @Test
    void routesByCategoryAndSubcategory() {
        String ticketId = ticketService.create("ECS 实例连不上");
        ticketService.updateClassification(ticketId, "故障", "ECS");

        humanTicketPool.add(ticketId, "高危诉求", "需要人工介入");

        TicketService.Ticket ticket = ticketService.get(ticketId).orElseThrow();
        assertThat(ticket.teamId()).isEqualTo("team-ops");
        assertThat(ticket.assignee()).isEqualTo("op-demo-agent");
    }

    @Test
    void fallsBackToCategoryRule() {
        String ticketId = ticketService.create("咨询计费规则");
        ticketService.updateClassification(ticketId, "咨询", null);

        humanTicketPool.add(ticketId, "咨询需人工", "客户追问计费");

        TicketService.Ticket ticket = ticketService.get(ticketId).orElseThrow();
        assertThat(ticket.teamId()).isEqualTo("team-ops");
        assertThat(ticket.assignee()).isNull();
    }

    @Test
    void unmatchedCategoryStaysUnassigned() {
        String ticketId = ticketService.create("其他诉求");
        ticketService.updateClassification(ticketId, "其他", "未知");

        humanTicketPool.add(ticketId, "需人工", "无匹配规则");

        TicketService.Ticket ticket = ticketService.get(ticketId).orElseThrow();
        assertThat(ticket.teamId()).isNull();
        assertThat(ticket.assignee()).isNull();
    }
}
