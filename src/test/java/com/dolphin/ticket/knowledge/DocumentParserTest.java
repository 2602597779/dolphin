package com.dolphin.ticket.knowledge;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 解析器回归:PDF 文本层、Word 段落/表格、格式分发与不支持类型。 */
class DocumentParserTest {

    private final DocumentParserRegistry registry = new DocumentParserRegistry(List.of(
            new PlainTextParser(new TextDecoder()),
            new PdfDocumentParser(),
            new WordDocumentParser(),
            new HtmlDocumentParser(new HtmlContentExtractor())));

    @Test
    void parsesPdfTextLayer() throws Exception {
        DocumentParserRegistry.Parsed parsed = registry.parse(
                samplePdf("PDFKnowledgeText"), "manual.pdf", "application/pdf");

        assertThat(parsed.format()).isEqualTo("PDF");
        assertThat(parsed.text()).contains("PDFKnowledgeText");
    }

    @Test
    void parsesDocxParagraphAndTable() throws Exception {
        DocumentParserRegistry.Parsed parsed = registry.parse(
                sampleDocx(), "manual.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document");

        assertThat(parsed.format()).isEqualTo("DOCX");
        assertThat(parsed.text()).contains("Word 知识文档").contains("列1 | 列2");
    }

    @Test
    void plainTextStillUsesDecoder() {
        DocumentParserRegistry.Parsed parsed = registry.parse(
                "中文知识".getBytes(StandardCharsets.UTF_8), "a.md", "text/markdown");

        assertThat(parsed.format()).isEqualTo("TEXT");
        assertThat(parsed.text()).isEqualTo("中文知识");
    }

    @Test
    void parsesHtmlAndCarriesPageTitle() {
        String html = "<html><head><title>HTML 知识文档</title></head><body>"
                + "<article><h1>正文标题</h1><p>这是一段足够长的 HTML 正文内容。</p></article>"
                + "</body></html>";

        DocumentParserRegistry.Parsed parsed = registry.parse(
                html.getBytes(StandardCharsets.UTF_8), "doc.html", "text/html");

        assertThat(parsed.format()).isEqualTo("HTML");
        assertThat(parsed.title()).isEqualTo("HTML 知识文档");
        assertThat(parsed.text()).contains("# 正文标题", "这是一段足够长的 HTML 正文内容。");
    }

    @Test
    void unsupportedExtensionIsRejected() {
        assertThatThrownBy(() -> registry.parse(new byte[]{1, 2, 3}, "manual.exe", "application/octet-stream"))
                .isInstanceOf(KnowledgePipelineException.class)
                .hasMessageContaining("不支持的文件类型");
    }

    static byte[] samplePdf(String text) throws Exception {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                content.beginText();
                content.setFont(PDType1Font.HELVETICA, 12);
                content.newLineAtOffset(72, 700);
                content.showText(text);
                content.newLineAtOffset(0, -20);
                content.showText("This is a longer paragraph for knowledge ingestion validation.");
                content.endText();
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    static byte[] sampleDocx() throws Exception {
        try (XWPFDocument document = new XWPFDocument()) {
            document.createParagraph().createRun()
                    .setText("Word 知识文档:这是一篇用于验证 Word 解析与知识摄取流程的文档,内容足够长。");
            XWPFTable table = document.createTable(1, 2);
            table.getRow(0).getCell(0).setText("列1");
            table.getRow(0).getCell(1).setText("列2");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.write(out);
            return out.toByteArray();
        }
    }
}
