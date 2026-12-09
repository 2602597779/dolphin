package com.dolphin.ticket.knowledge;

import org.springframework.stereotype.Component;

/**
 * 纯文本/Markdown 解析:只做编码识别,不做格式转换。
 */
@Component
public class PlainTextParser implements DocumentParser {

    private final TextDecoder textDecoder;

    public PlainTextParser(TextDecoder textDecoder) {
        this.textDecoder = textDecoder;
    }

    @Override
    public boolean supports(String filename, String mimeType) {
        if (DocumentParser.hasExtension(filename, "txt", "md", "markdown")) {
            return true;
        }
        return mimeType != null && (mimeType.startsWith("text/"));
    }

    @Override
    public String parse(byte[] bytes, String filename) {
        return textDecoder.decode(bytes).text();
    }

    @Override
    public String format() {
        return "TEXT";
    }
}
