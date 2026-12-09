package com.dolphin.ticket.knowledge;

import org.springframework.stereotype.Component;

/**
 * HTML 解析:交给 {@link HtmlContentExtractor} 抽正文,并把页面标题带出来。
 */
@Component
public class HtmlDocumentParser implements DocumentParser {

    private final HtmlContentExtractor extractor;

    public HtmlDocumentParser(HtmlContentExtractor extractor) {
        this.extractor = extractor;
    }

    @Override
    public boolean supports(String filename, String mimeType) {
        if (DocumentParser.hasExtension(filename, "html", "htm", "xhtml")) {
            return true;
        }
        if (mimeType == null) {
            return false;
        }
        String lower = mimeType.toLowerCase();
        return lower.contains("text/html") || lower.contains("application/xhtml");
    }

    @Override
    public Content parse(byte[] bytes, String filename) {
        HtmlContentExtractor.Extracted extracted = extractor.extract(bytes, filename);
        if (extracted.text() == null || extracted.text().isBlank()) {
            throw new KnowledgePipelineException("PARSING", "HTML 未提取到正文");
        }
        return new Content(extracted.text(), extracted.title());
    }

    @Override
    public String format() {
        return "HTML";
    }
}
