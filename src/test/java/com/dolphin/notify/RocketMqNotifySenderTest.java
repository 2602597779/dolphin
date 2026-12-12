package com.dolphin.notify;

import com.dolphin.alert.DingTalkNotifier;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.remoting.exception.RemotingException;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.common.message.Message;
import org.apache.rocketmq.common.message.MessageExt;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** RocketMQ 通知通道:投递编码、失败降级、消费转发与重投语义、编解码边界。 */
class RocketMqNotifySenderTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void sendPublishesJsonMessageWithConfiguredTopicAndTag() throws Exception {
        DefaultMQProducer producer = mock(DefaultMQProducer.class);
        when(producer.send(any(Message.class), anyLong())).thenReturn(mock(SendResult.class));
        DingTalkNotifier notifier = mock(DingTalkNotifier.class);
        when(notifier.isConfigured()).thenReturn(true);

        RocketMqNotifySender sender = new RocketMqNotifySender(producer, notifier, config(), objectMapper);

        assertThat(sender.send("标题", "正文")).isTrue();

        ArgumentCaptor<Message> captor = ArgumentCaptor.forClass(Message.class);
        verify(producer).send(captor.capture(), anyLong());
        Message message = captor.getValue();
        assertThat(message.getTopic()).isEqualTo("t-notify");
        assertThat(message.getTags()).isEqualTo("t-tag");
        assertThat(RocketMqNotifyCodec.decode(objectMapper, message.getBody()).title()).isEqualTo("标题");
        assertThat(RocketMqNotifyCodec.decode(objectMapper, message.getBody()).text()).isEqualTo("正文");
        assertThat(sender.isConfigured()).isTrue();
    }

    @Test
    void sendReturnsFalseWhenProducerFails() throws Exception {
        DefaultMQProducer producer = mock(DefaultMQProducer.class);
        when(producer.send(any(Message.class), anyLong())).thenThrow(new RemotingException("broker down"));

        RocketMqNotifySender sender = new RocketMqNotifySender(
                producer, mock(DingTalkNotifier.class), config(), objectMapper);

        assertThat(sender.send("标题", "正文")).isFalse();
    }

    @Test
    void sendReturnsFalseAndKeepsInterruptFlagWhenInterrupted() throws Exception {
        DefaultMQProducer producer = mock(DefaultMQProducer.class);
        when(producer.send(any(Message.class), anyLong())).thenThrow(new InterruptedException("stop"));

        RocketMqNotifySender sender = new RocketMqNotifySender(
                producer, mock(DingTalkNotifier.class), config(), objectMapper);

        assertThat(sender.send("标题", "正文")).isFalse();
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
        Thread.interrupted();
    }

    @Test
    void consumerForwardsPayloadToDownstream() throws Exception {
        DefaultMQPushConsumer consumer = mock(DefaultMQPushConsumer.class);
        DingTalkNotifier notifier = mock(DingTalkNotifier.class);
        when(notifier.isConfigured()).thenReturn(true);
        when(notifier.sendMarkdown("标题", "正文")).thenReturn(true);

        RocketMqNotifyConsumer notifyConsumer =
                new RocketMqNotifyConsumer(consumer, notifier, config(), objectMapper);
        notifyConsumer.start();

        verify(consumer).setNamesrvAddr("127.0.0.1:9876");
        verify(consumer).subscribe("t-notify", "t-tag");
        verify(consumer).start();

        MessageListenerConcurrently listener = captureListener(consumer);
        ConsumeConcurrentlyStatus status = listener.consumeMessage(
                List.of(message("标题", "正文")), null);

        assertThat(status).isEqualTo(ConsumeConcurrentlyStatus.CONSUME_SUCCESS);
        verify(notifier).sendMarkdown("标题", "正文");
    }

    @Test
    void consumerRequestsRedeliveryWhenDownstreamFails() throws Exception {
        DefaultMQPushConsumer consumer = mock(DefaultMQPushConsumer.class);
        DingTalkNotifier notifier = mock(DingTalkNotifier.class);
        when(notifier.isConfigured()).thenReturn(true);
        when(notifier.sendMarkdown(any(), any())).thenReturn(false);

        RocketMqNotifyConsumer notifyConsumer =
                new RocketMqNotifyConsumer(consumer, notifier, config(), objectMapper);
        notifyConsumer.start();

        ConsumeConcurrentlyStatus status = captureListener(consumer).consumeMessage(
                List.of(message("标题", "正文")), null);

        assertThat(status).isEqualTo(ConsumeConcurrentlyStatus.RECONSUME_LATER);
    }

    @Test
    void consumerRequestsRedeliveryWhenPayloadIsBroken() throws Exception {
        DefaultMQPushConsumer consumer = mock(DefaultMQPushConsumer.class);
        RocketMqNotifyConsumer notifyConsumer =
                new RocketMqNotifyConsumer(consumer, mock(DingTalkNotifier.class), config(), objectMapper);
        notifyConsumer.start();

        MessageExt broken = new MessageExt();
        broken.setMsgId("m-broken");
        broken.setBody(new byte[]{1, 2, 3});

        assertThat(captureListener(consumer).consumeMessage(List.of(broken), null))
                .isEqualTo(ConsumeConcurrentlyStatus.RECONSUME_LATER);
    }

    @Test
    void codecRejectsNullPayload() {
        assertThatThrownBy(() -> RocketMqNotifyCodec.decode(objectMapper, "null".getBytes()))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("为空");
    }

    private MessageListenerConcurrently captureListener(DefaultMQPushConsumer consumer) {
        ArgumentCaptor<MessageListenerConcurrently> captor =
                ArgumentCaptor.forClass(MessageListenerConcurrently.class);
        verify(consumer).registerMessageListener(captor.capture());
        return captor.getValue();
    }

    private MessageExt message(String title, String text) throws IOException {
        MessageExt message = new MessageExt();
        message.setMsgId("m-1");
        message.setBody(RocketMqNotifyCodec.encode(objectMapper, title, text));
        return message;
    }

    private NotifyProperties.Rocketmq config() {
        NotifyProperties.Rocketmq config = new NotifyProperties.Rocketmq();
        config.setNameserver("127.0.0.1:9876");
        config.setTopic("t-notify");
        config.setTag("t-tag");
        config.setSendTimeoutMs(1000);
        return config;
    }
}
