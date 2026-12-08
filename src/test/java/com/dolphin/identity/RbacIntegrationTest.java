package com.dolphin.identity;

import com.dolphin.customer.CustomerSeeder;
import com.dolphin.identity.repo.AppUserEntity;
import com.dolphin.identity.repo.AppUserRepository;
import com.dolphin.ticket.infra.audit.AuditLogEntity;
import com.dolphin.ticket.infra.audit.AuditLogRepository;
import com.dolphin.ticket.repo.ApprovalDecisionRepository;
import com.dolphin.ticket.service.ApprovalService;
import com.dolphin.ticket.service.HumanTicketPool;
import com.dolphin.ticket.service.TicketService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * RBAC 端到端回归(offline + H2 内存库,MockMvc 走完整 HTTP 链路含认证过滤器)。
 *
 * <p>覆盖:无凭证 401、角色不足 403、客户跨租户 404、审批人/认领人取自安全主体、
 * 请求体伪造 approver/owner 不生效、审计 actor/actor_type 落库、ADMIN 代完结。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:dolphin-rbac;DB_CLOSE_DELAY=-1",
        "dolphin.rag.vector-store-path=target/dolphin-rbac-vector-store.json"
})
@AutoConfigureMockMvc
@ActiveProfiles("offline")
class RbacIntegrationTest {

    private static final String CUSTOMER_A = CustomerSeeder.DEMO_KEY_ALPHA;
    private static final String CUSTOMER_B = CustomerSeeder.DEMO_KEY_BETA;
    private static final String AGENT_2_KEY = "op-demo-agent-2";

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
    @Autowired
    private ApprovalService approvalService;
    @Autowired
    private ApprovalDecisionRepository approvalDecisionRepository;
    @Autowired
    private AuditLogRepository auditLogRepository;

    @BeforeEach
    void seed() {
        customerSeeder.run();
        operatorSeeder.run();
        if (appUserRepository.findById("u-agent-2").isEmpty()) {
            appUserRepository.save(new AppUserEntity("u-agent-2", "agent2", "客服坐席B",
                    AppUserService.hash(AGENT_2_KEY), Role.AGENT, "team-ops", true, Instant.now()));
        }
    }

    // ---- 认证/授权 ----

    @Test
    void metricsWithoutCredentialReturns401() throws Exception {
        mockMvc.perform(get("/api/metrics/summary"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void metricsWithViewerKeyReturns200() throws Exception {
        mockMvc.perform(get("/api/metrics/summary")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_VIEWER))
                .andExpect(status().isOk());
    }

    @Test
    void metricsWithCustomerKeyReturns403() throws Exception {
        mockMvc.perform(get("/api/metrics/summary")
                        .header("X-API-Key", CUSTOMER_A))
                .andExpect(status().isForbidden());
    }

    @Test
    void humanListWithoutCredentialReturns401() throws Exception {
        mockMvc.perform(get("/api/human-tickets"))
                .andExpect(status().isUnauthorized());
    }

    // ---- 人工池:认领人/完结人取自安全主体 ----

    @Test
    void agentClaimsWithPrincipalIdentityIgnoringBodyOwner() throws Exception {
        String ticketId = humanTask();

        mockMvc.perform(post("/api/human-tickets/{id}/claim", ticketId)
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"owner\":\"hacker\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.owner").value("客服坐席"));

        assertThat(humanTicketPool.get(ticketId).orElseThrow().owner()).isEqualTo("客服坐席");
    }

    @Test
    void viewerCannotClaimReturns403() throws Exception {
        String ticketId = humanTask();

        mockMvc.perform(post("/api/human-tickets/{id}/claim", ticketId)
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_VIEWER))
                .andExpect(status().isForbidden());
    }

    @Test
    void otherAgentCannotResolveReturns403() throws Exception {
        String ticketId = humanTask();
        mockMvc.perform(post("/api/human-tickets/{id}/claim", ticketId)
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/human-tickets/{id}/resolve", ticketId)
                        .header("X-Operator-Key", AGENT_2_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"代完结\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminCanResolveAnyClaimedTask() throws Exception {
        String ticketId = humanTask();
        mockMvc.perform(post("/api/human-tickets/{id}/claim", ticketId)
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/human-tickets/{id}/resolve", ticketId)
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"管理员代完结\"}"))
                .andExpect(status().isOk());

        assertThat(humanTicketPool.get(ticketId).orElseThrow().resolvedBy()).isEqualTo("u-admin");
    }

    // ---- 审批:身份/角色/租户 ----

    @Test
    void agentCannotApproveReturns403() throws Exception {
        String ticketId = pendingTicket("cust-001");

        mockMvc.perform(post("/api/tickets/{id}/approve", ticketId)
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"approved\":true}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void approverIdentityComesFromPrincipalAndIsAudited() throws Exception {
        String ticketId = pendingTicket("cust-001");

        mockMvc.perform(post("/api/tickets/{id}/approve", ticketId)
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_APPROVER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"approved\":true,\"approver\":\"hacker\",\"reason\":\"ok\"}"))
                .andExpect(status().isAccepted());

        assertThat(approvalService.decisionOf(ticketId).orElseThrow().approver()).isEqualTo("审批专员");
        assertThat(approvalDecisionRepository.findByTicketId(ticketId).orElseThrow().getApproverRole())
                .isEqualTo("APPROVER");

        List<AuditLogEntity> logs = auditLogRepository.findBySessionIdOrderByIdAsc(ticketId);
        assertThat(logs).anyMatch(l -> "approval-decision".equals(l.getAction())
                && "u-approver".equals(l.getActor())
                && "OPERATOR".equals(l.getActorType()));
    }

    @Test
    void customerCanApproveOwnTicketAsCustomerActor() throws Exception {
        String ticketId = pendingTicket("cust-001");

        mockMvc.perform(post("/api/tickets/{id}/approve", ticketId)
                        .header("X-API-Key", CUSTOMER_A)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"approved\":true}"))
                .andExpect(status().isAccepted());

        assertThat(approvalService.decisionOf(ticketId).orElseThrow().approver()).isEqualTo("海豚云客户A");
        assertThat(approvalDecisionRepository.findByTicketId(ticketId).orElseThrow().getApproverRole())
                .isEqualTo("CUSTOMER");
    }

    @Test
    void customerCannotApproveOtherTenantTicketReturns404() throws Exception {
        String ticketId = pendingTicket("cust-001");

        mockMvc.perform(post("/api/tickets/{id}/approve", ticketId)
                        .header("X-API-Key", CUSTOMER_B)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"approved\":true}"))
                .andExpect(status().isNotFound());
    }

    // ---- 知识库:AGENT 可写草稿,APPROVER 无摄取权限 ----

    @Test
    void approverCannotIngestKnowledgeReturns403() throws Exception {
        mockMvc.perform(post("/api/knowledge/ingest")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_APPROVER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"docId\":\"d1\",\"content\":\"c1\"}"))
                .andExpect(status().isForbidden());
    }

    // ---- helpers ----

    private String pendingTicket(String customerId) {
        String ticketId = ticketService.create("实例 i-rbac 重启", customerId);
        ticketService.updateStatus(ticketId, TicketService.STATUS_PENDING_APPROVAL);
        return ticketId;
    }

    private String humanTask() {
        String ticketId = ticketService.create("需要人工处理", "cust-001");
        humanTicketPool.add(ticketId, "验证失败", "需要人工核对");
        return ticketId;
    }
}
