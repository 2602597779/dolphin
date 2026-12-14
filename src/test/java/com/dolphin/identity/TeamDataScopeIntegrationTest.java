package com.dolphin.identity;

import com.dolphin.customer.CustomerSeeder;
import com.dolphin.identity.repo.AppUserEntity;
import com.dolphin.identity.repo.AppUserRepository;
import com.dolphin.ticket.service.HumanTicketPool;
import com.dolphin.ticket.service.TicketService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * RBAC Phase 2:运营 team 数据范围端到端回归。
 *
 * <p>规则:ADMIN 全量;运营看本 team + 未指派共享工单;跨 team 已指派工单 404;
 * 客户仍按租户隔离;人工池与认领/完结沿用同一 team 口径。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:dolphin-team-scope;DB_CLOSE_DELAY=-1",
        "dolphin.rag.vector-store-path=target/dolphin-team-scope-vector-store.json"
})
@AutoConfigureMockMvc
@ActiveProfiles("offline")
class TeamDataScopeIntegrationTest {

    private static final String TEAM_OPS = "team-ops";
    private static final String TEAM_PAY = "team-pay";
    private static final String PAY_AGENT_KEY = "op-demo-pay-agent";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private CustomerSeeder customerSeeder;
    @Autowired
    private OperatorSeeder operatorSeeder;
    @Autowired
    private AppUserRepository appUserRepository;
    @Autowired
    private TicketService ticketService;
    @Autowired
    private HumanTicketPool humanTicketPool;

    @BeforeEach
    void seed() {
        customerSeeder.run();
        operatorSeeder.run();
        if (appUserRepository.findById("u-pay-agent").isEmpty()) {
            appUserRepository.save(new AppUserEntity("u-pay-agent", "pay-agent", "支付组坐席",
                    AppUserService.hash(PAY_AGENT_KEY), Role.AGENT, TEAM_PAY, true, Instant.now()));
        }
    }

    // ---- 工单详情 ----

    @Test
    void crossTeamTicketDetailReturns404() throws Exception {
        String payTicket = ticketOfTeam(TEAM_PAY);

        mockMvc.perform(get("/api/tickets/{id}", payTicket)
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/tickets/{id}", payTicket)
                        .header("X-Operator-Key", PAY_AGENT_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ticketId").value(payTicket));
    }

    @Test
    void ownTeamTicketVisibleAndAdminSeesAllTeams() throws Exception {
        String opsTicket = ticketOfTeam(TEAM_OPS);
        String payTicket = ticketOfTeam(TEAM_PAY);

        mockMvc.perform(get("/api/tickets/{id}", opsTicket)
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/tickets/{id}", payTicket)
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_ADMIN))
                .andExpect(status().isOk());
    }

    @Test
    void unassignedTicketIsSharedAcrossTeams() throws Exception {
        String shared = ticketService.create("共享待分派工单", "cust-001");

        mockMvc.perform(get("/api/tickets/{id}", shared)
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/tickets/{id}", shared)
                        .header("X-Operator-Key", PAY_AGENT_KEY))
                .andExpect(status().isOk());
    }

    // ---- 工单列表 ----

    @Test
    void listIsScopedToOwnTeamPlusUnassigned() throws Exception {
        String opsTicket = ticketOfTeam(TEAM_OPS);
        String payTicket = ticketOfTeam(TEAM_PAY);
        String shared = ticketService.create("共享待分派工单", "cust-001");

        mockMvc.perform(get("/api/tickets")
                        .param("limit", "100")
                        .header("X-Operator-Key", PAY_AGENT_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tickets[?(@.ticketId=='" + payTicket + "')]").isNotEmpty())
                .andExpect(jsonPath("$.tickets[?(@.ticketId=='" + shared + "')]").isNotEmpty())
                .andExpect(jsonPath("$.tickets[?(@.ticketId=='" + opsTicket + "')]").isEmpty());
    }

    // ---- 客户隔离不受影响 ----

    @Test
    void customerIsolationStillApplies() throws Exception {
        String customerATicket = ticketService.create("客户A工单", "cust-001");

        mockMvc.perform(get("/api/tickets/{id}", customerATicket)
                        .header("X-API-Key", CustomerSeeder.DEMO_KEY_ALPHA))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/tickets/{id}", customerATicket)
                        .header("X-API-Key", CustomerSeeder.DEMO_KEY_BETA))
                .andExpect(status().isNotFound());
    }

    // ---- 人工池与认领 ----

    @Test
    void humanPoolHidesCrossTeamAssignedTasksAndBlocksCrossTeamClaim() throws Exception {
        String payTask = humanTaskOfTeam(TEAM_PAY);
        String sharedTask = humanTaskUnassigned();

        mockMvc.perform(get("/api/human-tickets")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tasks[?(@.ticketId=='" + sharedTask + "')]").isNotEmpty())
                .andExpect(jsonPath("$.tasks[?(@.ticketId=='" + payTask + "')]").isEmpty());

        mockMvc.perform(post("/api/human-tickets/{id}/claim", payTask)
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/human-tickets/{id}/claim", payTask)
                        .header("X-Operator-Key", PAY_AGENT_KEY))
                .andExpect(status().isOk());
    }

    @Test
    void adminSeesAllHumanTasks() throws Exception {
        String payTask = humanTaskOfTeam(TEAM_PAY);

        mockMvc.perform(get("/api/human-tickets")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tasks[?(@.ticketId=='" + payTask + "')]").isNotEmpty());
    }

    // ---- helpers ----

    private String ticketOfTeam(String teamId) {
        String ticketId = ticketService.create("team 数据范围工单 " + teamId, "cust-001");
        ticketService.assign(ticketId, null, teamId);
        return ticketId;
    }

    private String humanTaskOfTeam(String teamId) {
        String ticketId = ticketOfTeam(teamId);
        humanTicketPool.add(ticketId, "验证失败", "需要人工核对");
        return ticketId;
    }

    private String humanTaskUnassigned() {
        String ticketId = ticketService.create("共享人工任务", "cust-001");
        humanTicketPool.add(ticketId, "验证失败", "需要人工核对");
        return ticketId;
    }
}
