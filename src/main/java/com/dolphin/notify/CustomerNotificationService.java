package com.dolphin.notify;

import com.dolphin.customer.repo.CustomerContactEntity;
import com.dolphin.customer.repo.CustomerContactRepository;
import com.dolphin.notify.repo.CustomerNotificationOutboxEntity;
import com.dolphin.notify.repo.CustomerNotificationOutboxRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 客户结果通知:事务性 outbox + 可重试外发。
 *
 * <p>为什么不在结单事务里直接发 webhook:外部调用慢且可能失败,放进业务事务会拖长事务、
 * 外部故障还会把已完成的结单回滚。这里把「结论落库」与「外发」拆开:
 * <ul>
 *   <li>结单/转人工事务内只写 outbox(PENDING),与状态同事务提交;</li>
 *   <li>提交后尽力消费一次(正常路径客户很快收到),失败不抛给业务;</li>
 *   <li>{@link CustomerNotificationOutboxJob} 周期按退避重试,超过上限转 DEAD 等人工重放;</li>
 *   <li>条件更新抢占 PROCESSING,多实例下同一行只被一个实例发送。</li>
 * </ul>
 *
 * <p>无联系方式时跳过并审计,不影响工单主流程。
 */
@Service
public class CustomerNotificationService {

    private static final Logger log = LoggerFactory.getLogger(CustomerNotificationService.class);

    private final CustomerNotificationOutboxRepository outboxRepository;
    private final CustomerContactRepository contactRepository;
    private final CustomerNotifier notifier;
    private final CustomerNotificationProperties properties;
    private final Clock clock;
    private final MeterRegistry meterRegistry;
    private final TransactionTemplate transactionTemplate;

    public CustomerNotificationService(CustomerNotificationOutboxRepository outboxRepository,
                                       CustomerContactRepository contactRepository,
                                       CustomerNotifier notifier,
                                       CustomerNotificationProperties properties,
                                       Clock clock,
                                       MeterRegistry meterRegistry,
                                       PlatformTransactionManager transactionManager) {
        this.outboxRepository = outboxRepository;
        this.contactRepository = contactRepository;
        this.notifier = notifier;
        this.properties = properties;
        this.clock = clock;
        this.meterRegistry = meterRegistry;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        Gauge.builder("dolphin.customer.notify.pending", outboxRepository,
                        repository -> repository.countByStatus(CustomerNotificationOutboxEntity.STATUS_PENDING))
                .description("待外发的客户通知条数")
                .register(meterRegistry);
    }

    /**
     * 结单/转人工时落 outbox(事务内调用),提交后立即尽力发送。
     *
     * @return 本次落库的通知条数(无联系方式/开关关闭为 0)
     */
    @Transactional
    public int enqueueOutcome(String ticketId, String tenantId, String status, String message) {
        if (!properties.isEnabled() || ticketId == null || ticketId.isBlank()) {
            return 0;
        }
        List<CustomerContactEntity> contacts = tenantId == null || tenantId.isBlank()
                ? List.of()
                : contactRepository.findByTenantIdAndEnabledTrueOrderByIdAsc(tenantId);
        if (contacts.isEmpty()) {
            log.info("[customer-notify] 跳过:无客户联系方式 ticketId={} tenant={}", ticketId, tenantId);
            return 0;
        }
        boolean closed = "CLOSED".equals(status);
        String eventType = closed
                ? CustomerNotificationOutboxEntity.EVENT_CLOSED
                : CustomerNotificationOutboxEntity.EVENT_ESCALATED;
        String subject = closed
                ? "工单已处理完成: " + ticketId
                : "工单已转人工处理: " + ticketId;
        String content = message == null ? "" : message;
        Instant now = clock.instant();
        List<Long> ids = new ArrayList<>();
        for (CustomerContactEntity contact : contacts) {
            ids.add(outboxRepository.save(new CustomerNotificationOutboxEntity(ticketId, tenantId,
                    contact.getChannel(), contact.getAddress(), eventType, subject, content, now)).getId());
        }
        log.info("[customer-notify] 落 outbox ticketId={} tenant={} event={} contacts={}",
                ticketId, tenantId, eventType, contacts.size());
        dispatchAfterCommit(ids);
        return ids.size();
    }

    private void dispatchAfterCommit(List<Long> ids) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatch(ids);
                }
            });
        } else {
            dispatch(ids);
        }
    }

    /** 消费指定通知(每行独立事务,单行失败不影响后续行) */
    public int dispatch(List<Long> ids) {
        int processed = 0;
        for (Long id : ids) {
            if (id == null) {
                continue;
            }
            Integer consumed = transactionTemplate.execute(status -> dispatchOne(id));
            if (consumed != null && consumed > 0) {
                processed += consumed;
            }
        }
        return processed;
    }

    private int dispatchOne(Long id) {
        CustomerNotificationOutboxEntity entity = outboxRepository.findById(id).orElse(null);
        if (entity == null || !CustomerNotificationOutboxEntity.STATUS_PENDING.equals(entity.getStatus())) {
            return 0;
        }
        Instant now = clock.instant();
        if (outboxRepository.markStatus(id, CustomerNotificationOutboxEntity.STATUS_PENDING,
                CustomerNotificationOutboxEntity.STATUS_PROCESSING, now) != 1) {
            return 0;
        }
        CustomerContactEntity contact = new CustomerContactEntity(entity.getTenantId(),
                entity.getChannel(), entity.getRecipient(), true, entity.getCreatedAt());
        boolean ok;
        try {
            ok = notifier.send(contact, entity.getEventType(), entity.getSubject(), entity.getContent());
        } catch (Exception e) {
            // 实现契约要求不抛异常,这里再兜一层,保证 outbox 一定落到可重试状态
            ok = false;
            entity.setLastError(e.getMessage());
        }
        if (ok) {
            entity.setStatus(CustomerNotificationOutboxEntity.STATUS_DONE);
            entity.setSentAt(now);
            entity.setUpdatedAt(now);
            entity.setLastError(null);
            outboxRepository.save(entity);
            Counter.builder("dolphin.customer.notify.sent")
                    .tag("event", entity.getEventType()).register(meterRegistry).increment();
            log.info("[customer-notify] 发送成功 id={} ticketId={} event={}",
                    id, entity.getTicketId(), entity.getEventType());
            return 1;
        }
        int attempts = entity.getAttempts() + 1;
        boolean dead = attempts >= Math.max(1, properties.getMaxAttempts());
        entity.setAttempts(attempts);
        entity.setStatus(dead ? CustomerNotificationOutboxEntity.STATUS_DEAD
                : CustomerNotificationOutboxEntity.STATUS_PENDING);
        entity.setNextAttemptAt(dead ? now : now.plusSeconds(backoffSeconds(attempts)));
        entity.setUpdatedAt(now);
        entity.setLastError(truncate(entity.getLastError() == null
                ? "发送失败(channel=" + entity.getChannel() + ")" : entity.getLastError()));
        outboxRepository.save(entity);
        Counter.builder("dolphin.customer.notify.failed")
                .tag("event", entity.getEventType()).register(meterRegistry).increment();
        log.warn("[customer-notify] 发送失败 id={} ticketId={} attempts={} status={}",
                id, entity.getTicketId(), attempts, entity.getStatus());
        return 1;
    }

    /** 周期消费 PENDING 且到期的待办(定时任务调用) */
    public int drain(int batchSize) {
        List<CustomerNotificationOutboxEntity> due = outboxRepository
                .findTop50ByStatusAndNextAttemptAtLessThanEqualOrderByIdAsc(
                        CustomerNotificationOutboxEntity.STATUS_PENDING, clock.instant());
        int limit = Math.min(Math.max(1, batchSize), due.size());
        return dispatch(due.subList(0, limit).stream().map(CustomerNotificationOutboxEntity::getId).toList());
    }

    /** 手工重放 DEAD 行:重置为 PENDING 并立即消费一次 */
    @Transactional
    public boolean requeueDead(Long id) {
        CustomerNotificationOutboxEntity entity = outboxRepository.findById(id).orElse(null);
        if (entity == null || !CustomerNotificationOutboxEntity.STATUS_DEAD.equals(entity.getStatus())) {
            return false;
        }
        Instant now = clock.instant();
        entity.setStatus(CustomerNotificationOutboxEntity.STATUS_PENDING);
        entity.setAttempts(0);
        entity.setNextAttemptAt(now);
        entity.setUpdatedAt(now);
        outboxRepository.save(entity);
        dispatchAfterCommit(List.of(id));
        return true;
    }

    public List<OutboxRow> listByStatus(String status) {
        return outboxRepository.findTop100ByStatusOrderByIdAsc(status).stream()
                .map(OutboxRow::from).toList();
    }

    public List<OutboxRow> listByTicket(String ticketId) {
        return outboxRepository.findByTicketIdOrderByIdAsc(ticketId).stream()
                .map(OutboxRow::from).toList();
    }

    public Map<String, Long> statusCounts() {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String status : List.of(CustomerNotificationOutboxEntity.STATUS_PENDING,
                CustomerNotificationOutboxEntity.STATUS_PROCESSING,
                CustomerNotificationOutboxEntity.STATUS_DONE,
                CustomerNotificationOutboxEntity.STATUS_DEAD)) {
            counts.put(status, outboxRepository.countByStatus(status));
        }
        return counts;
    }

    /** 运维视图:不暴露 entity */
    public record OutboxRow(Long id, String ticketId, String tenantId, String channel,
                            String eventType, String status, int attempts, String lastError,
                            Instant nextAttemptAt, Instant sentAt, Instant createdAt) {
        static OutboxRow from(CustomerNotificationOutboxEntity e) {
            return new OutboxRow(e.getId(), e.getTicketId(), e.getTenantId(), e.getChannel(),
                    e.getEventType(), e.getStatus(), e.getAttempts(), e.getLastError(),
                    e.getNextAttemptAt(), e.getSentAt(), e.getCreatedAt());
        }
    }

    private static long backoffSeconds(int attempts) {
        return Math.min(300L, 5L << Math.min(attempts - 1, 6));
    }

    private static String truncate(String value) {
        return value.length() <= 1000 ? value : value.substring(0, 1000);
    }
}
