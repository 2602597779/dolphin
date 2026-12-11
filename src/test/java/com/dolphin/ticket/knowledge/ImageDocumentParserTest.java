package com.dolphin.ticket.knowledge;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 图片解析:格式识别、MIME 选择、OCR 未启用时的明确拒绝。 */
class ImageDocumentParserTest {

    private static final class FakeOcrEngine implements OcrEngine {

        private final boolean available;
        private final String text;
        private final AtomicReference<String> mimeType = new AtomicReference<>();

        private FakeOcrEngine(boolean available, String text) {
            this.available = available;
            this.text = text;
        }

        @Override
        public boolean available() {
            return available;
        }

        @Override
        public String recognize(byte[] image, String mimeType) {
            this.mimeType.set(mimeType);
            return text;
        }
    }

    @Test
    void supportsImageExtensionsAndMime() {
        ImageDocumentParser parser = new ImageDocumentParser(new FakeOcrEngine(true, "x"));

        assertThat(parser.supports("scan.PNG", null)).isTrue();
        assertThat(parser.supports("photo.webp", null)).isTrue();
        assertThat(parser.supports("unknown", "image/jpeg")).isTrue();
        assertThat(parser.supports("manual.pdf", "application/pdf")).isFalse();
    }

    @Test
    void parsesImageThroughOcrWithMimeByExtension() {
        FakeOcrEngine engine = new FakeOcrEngine(true, "图片里的文字");
        ImageDocumentParser parser = new ImageDocumentParser(engine);

        DocumentParser.Content content = parser.parse(new byte[]{1, 2}, "photo.jpg");

        assertThat(content.text()).isEqualTo("图片里的文字");
        assertThat(content.title()).isNull();
        assertThat(parser.format()).isEqualTo("IMAGE(OCR)");
        assertThat(engine.mimeType.get()).isEqualTo("image/jpeg");
    }

    @Test
    void rejectsWhenOcrUnavailable() {
        ImageDocumentParser parser = new ImageDocumentParser(new FakeOcrEngine(false, ""));

        assertThatThrownBy(() -> parser.parse(new byte[]{1}, "photo.png"))
                .isInstanceOf(KnowledgePipelineException.class)
                .hasMessageContaining("需要 OCR");
    }

    @Test
    void rejectsEmptyOcrResult() {
        ImageDocumentParser parser = new ImageDocumentParser(new FakeOcrEngine(true, "   "));

        assertThatThrownBy(() -> parser.parse(new byte[]{1}, "photo.png"))
                .isInstanceOf(KnowledgePipelineException.class)
                .hasMessageContaining("未识别到文字");
    }
}
