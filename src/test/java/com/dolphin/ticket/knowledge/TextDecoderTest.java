package com.dolphin.ticket.knowledge;

import org.junit.jupiter.api.Test;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 上传解码回归:UTF-8/GBK/BOM/二进制门禁。 */
class TextDecoderTest {

    private final TextDecoder decoder = new TextDecoder();

    @Test
    void decodesUtf8() {
        TextDecoder.Decoded decoded = decoder.decode("重置密码流程".getBytes(StandardCharsets.UTF_8));

        assertThat(decoded.text()).isEqualTo("重置密码流程");
        assertThat(decoded.charset()).isEqualTo("UTF-8");
    }

    @Test
    void stripsUtf8Bom() {
        byte[] body = "知识文档".getBytes(StandardCharsets.UTF_8);
        byte[] withBom = new byte[body.length + 3];
        withBom[0] = (byte) 0xEF;
        withBom[1] = (byte) 0xBB;
        withBom[2] = (byte) 0xBF;
        System.arraycopy(body, 0, withBom, 3, body.length);

        TextDecoder.Decoded decoded = decoder.decode(withBom);

        assertThat(decoded.text()).isEqualTo("知识文档");
        assertThat(decoded.charset()).isEqualTo("UTF-8");
    }

    @Test
    void fallsBackToGb18030ForGbkContent() {
        byte[] gbk = "GBK 编码的中文知识文档".getBytes(Charset.forName("GBK"));

        TextDecoder.Decoded decoded = decoder.decode(gbk);

        assertThat(decoded.text()).isEqualTo("GBK 编码的中文知识文档");
        assertThat(decoded.charset()).isEqualTo("GB18030");
    }

    @Test
    void rejectsBinaryContent() {
        byte[] binary = new byte[]{0x25, 0x50, 0x44, 0x46, 0x00, 0x01, 0x02, 0x03};

        assertThatThrownBy(() -> decoder.decode(binary))
                .isInstanceOf(KnowledgePipelineException.class)
                .hasMessageContaining("二进制");
    }

    @Test
    void rejectsEmptyContent() {
        assertThatThrownBy(() -> decoder.decode(new byte[0]))
                .isInstanceOf(KnowledgePipelineException.class)
                .hasMessageContaining("为空");
    }
}
