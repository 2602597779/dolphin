package com.dolphin.ticket.knowledge;

import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 解析器注册表:按扩展名/MIME 选择解析器,统一异常语义。
 *
 * <p>新增格式只需实现 {@link DocumentParser} 并注册为 Bean,摄取服务无需改动。
 */
@Component
public class DocumentParserRegistry {

    private final List<DocumentParser> parsers;

    public DocumentParserRegistry(List<DocumentParser> parsers) {
        this.parsers = parsers;
    }

    /** 解析结果:纯文本 + 格式标识 + 可选标题 */
    public record Parsed(String text, String format, String title) {
        public Parsed(String text, String format) {
            this(text, format, null);
        }
    }

    public Parsed parse(byte[] bytes, String filename, String mimeType) {
        DocumentParser parser = parsers.stream()
                .filter(candidate -> candidate.supports(filename, mimeType))
                .findFirst()
                .orElseThrow(() -> new KnowledgePipelineException("PARSING",
                        "不支持的文件类型: " + filename + "(支持文本/Markdown、PDF、Word .docx、HTML)"));
        try {
            DocumentParser.Content content = parser.parse(bytes, filename);
            return new Parsed(content.text(), parser.format(), content.title());
        } catch (KnowledgePipelineException e) {
            throw e;
        } catch (Exception e) {
            throw new KnowledgePipelineException("PARSING", "解析失败: " + e.getMessage());
        }
    }
}
