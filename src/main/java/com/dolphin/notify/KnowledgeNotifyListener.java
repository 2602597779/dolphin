package com.dolphin.notify;

import com.dolphin.event.KnowledgeNotificationEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 知识库通知监听器:把生命周期事件交给当前 {@link NotifySender} 通道。
 *
 * <p>通知失败只记录日志,不影响知识状态流转。
 */
@Component
public class KnowledgeNotifyListener {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeNotifyListener.class);

    private final NotifySender notifySender;

    public KnowledgeNotifyListener(NotifySender notifySender) {
        this.notifySender = notifySender;
    }

    @EventListener
    public void on(KnowledgeNotificationEvent event) {
        try {
            if (!notifySender.send(event.title(), event.text())) {
                log.debug("[kb] 知识通知未发送(通道未配置或被拒): {}", event.title());
            }
        } catch (Exception e) {
            log.warn("[kb] 知识通知发送失败: {} - {}", event.title(), e.getMessage());
        }
    }
}
