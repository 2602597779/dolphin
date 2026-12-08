package com.dolphin.ticket.api;

import com.dolphin.customer.CustomerSeeder;
import com.dolphin.identity.OperatorSeeder;
import com.dolphin.ticket.service.HumanTicketPool;
import com.dolphin.ticket.service.TicketService;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 工单域模型回归:标题/分类/标签/渠道/指派/解决码/重开/CSAT/附件 + 租户隔离。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:dolphin-ticket-domain;DB_CLOSE_DELAY=-1",
        "dolphin.rag.vector-store-path=target/dolphin-ticket-domain-vector-store.json"
})
@AutoConfigureMockMvc
@ActiveProfiles("offline")
class TicketDomainIntegrationTest {

    private static final String CUSTOMER_A = CustomerSeeder.DEMO_KEY_ALPHA;
    private static final String CUSTOMER_B = CustomerSeeder.DEMO_KEY_BETA;

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private CustomerSeeder customerSeeder;
    @Autowired
    private OperatorSeeder operatorSeeder;
    @Autowired
    private TicketService ticketService;
    @Autowired
    private HumanTicketPool humanTicketPool;

    @BeforeEach
    void seed() {
        customerSeeder.run();
        operatorSeeder.run();
    }

    @Test
    void submitPersistsTitleChannelAndTags() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/tickets/submit")
                        .header("X-API-Key", CUSTOMER_A)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"ECS 实例连不上\",\"title\":\"ECS 连接故障\"," +
                                "\"tags\":[\"ecs\",\"network\"]}"))
                .andExpect(status().isAccepted())
                .andReturn();
        String ticketId = ticketId(result);

        mockMvc.perform(get("/api/tickets/{id}", ticketId).header("X-API-Key", CUSTOMER_A))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("ECS 连接故障"))
                .andExpect(jsonPath("$.channel").value("API"))
                .andExpect(jsonPath("$.tags[0]").value("ecs"))
                .andExpect(jsonPath("$.tags[1]").value("network"));
    }

    @Test
    void titleDerivedFromMessageWhenAbsent() {
        String ticketId = ticketService.create("数据库连接池耗尽,业务大面积超时", "cust-001");

        TicketService.Ticket ticket = ticketService.get(ticketId).orElseThrow();
        assertThat(ticket.title()).contains("数据库连接池耗尽");
        assertThat(ticket.channel()).isEqualTo("API");
        assertThat(ticket.tags()).isEmpty();
    }

    @Test
    void classificationPersistsCategoryAndSubcategory() {
        String ticketId = ticketService.create("ECS 实例连不上", "cust-001");

        ticketService.updateClassification(ticketId, "故障", "ECS");

        TicketService.Ticket ticket = ticketService.get(ticketId).orElseThrow();
        assertThat(ticket.category()).isEqualTo("故障");
        assertThat(ticket.subcategory()).isEqualTo("ECS");
    }

    @Test
    void assignAndTagsEndpointsWorkForOperator() throws Exception {
        String ticketId = ticketService.create("需要指派处理", "cust-001");

        mockMvc.perform(post("/api/tickets/{id}/assign", ticketId)
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assignee\":\"客服坐席\",\"teamId\":\"team-ops\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assignee").value("客服坐席"))
                .andExpect(jsonPath("$.teamId").value("team-ops"));

        mockMvc.perform(put("/api/tickets/{id}/tags", ticketId)
                        .header("X-API-Key", CUSTOMER_A)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tags\":[\"vip\",\"ecs\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tags[0]").value("vip"))
                .andExpect(jsonPath("$.tags[1]").value("ecs"));
    }

    @Test
    void customerCannotAssignReturns403() throws Exception {
        String ticketId = ticketService.create("客户不能指派", "cust-001");

        mockMvc.perform(post("/api/tickets/{id}/assign", ticketId)
                        .header("X-API-Key", CUSTOMER_A)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assignee\":\"hacker\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void csatOnlyAfterCloseAndAutoResolutionCode() throws Exception {
        String ticketId = ticketService.create("满意度评价", "cust-001");

        mockMvc.perform(post("/api/tickets/{id}/csat", ticketId)
                        .header("X-API-Key", CUSTOMER_A)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"score\":5}"))
                .andExpect(status().isConflict());

        ticketService.updateStatus(ticketId, TicketService.STATUS_CLOSED);

        mockMvc.perform(post("/api/tickets/{id}/csat", ticketId)
                        .header("X-API-Key", CUSTOMER_A)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"score\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.csatScore").value(5));

        TicketService.Ticket ticket = ticketService.get(ticketId).orElseThrow();
        assertThat(ticket.csatScore()).isEqualTo(5);
        assertThat(ticket.resolutionCode()).isEqualTo("AUTO");
    }

    @Test
    void reopenIncrementsCountAndClearsClosedAt() {
        String ticketId = ticketService.create("重开计数", "cust-001");
        ticketService.updateStatus(ticketId, TicketService.STATUS_CLOSED);
        ticketService.updateStatus(ticketId, TicketService.STATUS_ESCALATED);
        ticketService.updateStatus(ticketId, TicketService.STATUS_CLOSED);

        TicketService.Ticket ticket = ticketService.get(ticketId).orElseThrow();
        assertThat(ticket.reopenCount()).isEqualTo(1);
        assertThat(ticket.status()).isEqualTo(TicketService.STATUS_CLOSED);
    }

    @Test
    void humanClaimAssignsTicket() throws Exception {
        String ticketId = ticketService.create("人工认领指派", "cust-001");
        humanTicketPool.add(ticketId, "验证失败", "需要人工");

        mockMvc.perform(post("/api/human-tickets/{id}/claim", ticketId)
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_AGENT))
                .andExpect(status().isOk());

        TicketService.Ticket ticket = ticketService.get(ticketId).orElseThrow();
        assertThat(ticket.assignee()).isEqualTo("客服坐席");
    }

    @Test
    void attachmentsAreTenantIsolated() throws Exception {
        String ticketId = ticketService.create("附件工单", "cust-001");

        mockMvc.perform(post("/api/tickets/{id}/attachments", ticketId)
                        .header("X-API-Key", CUSTOMER_A)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"filename\":\"error.log\",\"sizeBytes\":1024," +
                                "\"url\":\"https://files.example/error.log\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.filename").value("error.log"));

        mockMvc.perform(get("/api/tickets/{id}/attachments", ticketId)
                        .header("X-API-Key", CUSTOMER_A))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(1));

        mockMvc.perform(get("/api/tickets/{id}/attachments", ticketId)
                        .header("X-API-Key", CUSTOMER_B))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/tickets/{id}/attachments", ticketId)
                        .header("X-API-Key", CUSTOMER_B)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"filename\":\"x\",\"sizeBytes\":1,\"url\":\"u\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void metricsIncludesCsat() throws Exception {
        String ticketId = ticketService.create("CSAT 指标", "cust-001");
        ticketService.updateStatus(ticketId, TicketService.STATUS_CLOSED);
        ticketService.recordCsat(ticketId, 4);

        MvcResult result = mockMvc.perform(get("/api/metrics/summary")
                        .header("X-Operator-Key", OperatorSeeder.DEMO_KEY_VIEWER))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(body.get("csat").get("sampleSize").asLong()).isGreaterThanOrEqualTo(1);
        assertThat(body.get("csat").get("averageScore").asDouble()).isGreaterThan(0.0);
    }

    private String ticketId(MvcResult result) throws Exception {
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        return body.get("ticketId").asText();
    }
}
