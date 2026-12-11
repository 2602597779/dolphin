package com.dolphin.ticket.knowledge;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;

/**
 * PDF 解析:优先抽取文本层;扫描件无文本层时按页渲染成图片交给 OCR。
 *
 * <p>文本层是主路径(快且无损);只有整篇没有可读文本才触发 OCR,避免对普通 PDF
 * 产生额外模型调用。OCR 未启用时明确拒绝,不静默入库空文档。
 */
@Component
public class PdfDocumentParser implements DocumentParser {

    private static final Logger log = LoggerFactory.getLogger(PdfDocumentParser.class);

    private final KnowledgeProperties properties;
    private final OcrEngine ocrEngine;

    /** 兼容既有单测/手工构造:默认无 OCR。 */
    public PdfDocumentParser() {
        this(new KnowledgeProperties(), new NoOpOcrEngine());
    }

    @Autowired
    public PdfDocumentParser(KnowledgeProperties properties, OcrEngine ocrEngine) {
        this.properties = properties;
        this.ocrEngine = ocrEngine;
    }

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
            String text = extractText(document);
            if (text != null && !text.isBlank()) {
                return new Content(text, null);
            }
            if (!ocrEngine.available()) {
                throw new KnowledgePipelineException("PARSING",
                        "PDF 未提取到文本,可能是扫描件;OCR 未启用(dolphin.knowledge.ocr.enabled/api-key)");
            }
            String ocrText = ocrDocument(document);
            if (ocrText.isBlank()) {
                throw new KnowledgePipelineException("PARSING",
                        "PDF 未提取到文本,OCR 也未识别到内容: " + filename);
            }
            return new Content(ocrText, null);
        } catch (KnowledgePipelineException e) {
            throw e;
        } catch (Exception e) {
            throw new KnowledgePipelineException("PARSING", "PDF 解析失败: " + e.getMessage());
        }
    }

    private static String extractText(PDDocument document) throws Exception {
        PDFTextStripper stripper = new PDFTextStripper();
        stripper.setSortByPosition(true);
        return stripper.getText(document);
    }

    private String ocrDocument(PDDocument document) {
        KnowledgeProperties.Ocr ocr = properties.getOcr();
        int totalPages = document.getNumberOfPages();
        int pages = Math.min(totalPages, Math.max(1, ocr.getMaxPages()));
        int dpi = Math.max(72, ocr.getDpi());
        PDFRenderer renderer = new PDFRenderer(document);
        StringBuilder result = new StringBuilder();
        for (int index = 0; index < pages; index++) {
            String pageText = "";
            try {
                BufferedImage image = renderer.renderImageWithDPI(index, dpi);
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                ImageIO.write(image, "png", output);
                pageText = ocrEngine.recognize(output.toByteArray(), "image/png");
            } catch (Exception e) {
                log.warn("PDF 第 {} 页 OCR 失败: {}", index + 1, e.getMessage());
            }
            if (pages > 1) {
                result.append("=== 第 ").append(index + 1).append(" 页 ===\n");
            }
            result.append(pageText == null ? "" : pageText.strip()).append("\n\n");
        }
        if (totalPages > pages) {
            result.append("[仅识别前 ").append(pages)
                    .append(" 页,共 ").append(totalPages).append(" 页]");
        }
        return result.toString().strip();
    }

    @Override
    public String format() {
        return "PDF";
    }
}
