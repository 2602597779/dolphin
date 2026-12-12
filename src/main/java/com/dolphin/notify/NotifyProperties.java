package com.dolphin.notify;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 通知通道配置({@code dolphin.notify.*})。
 *
 * <p>{@code channel=direct} 同步直发(既有语义,默认) | {@code mq} 进程内 MQ 语义
 * (有界缓冲 + 限速消费 + 失败重试 + 死信计数) | {@code rocketmq} 真实 RocketMQ。
 */
@ConfigurationProperties(prefix = "dolphin.notify")
public class NotifyProperties {

    /** 通道:direct=同步直发(默认) | mq=进程内 MQ 语义 | rocketmq=真实 RocketMQ */
    private String channel = "direct";

    /** RocketMQ 参数(channel=rocketmq 时生效) */
    private Rocketmq rocketmq = new Rocketmq();

    /** mq 模式缓冲队列容量(有界;满即拒绝,旁路可丢) */
    private int queueCapacity = 200;

    /** mq 模式两条通知最小间隔(毫秒):默认 3000=20 条/分钟,对齐钉钉机器人限流 */
    private long intervalMs = 3000;

    /** 单条消息失败重试次数(共尝试 max-retries+1 次),耗尽进死信 */
    private int maxRetries = 2;

    /** 线性退避基数(毫秒):第 n 次重试前等待 retry-backoff-ms × n */
    private long retryBackoffMs = 1000;

    public String getChannel() {
        return channel;
    }

    public void setChannel(String channel) {
        this.channel = channel;
    }

    public int getQueueCapacity() {
        return queueCapacity;
    }

    public void setQueueCapacity(int queueCapacity) {
        this.queueCapacity = queueCapacity;
    }

    public long getIntervalMs() {
        return intervalMs;
    }

    public void setIntervalMs(long intervalMs) {
        this.intervalMs = intervalMs;
    }

    public int getMaxRetries() {
        return maxRetries;
    }

    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    public long getRetryBackoffMs() {
        return retryBackoffMs;
    }

    public void setRetryBackoffMs(long retryBackoffMs) {
        this.retryBackoffMs = retryBackoffMs;
    }

    public Rocketmq getRocketmq() {
        return rocketmq;
    }

    public void setRocketmq(Rocketmq rocketmq) {
        this.rocketmq = rocketmq;
    }

    /** RocketMQ 连接与主题配置 */
    public static class Rocketmq {

        private String nameserver = "127.0.0.1:9876";
        private String topic = "dolphin-notify";
        private String tag = "notify";
        private String producerGroup = "dolphin-notify-producer";
        private String consumerGroup = "dolphin-notify-consumer";
        private int sendTimeoutMs = 3000;

        public String getNameserver() {
            return nameserver;
        }

        public void setNameserver(String nameserver) {
            this.nameserver = nameserver;
        }

        public String getTopic() {
            return topic;
        }

        public void setTopic(String topic) {
            this.topic = topic;
        }

        public String getTag() {
            return tag;
        }

        public void setTag(String tag) {
            this.tag = tag;
        }

        public String getProducerGroup() {
            return producerGroup;
        }

        public void setProducerGroup(String producerGroup) {
            this.producerGroup = producerGroup;
        }

        public String getConsumerGroup() {
            return consumerGroup;
        }

        public void setConsumerGroup(String consumerGroup) {
            this.consumerGroup = consumerGroup;
        }

        public int getSendTimeoutMs() {
            return sendTimeoutMs;
        }

        public void setSendTimeoutMs(int sendTimeoutMs) {
            this.sendTimeoutMs = sendTimeoutMs;
        }
    }
}
