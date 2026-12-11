package com.dolphin.ticket.knowledge;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** PDF OCR 兜底:文本层优先、无文本时逐页渲染、未启用时明确拒绝。 */
class PdfDocumentParserOcrTest {

    private static final class CountingOcrEngine implements OcrEngine {

        private final boolean available;
        private final AtomicInteger calls = new AtomicInteger();

        private CountingOcrEngine(boolean available) {
            this.available = available;
        }

        @Override
        public boolean available() {
            return available;
        }

        @Override
        public String recognize(byte[] image, String mimeType) {
            calls.incrementAndGet();
            assertThat(mimeType).isEqualTo("image/png");
            assertThat(image.length).isGreaterThan(0);
            return "扫描件文字";
        }
    }

    @Test
    void ocrFallbackForScannedPdf() throws Exception {
        CountingOcrEngine engine = new CountingOcrEngine(true);
        PdfDocumentParser parser = new PdfDocumentParser(enabledProperties(), engine);

        DocumentParser.Content content = parser.parse(blankPdf(), "scan.pdf");

        assertThat(content.text()).contains("扫描件文字");
        assertThat(engine.calls.get()).isEqualTo(1);
    }

    @Test
    void textLayerWinsWithoutOcrCall() throws Exception {
        CountingOcrEngine engine = new CountingOcrEngine(true);
        PdfDocumentParser parser = new PdfDocumentParser(enabledProperties(), engine);

        DocumentParser.Content content = parser.parse(
                DocumentParserTest.samplePdf("PDFKnowledgeText"), "manual.pdf");

        assertThat(content.text()).contains("PDFKnowledgeText");
        assertThat(engine.calls.get()).isZero();
    }

    @Test
    void scannedPdfRejectedWhenOcrUnavailable() throws Exception {
        PdfDocumentParser parser = new PdfDocumentParser(
                enabledProperties(), new CountingOcrEngine(false));

        assertThatThrownBy(() -> parser.parse(blankPdf(), "scan.pdf"))
                .isInstanceOf(KnowledgePipelineException.class)
                .hasMessageContaining("OCR 未启用");
    }

    private static KnowledgeProperties enabledProperties() {
        KnowledgeProperties properties = new KnowledgeProperties();
        properties.getOcr().setEnabled(true);
        properties.getOcr().setApiKey("test-key");
        return properties;
    }

    private static byte[] blankPdf() throws Exception {
        try (PDDocument document = new PDDocument();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            document.addPage(new PDPage());
            document.save(output);
            return output.toByteArray();
        }
    }
}
