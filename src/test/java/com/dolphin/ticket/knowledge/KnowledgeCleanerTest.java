package com.dolphin.ticket.knowledge;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 清洗回归:HTML 去标签、Markdown 去装饰、PII 脱敏、密钥拦截、质量门禁。 */
class KnowledgeCleanerTest {

    private final KnowledgeCleaner cleaner = new KnowledgeCleaner(new KnowledgeProperties());

    @Test
    void stripsHtmlAndMasksPii() {
        String cleaned = cleaner.clean("""
                <html><body><h1>ECS 重置密码</h1>
                <p>联系 13812345678 或 zhangsan@example.com</p>
                <script>alert(1)</script></body></html>""", "text/html");

        assertThat(cleaned).contains("ECS 重置密码").contains("138****5678")
                .contains("z***@example.com");
        assertThat(cleaned).doesNotContain("<html>").doesNotContain("alert(1)")
                .doesNotContain("13812345678");
    }

    @Test
    void markdownLinkKeepsTextAndDropsUrl() {
        String cleaned = cleaner.clean("[重置密码文档](https://example.com/a) 的完整操作步骤说明,包含控制台入口与生效条件。", "text/markdown");

        assertThat(cleaned).contains("重置密码文档").doesNotContain("https://example.com");
    }

    @Test
    void stripsZeroWidthAndNormalizesNbsp() {
        String cleaned = cleaner.clean(
                "重置\u200B密码\u00A0流程说明,内容足够长以通过最小长度门禁。", "text/plain");

        assertThat(cleaned).doesNotContain("\u200B").doesNotContain("\u00A0");
        assertThat(cleaned).contains("重置密码").contains("流程说明");
    }

    @Test
    void secretPatternIsRejected() {
        assertThatThrownBy(() -> cleaner.clean("配置如下 api_key=abcdefghijklmnop123456 请勿外传", "text/plain"))
                .isInstanceOf(KnowledgePipelineException.class)
                .hasMessageContaining("密钥");
    }

    @Test
    void tooShortContentIsRejected() {
        assertThatThrownBy(() -> cleaner.clean("短", "text/plain"))
                .isInstanceOf(KnowledgePipelineException.class)
                .hasMessageContaining("过短");
    }
}
