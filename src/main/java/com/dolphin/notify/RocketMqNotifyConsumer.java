package com.dolphin.notify;

import com.dolphin.alert.DingTalkNotifier;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.common.message.MessageExt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * RocketMQ 通知消费端:消费 topic 后调用真正的下游发送(当前为钉钉直发)。
 *
 * <p>发送失败返回 {@code RECONSUME_LATER},由 RocketMQ 按消费组重试策略重投,
 * 超过最大重试次数进入死信队列(可人工重放)。
 */
public class RocketMqNotifyConsumer {

    private static final Logger log = LoggerFactory.getLogger(RocketMqNotifyConsumer.class);

    private final DefaultMQPushConsumer consumer;
    private final NotifySender downstream;
    private final NotifyProperties.Rocketmq config;
    private final ObjectMapper objectMapper;

    public RocketMqNotifyConsumer(DefaultMQPushConsumer consumer, DingTalkNotifier notifier,
                                  NotifyProperties.Rocketmq config, ObjectMapper objectMapper) {
        this.consumer = consumer;
        this.downstream = new DirectNotifySender(notifier);
        this.config = config;
        this.objectMapper = objectMapper;
    }

    /** 由 Spring 在 Bean 初始化时调用 */
    public void start() throws Exception {
        consumer.setNamesrvAddr(config.getNameserver());
        consumer.subscribe(config.getTopic(), config.getTag());
        consumer.registerMessageListener((MessageListenerConcurrently) (messages, context) -> {
            for (MessageExt message : messages) {
                try {
                    RocketMqNotifyCodec.Payload payload =
                            RocketMqNotifyCodec.decode(objectMapper, message.getBody());
                    if (!downstream.send(payload.title(), payload.text())) {
                        log.warn("[rocketmq-notify] 下游发送失败,稍后重试 msgId={} title={}",
                                message.getMsgId(), payload.title());
                        return ConsumeConcurrentlyStatus.RECONSUME_LATER;
                    }
                } catch (Exception e) {
                    log.warn("[rocketmq-notify] 消息处理失败,稍后重试 msgId={}: {}",
                            message.getMsgId(), e.getMessage());
                    return ConsumeConcurrentlyStatus.RECONSUME_LATER;
                }
            }
            return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
        });
        consumer.start();
        log.info("[rocketmq-notify] 消费者已启动 nameserver={} topic={} group={}",
                config.getNameserver(), config.getTopic(), config.getConsumerGroup());
    }

    /** 由 Spring 在 Bean 销毁时调用 */
    public void shutdown() {
        consumer.shutdown();
    }
}
