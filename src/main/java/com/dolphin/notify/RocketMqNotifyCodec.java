package com.dolphin.notify;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;

/** RocketMQ 通知消息编解码:JSON 承载标题与正文,避免分隔符转义问题。 */
final class RocketMqNotifyCodec {

    private RocketMqNotifyCodec() {
    }

    record Payload(String title, String text) {
    }

    static byte[] encode(ObjectMapper objectMapper, String title, String text) throws IOException {
        return objectMapper.writeValueAsBytes(new Payload(title, text));
    }

    static Payload decode(ObjectMapper objectMapper, byte[] body) throws IOException {
        Payload payload = objectMapper.readValue(body, Payload.class);
        if (payload == null) {
            throw new IOException("通知消息为空");
        }
        return payload;
    }
}
