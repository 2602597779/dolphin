package com.dolphin.ticket.knowledge;

import org.springframework.stereotype.Component;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * 上传文本解码:优先 BOM,其次严格 UTF-8,最后回退 GB18030(兼容 GBK)。
 *
 * <p>为什么不能直接 {@code new String(bytes, UTF_8)}:Windows 下大量 .txt/.md
 * 是 GBK 编码,按 UTF-8 解会得到替换字符,清洗后仍可能"看起来成功入库"。
 * 这里用严格解码失败来触发回退,并对二进制/控制字符比例做门禁,避免把
 * 改后缀的二进制文件当文本收进来。
 */
@Component
public class TextDecoder {

    private static final Charset GB18030 = Charset.forName("GB18030");
    private static final double MAX_CONTROL_RATIO = 0.05;

    /** 解码结果:文本 + 实际使用的字符集(便于日志/排障) */
    public record Decoded(String text, String charset) {
    }

    public Decoded decode(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new KnowledgePipelineException("PARSING", "文件为空");
        }

        // BOM 优先级最高:UTF-16 文本天然含 0x00,必须先于二进制判定处理
        if (startsWith(bytes, 0xEF, 0xBB, 0xBF)) {
            return new Decoded(new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8), "UTF-8");
        }
        if (startsWith(bytes, 0xFF, 0xFE)) {
            return new Decoded(new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16LE), "UTF-16LE");
        }
        if (startsWith(bytes, 0xFE, 0xFF)) {
            return new Decoded(new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16BE), "UTF-16BE");
        }

        if (looksBinary(bytes)) {
            throw new KnowledgePipelineException("PARSING", "疑似二进制文件,仅支持文本/Markdown");
        }

        try {
            String text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
            return new Decoded(text, "UTF-8");
        } catch (CharacterCodingException ignored) {
            // 不是合法 UTF-8,回退 GB18030(GBK 的超集)
        }

        String text = new String(bytes, GB18030);
        if (controlRatio(text) > MAX_CONTROL_RATIO) {
            throw new KnowledgePipelineException("PARSING", "文件编码无法识别或疑似二进制");
        }
        return new Decoded(text, "GB18030");
    }

    private static boolean looksBinary(byte[] bytes) {
        int limit = Math.min(bytes.length, 8192);
        int control = 0;
        for (int i = 0; i < limit; i++) {
            int b = bytes[i] & 0xFF;
            if (b == 0) {
                return true;
            }
            if (b < 0x09 || (b > 0x0D && b < 0x20)) {
                control++;
            }
        }
        return control > limit * MAX_CONTROL_RATIO;
    }

    private static double controlRatio(String text) {
        if (text.isEmpty()) {
            return 1.0;
        }
        int control = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\uFFFD' || (c < 0x20 && c != '\n' && c != '\t' && c != '\r')) {
                control++;
            }
        }
        return control / (double) text.length();
    }

    private static boolean startsWith(byte[] bytes, int... prefix) {
        if (bytes.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if ((bytes[i] & 0xFF) != prefix[i]) {
                return false;
            }
        }
        return true;
    }
}
