package com.dolphin.ticket.knowledge;

import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * 图片文档解析:png/jpg/jpeg/bmp/webp/tiff 等直接交给 OCR 引擎识别。
 *
 * <p>不做本地解码,原样传递字节与 MIME,避免引入额外图像库;识别结果继续走清洗/分块。
 * OCR 未启用时明确拒绝,不产出空文档。
 */
@Component
public class ImageDocumentParser implements DocumentParser {

    private static final String[] EXTENSIONS =
            {"png", "jpg", "jpeg", "bmp", "webp", "tif", "tiff"};

    private final OcrEngine ocrEngine;

    public ImageDocumentParser(OcrEngine ocrEngine) {
        this.ocrEngine = ocrEngine;
    }

    @Override
    public boolean supports(String filename, String mimeType) {
        if (DocumentParser.hasExtension(filename, EXTENSIONS)) {
            return true;
        }
        return mimeType != null && mimeType.toLowerCase(Locale.ROOT).startsWith("image/");
    }

    @Override
    public Content parse(byte[] bytes, String filename) {
        if (!ocrEngine.available()) {
            throw new KnowledgePipelineException("PARSING",
                    "图片文档需要 OCR,当前未启用(dolphin.knowledge.ocr.enabled/api-key)");
        }
        String text = ocrEngine.recognize(bytes, mimeOf(filename));
        if (text == null || text.isBlank()) {
            throw new KnowledgePipelineException("PARSING", "OCR 未识别到文字: " + filename);
        }
        return new Content(text, null);
    }

    @Override
    public String format() {
        return "IMAGE(OCR)";
    }

    private static String mimeOf(String filename) {
        String lower = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (lower.endsWith(".bmp")) {
            return "image/bmp";
        }
        if (lower.endsWith(".webp")) {
            return "image/webp";
        }
        if (lower.endsWith(".tif") || lower.endsWith(".tiff")) {
            return "image/tiff";
        }
        return "image/png";
    }
}
