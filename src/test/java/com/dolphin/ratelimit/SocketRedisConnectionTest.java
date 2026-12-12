package com.dolphin.ratelimit;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 最小 Redis 客户端:RESP 命令编码与响应解析(不依赖真实 Redis)。 */
class SocketRedisConnectionTest {

    @Test
    void encodesCommandAsRespArray() {
        byte[] encoded = SocketRedisConnection.encodeCommand("EVAL", "return 1", "1", "k");

        assertThat(new String(encoded, StandardCharsets.UTF_8))
                .isEqualTo("*4\r\n$4\r\nEVAL\r\n$8\r\nreturn 1\r\n$1\r\n1\r\n$1\r\nk\r\n");
    }

    @Test
    void parsesSimpleIntegerBulkAndArrayReplies() throws Exception {
        assertThat(SocketRedisConnection.readReply(reply("+OK\r\n"))).isEqualTo("OK");
        assertThat(SocketRedisConnection.readReply(reply(":5\r\n"))).isEqualTo(5L);
        assertThat(SocketRedisConnection.readReply(reply("$3\r\nabc\r\n"))).isEqualTo("abc");
        assertThat(SocketRedisConnection.readReply(reply("*2\r\n:1\r\n:2\r\n")))
                .isEqualTo(List.of(1L, 2L));
        assertThat(SocketRedisConnection.readReply(reply("$-1\r\n"))).isNull();
    }

    @Test
    void errorReplyBecomesException() {
        assertThatThrownBy(() -> SocketRedisConnection.readReply(reply("-ERR bad command\r\n")))
                .isInstanceOf(SocketRedisConnection.RedisCommandException.class)
                .hasMessageContaining("ERR bad command");
    }

    private static ByteArrayInputStream reply(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }
}
