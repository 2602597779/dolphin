package com.dolphin.notify;

import com.dolphin.customer.repo.CustomerContactEntity;

/**
 * 客户结果通知外发通道。返回 false 表示本次发送失败(由 outbox 记录并重试),
 * 实现不得向调用方抛异常。
 */
public interface CustomerNotifier {

    boolean send(CustomerContactEntity contact, String eventType, String subject, String content);
}
