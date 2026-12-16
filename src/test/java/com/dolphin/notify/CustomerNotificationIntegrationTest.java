package com.dolphin.notify;

import com.dolphin.customer.CustomerSeeder;
import com.dolphin.customer.repo.CustomerContactEntity;
import com.dolphin.customer.repo.CustomerContactRepository;
import com.dolphin.notify.repo.CustomerNotificationOutboxEntity;
import com.dolphin.notify.repo.CustomerNotificationOutboxRepository;
import com.dolphin.ticket.service.TicketService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 客户结果通知接线回归:工单结单事务提交后自动落 outbox(按客户联系方式)。
 *
 * <p>webhook 指向本地不可达端口,发送失败不影响断言——本测试验证的是"结单 → 通知待办"
 * 的接线,重试/终态由 {@link CustomerNotificationServiceTest} 覆盖。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:dolphin-customer-notify;DB_CLOSE_DELAY=-1",
        "dolphin.customer.notify.scan-interval=1h",
        "dolphin.rag.vector-store-path=target/dolphin-customer-notify-vector-store.json"
})
@AutoConfigureMockMvc
@ActiveProfiles("offline")
class CustomerNotificationIntegrationTest {

    private static final String CONSULT_MESSAGE = "SLB 健康检查怎么配置";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private TicketService ticketService;
    @Autowired
    private CustomerSeeder customerSeeder;
    @Autowired
    private CustomerContactRepository contactRepository;
    @Autowired
    private CustomerNotificationOutboxRepository outboxRepository;

    @BeforeEach
    void seed() {
        customerSeeder.run();
        outboxRepository.deleteAll();
        contactRepository.deleteAll();
        contactRepository.save(new CustomerContactEntity("cust-001", "WEBHOOK",
                "http://127.0.0.1:1/dolphin-webhook-unreachable", true, Instant.now()));
    }

    @Test
    void closedTicketEnqueuesCustomerNotification() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/tickets/submit")
                        .header("X-API-Key", CustomerSeeder.DEMO_KEY_ALPHA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"" + CONSULT_MESSAGE + "\"}"))
                .andExpect(status().isAccepted())
                .andReturn();
        String body = result.getResponse().getContentAsString();
        String ticketId = body.replaceAll(".*\"ticketId\"\\s*:\\s*\"([^\"]+)\".*", "$1");
        assertThat(ticketId).isNotBlank();

        awaitStatus(ticketId, TicketService.STATUS_CLOSED);
        List<CustomerNotificationOutboxEntity> rows = awaitOutbox(ticketId);
        assertThat(rows).hasSize(1);
        CustomerNotificationOutboxEntity row = rows.get(0);
        assertThat(row.getTenantId()).isEqualTo("cust-001");
        assertThat(row.getEventType()).isEqualTo(CustomerNotificationOutboxEntity.EVENT_CLOSED);
        assertThat(row.getSubject()).contains(ticketId);
        assertThat(row.getRecipient()).contains("127.0.0.1");
    }

    private void awaitStatus(String ticketId, String expected) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (System.nanoTime() < deadline) {
            String status = ticketService.get(ticketId).map(TicketService.Ticket::status).orElse(null);
            if (expected.equals(status)) {
                return;
            }
            sleep();
        }
        throw new AssertionError("等待工单状态超时 ticketId=" + ticketId);
    }

    private List<CustomerNotificationOutboxEntity> awaitOutbox(String ticketId) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (System.nanoTime() < deadline) {
            List<CustomerNotificationOutboxEntity> rows =
                    outboxRepository.findByTicketIdOrderByIdAsc(ticketId);
            if (!rows.isEmpty()) {
                return rows;
            }
            sleep();
        }
        throw new AssertionError("等待客户通知 outbox 落库超时 ticketId=" + ticketId);
    }

    private void sleep() {
        try {
            Thread.sleep(25);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
