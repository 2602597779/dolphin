package com.dolphin.notify;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 客户通知 outbox 定时消费:回收失败重试(正常路径已在提交后立即发送)。 */
@Component
public class CustomerNotificationOutboxJob {

    private static final Logger log = LoggerFactory.getLogger(CustomerNotificationOutboxJob.class);

    private final CustomerNotificationService notificationService;
    private final CustomerNotificationProperties properties;

    public CustomerNotificationOutboxJob(CustomerNotificationService notificationService,
                                         CustomerNotificationProperties properties) {
        this.notificationService = notificationService;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${dolphin.customer.notify.scan-interval:10s}",
            initialDelayString = "${dolphin.customer.notify.initial-delay:5s}")
    public void drain() {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            int processed = notificationService.drain(properties.getBatchSize());
            if (processed > 0) {
                log.info("[customer-notify] 定时消费完成 processed={}", processed);
            }
        } catch (Exception e) {
            log.warn("[customer-notify] 定时消费失败: {}", e.getMessage());
        }
    }
}
