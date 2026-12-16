package com.dolphin.notify;

import com.dolphin.customer.repo.CustomerContactEntity;
import com.dolphin.customer.repo.CustomerContactRepository;
import com.dolphin.notify.repo.CustomerNotificationOutboxEntity;
import com.dolphin.notify.repo.CustomerNotificationOutboxRepository;
import com.dolphin.ticket.service.TicketService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 客户结果通知 outbox:落库 → 发送 → 失败退避/终态 → 人工重放。
 *
 * <p>关闭测试事务包裹,让 outbox 的 REQUIRES_NEW 行级事务真实提交,验证"提交后立即发送"。
 */
@DataJpaTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class CustomerNotificationServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-16T10:00:00Z");
    private static final String TICKET = "T-NOTIFY";

    @Autowired
    private CustomerNotificationOutboxRepository outboxRepository;
    @Autowired
    private CustomerContactRepository contactRepository;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private final CustomerNotifier notifier = mock(CustomerNotifier.class);

    private CustomerNotificationProperties properties;
    private CustomerNotificationService service;

    @BeforeEach
    void setUp() {
        // 本测试关闭事务包裹(验证真实提交),需手工清理上一个用例的数据
        outboxRepository.deleteAll();
        contactRepository.deleteAll();
        properties = new CustomerNotificationProperties();
        service = new CustomerNotificationService(outboxRepository, contactRepository,
                notifier, properties, Clock.fixed(NOW, ZoneOffset.UTC),
                new SimpleMeterRegistry(), transactionManager);
    }

    @Test
    void enqueueAndSendMarksDone() {
        contact("https://hooks.example.com/dolphin");
        when(notifier.send(any(), anyString(), anyString(), anyString())).thenReturn(true);

        assertThat(service.enqueueOutcome(TICKET, "cust-001",TicketService.STATUS_CLOSED, "重启完成,已恢复")).isEqualTo(1);

        CustomerNotificationOutboxEntity row = onlyRow();
        assertThat(row.getStatus()).isEqualTo(CustomerNotificationOutboxEntity.STATUS_DONE);
        assertThat(row.getEventType()).isEqualTo(CustomerNotificationOutboxEntity.EVENT_CLOSED);
        assertThat(row.getSubject()).contains(TICKET);
        assertThat(row.getSentAt()).isEqualTo(NOW);
        assertThat(row.getAttempts()).isZero();
        verify(notifier).send(any(), anyString(), anyString(), anyString());
    }

    @Test
    void noContactSkipsWithAudit() {
        assertThat(service.enqueueOutcome(TICKET, "cust-001",TicketService.STATUS_CLOSED, "已处理")).isZero();
        assertThat(outboxRepository.findAll()).isEmpty();
    }

    @Test
    void failureRetriesWithBackoffThenDead() {
        contact("https://hooks.example.com/dolphin");
        properties.setMaxAttempts(2);
        when(notifier.send(any(), anyString(), anyString(), anyString())).thenReturn(false);

        service.enqueueOutcome(TICKET, "cust-001",TicketService.STATUS_ESCALATED, "已转人工");
        CustomerNotificationOutboxEntity first = onlyRow();
        assertThat(first.getStatus()).isEqualTo(CustomerNotificationOutboxEntity.STATUS_PENDING);
        assertThat(first.getAttempts()).isEqualTo(1);
        assertThat(first.getNextAttemptAt()).isAfter(NOW);

        // 到期后再次消费失败 → 达到上限转 DEAD
        first.setNextAttemptAt(NOW);
        outboxRepository.save(first);
        assertThat(service.drain(10)).isEqualTo(1);

        CustomerNotificationOutboxEntity dead = onlyRow();
        assertThat(dead.getStatus()).isEqualTo(CustomerNotificationOutboxEntity.STATUS_DEAD);
        assertThat(dead.getAttempts()).isEqualTo(2);
    }

    @Test
    void requeueDeadAndSend() {
        contact("https://hooks.example.com/dolphin");
        properties.setMaxAttempts(1);
        when(notifier.send(any(), anyString(), anyString(), anyString())).thenReturn(false);
        service.enqueueOutcome(TICKET, "cust-001",TicketService.STATUS_CLOSED, "已处理");
        CustomerNotificationOutboxEntity dead = onlyRow();
        assertThat(dead.getStatus()).isEqualTo(CustomerNotificationOutboxEntity.STATUS_DEAD);

        when(notifier.send(any(), anyString(), anyString(), anyString())).thenReturn(true);
        assertThat(service.requeueDead(dead.getId())).isTrue();

        CustomerNotificationOutboxEntity done = onlyRow();
        assertThat(done.getStatus()).isEqualTo(CustomerNotificationOutboxEntity.STATUS_DONE);
        assertThat(done.getAttempts()).isZero();
        assertThat(service.requeueDead(dead.getId())).isFalse();
    }

    @Test
    void disabledSwitchSkipsEverything() {
        properties.setEnabled(false);
        contact("https://hooks.example.com/dolphin");

        assertThat(service.enqueueOutcome(TICKET, "cust-001",TicketService.STATUS_CLOSED, "已处理")).isZero();
        assertThat(outboxRepository.findAll()).isEmpty();
    }

    @Test
    void countsAndViewsReflectRows() {
        contact("https://hooks.example.com/dolphin");
        when(notifier.send(any(), anyString(), anyString(), anyString())).thenReturn(true);
        service.enqueueOutcome(TICKET, "cust-001",TicketService.STATUS_CLOSED, "已处理");

        assertThat(service.statusCounts())
                .containsEntry(CustomerNotificationOutboxEntity.STATUS_DONE, 1L)
                .containsEntry(CustomerNotificationOutboxEntity.STATUS_PENDING, 0L);
        List<CustomerNotificationService.OutboxRow> rows = service.listByTicket(TICKET);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).status()).isEqualTo(CustomerNotificationOutboxEntity.STATUS_DONE);
        assertThat(service.listByStatus(CustomerNotificationOutboxEntity.STATUS_DONE)).hasSize(1);
    }

    private void contact(String address) {
        contactRepository.save(new CustomerContactEntity("cust-001", "WEBHOOK", address, true,
                NOW.minus(Duration.ofDays(1))));
    }

    private CustomerNotificationOutboxEntity onlyRow() {
        List<CustomerNotificationOutboxEntity> rows = outboxRepository.findByTicketIdOrderByIdAsc(TICKET);
        assertThat(rows).hasSize(1);
        return rows.get(0);
    }
}
