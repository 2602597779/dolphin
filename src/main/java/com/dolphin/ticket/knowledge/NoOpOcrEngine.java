package com.dolphin.ticket.knowledge;

/**
 * 空实现:未装配真实 OCR 时的兜底,保证解析器构造不依赖外部服务。
 *
 * <p>不注册为 Bean;生产装配使用 {@link HttpOcrEngine}。
 */
public class NoOpOcrEngine implements OcrEngine {

    @Override
    public boolean available() {
        return false;
    }

    @Override
    public String recognize(byte[] image, String mimeType) {
        throw new KnowledgePipelineException("PARSING", "OCR 未启用,无法识别图片内容");
    }
}
