package com.dolphin.notify;

import com.dolphin.alert.DingTalkNotifier;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.common.message.Message;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * RocketMQ 通知发送端:{@code NotifySender} 的 MQ 实现。
 *
 * <p>调用方提交通知只做「投递到 topic」,真正的钉钉发送由 {@link RocketMqNotifyConsumer}
 * 消费后完成。与进程内 {@link MqNotifySender} 相比:消息持久化、重启不丢、多实例消费组分摊。
 */
public class RocketMqNotifySender implements NotifySender {

    private static final Logger log = LoggerFactory.getLogger(RocketMqNotifySender.class);

    private final DefaultMQProducer producer;
    private final DingTalkNotifier downstream;
    private final NotifyProperties.Rocketmq config;
    private final ObjectMapper objectMapper;

    public RocketMqNotifySender(DefaultMQProducer producer, DingTalkNotifier downstream,
                                NotifyProperties.Rocketmq config, ObjectMapper objectMapper) {
        this.producer = producer;
        this.downstream = downstream;
        this.config = config;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean isConfigured() {
        return downstream.isConfigured();
    }

    /** 由 Spring 在 Bean 销毁时调用 */
    public void shutdown() {
        producer.shutdown();
    }

    @Override
    public boolean send(String title, String text) {
        try {
            Message message = new Message(config.getTopic(), config.getTag(),
                    RocketMqNotifyCodec.encode(objectMapper, title, text));
            producer.send(message, config.getSendTimeoutMs());
            log.info("[rocketmq-notify] 已投递 topic={} tag={} title={}",
                    config.getTopic(), config.getTag(), title);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("[rocketmq-notify] 投递被中断 title={}: {}", title, e.getMessage());
            return false;
        } catch (Exception e) {
            log.warn("[rocketmq-notify] 投递失败 title={}: {}", title, e.getMessage());
            return false;
        }
    }
}
