package com.dolphin.change;

import com.dolphin.customer.CustomerSeeder;
import com.dolphin.identity.OperatorSeeder;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 变更管理端到端:创建 → 提交 → 多级会签 → 执行 → 验证 → 回滚,
 * 以及驳回/越权/未审批执行等边界。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:dolphin-change;DB_CLOSE_DELAY=-1",
        "dolphin.rag.vector-store-path=target/dolphin-change-vector-store.json"
})
@AutoConfigureMockMvc
@ActiveProfiles("offline")
class ChangeManagementIntegrationTest {

    private static final String CUSTOMER = CustomerSeeder.DEMO_KEY_ALPHA;
    private static final String AGENT = OperatorSeeder.DEMO_KEY_AGENT;
    private static final String APPROVER = OperatorSeeder.DEMO_KEY_APPROVER;
    private static final String ADMIN = OperatorSeeder.DEMO_KEY_ADMIN;

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private CustomerSeeder customerSeeder;
    @Autowired
    private OperatorSeeder operatorSeeder;

    @BeforeEach
    void seed() {
        customerSeeder.run();
        operatorSeeder.run();
    }

    @Test
    void fullLifecycleWithTwoApprovers() throws Exception {
        String ticketId = createTicket();

        long changeId = createChange(ticketId, 2);
        submit(changeId);

        approve(changeId, APPROVER, true).andExpect(status().isOk());
        mockMvc.perform(get("/api/changes/{id}", changeId).header("X-Operator-Key", AGENT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"))
                .andExpect(jsonPath("$.approvalCount").value(1));

        approve(changeId, ADMIN, true).andExpect(status().isOk());
        mockMvc.perform(get("/api/changes/{id}", changeId).header("X-Operator-Key", AGENT))
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.approvalCount").value(2));

        mockMvc.perform(post("/api/changes/{id}/execute", changeId)
                        .header("X-Operator-Key", AGENT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"success\":true,\"result\":\"重启完成\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/changes/{id}/verify", changeId)
                        .header("X-Operator-Key", AGENT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"探针恢复,实例 RUNNING\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/changes/{id}/rollback", changeId)
                        .header("X-Operator-Key", AGENT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"变更后业务指标异常\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/changes/{id}", changeId).header("X-Operator-Key", AGENT))
                .andExpect(jsonPath("$.status").value("ROLLED_BACK"))
                .andExpect(jsonPath("$.verifiedAt").exists())
                .andExpect(jsonPath("$.verificationNote").value("探针恢复,实例 RUNNING"))
                .andExpect(jsonPath("$.rollbackReason").value("变更后业务指标异常"))
                .andExpect(jsonPath("$.approvals.length()").value(2));
    }

    @Test
    void rejectionBlocksExecution() throws Exception {
        long changeId = createChange(createTicket(), 1);
        submit(changeId);

        approve(changeId, APPROVER, false).andExpect(status().isOk());
        mockMvc.perform(get("/api/changes/{id}", changeId).header("X-Operator-Key", AGENT))
                .andExpect(jsonPath("$.status").value("REJECTED"));

        mockMvc.perform(post("/api/changes/{id}/execute", changeId)
                        .header("X-Operator-Key", AGENT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"success\":true,\"result\":\"不应执行\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void cannotExecuteBeforeApproval() throws Exception {
        long changeId = createChange(createTicket(), 1);
        submit(changeId);

        mockMvc.perform(post("/api/changes/{id}/execute", changeId)
                        .header("X-Operator-Key", AGENT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"success\":true,\"result\":\"x\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void sameApproverCannotVoteTwice() throws Exception {
        long changeId = createChange(createTicket(), 2);
        submit(changeId);

        approve(changeId, APPROVER, true).andExpect(status().isOk());
        approve(changeId, APPROVER, true).andExpect(status().isConflict());
    }

    @Test
    void customerCanReadLinkedChangeButNotCreateOrSeeStandalone() throws Exception {
        String ticketId = createTicket();
        long changeId = createChange(ticketId, 1);

        mockMvc.perform(get("/api/changes/{id}", changeId).header("X-API-Key", CUSTOMER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ticketId").value(ticketId));

        mockMvc.perform(post("/api/changes")
                        .header("X-API-Key", CUSTOMER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"越权变更\"}"))
                .andExpect(status().isForbidden());

        long standalone = createStandaloneChange();
        mockMvc.perform(get("/api/changes/{id}", standalone).header("X-API-Key", CUSTOMER))
                .andExpect(status().isNotFound());
    }

    @Test
    void invalidRiskIsRejectedWith400() throws Exception {
        mockMvc.perform(post("/api/changes")
                        .header("X-Operator-Key", AGENT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"坏风险\",\"riskLevel\":\"EXTREME\"}"))
                .andExpect(status().isBadRequest());
    }

    private String createTicket() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/tickets/submit")
                        .header("X-API-Key", CUSTOMER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"ECS 实例连不上,需要重启\"}"))
                .andExpect(status().isAccepted())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("ticketId").asText();
    }

    private long createChange(String ticketId, int requiredApprovals) throws Exception {
        String body = objectMapper.writeValueAsString(java.util.Map.of(
                "ticketId", ticketId,
                "title", "重启实例 i-abc123",
                "description", "实例无响应,按变更流程重启",
                "changeType", "NORMAL",
                "riskLevel", "MEDIUM",
                "ciRef", "i-abc123",
                "plan", "停止实例 → 重启 → 探针验证",
                "rollbackPlan", "回滚到原实例快照",
                "requiredApprovals", requiredApprovals));
        MvcResult result = mockMvc.perform(post("/api/changes")
                        .header("X-Operator-Key", AGENT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode node = objectMapper.readTree(result.getResponse().getContentAsString());
        return node.get("id").asLong();
    }

    private long createStandaloneChange() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/changes")
                        .header("X-Operator-Key", ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"容量扩容计划\",\"changeType\":\"STANDARD\",\"riskLevel\":\"LOW\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asLong();
    }

    private void submit(long changeId) throws Exception {
        mockMvc.perform(post("/api/changes/{id}/submit", changeId)
                        .header("X-Operator-Key", AGENT))
                .andExpect(status().isOk());
    }

    private org.springframework.test.web.servlet.ResultActions approve(long changeId, String key,
                                                                      boolean approved) throws Exception {
        return mockMvc.perform(post("/api/changes/{id}/approve", changeId)
                .header("X-Operator-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"approved\":" + approved + ",\"reason\":\"review\"}"));
    }
}
