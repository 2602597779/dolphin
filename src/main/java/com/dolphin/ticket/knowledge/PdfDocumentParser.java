package com.dolphin.ticket.knowledge;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

/**
 * PDF 解析:按页面顺序抽取文本层。
 *
 * <p>扫描件没有文本层,这里明确拒绝并提示"可能是扫描件",不静默入库空文档;
 * OCR 不在本期范围。
 */
@Component
public class PdfDocumentParser implements DocumentParser {

    @Override
    public boolean supports(String filename, String mimeType) {
        if (DocumentParser.hasExtension(filename, "pdf")) {
            return true;
        }
        return mimeType != null && mimeType.toLowerCase().contains("pdf");
    }

    @Override
    public Content parse(byte[] bytes, String filename) {
        try (PDDocument document = PDDocument.load(bytes)) {
            if (document.isEncrypted()) {
                throw new KnowledgePipelineException("PARSING", "PDF 已加密,无法解析");
            }
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            String text = stripper.getText(document);
            if (text == null || text.isBlank()) {
                throw new KnowledgePipelineException("PARSING",
                        "PDF 未提取到文本,可能是扫描件(本期不支持 OCR)");
            }
            return new Content(text, null);
        } catch (KnowledgePipelineException e) {
            throw e;
        } catch (Exception e) {
            throw new KnowledgePipelineException("PARSING", "PDF 解析失败: " + e.getMessage());
        }
    }

    @Override
    public String format() {
        return "PDF";
    }
}
