package com.dolphin.ticket.knowledge;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/** HTML 正文提取回归:标题/段落/列表/代码块/表格,去导航脚本页脚。 */
class HtmlContentExtractorTest {

    private final HtmlContentExtractor extractor = new HtmlContentExtractor();

    @Test
    void extractsStructuredContentAndTitle() {
        String html = """
                <html><head><title>URL 知识文档</title></head>
                <body>
                  <nav>导航菜单</nav>
                  <article>
                    <h1>ECS 重置密码</h1>
                    <p>进入控制台选择实例。</p>
                    <ul><li>第一步</li><li>第二步</li></ul>
                    <pre>echo hello</pre>
                    <table>
                      <tr><th>参数</th><th>说明</th></tr>
                      <tr><td>port</td><td>端口</td></tr>
                    </table>
                  </article>
                  <script>alert(1)</script>
                  <footer>页脚</footer>
                </body></html>""";

        HtmlContentExtractor.Extracted extracted = extractor.extract(
                html.getBytes(StandardCharsets.UTF_8), "https://example.com/doc");

        assertThat(extracted.title()).isEqualTo("URL 知识文档");
        assertThat(extracted.text())
                .contains("# ECS 重置密码", "进入控制台选择实例。")
                .contains("- 第一步", "- 第二步")
                .contains("```\necho hello\n```")
                .contains("参数 | 说明", "port | 端口");
        assertThat(extracted.text()).doesNotContain("导航菜单", "alert(1)", "页脚");
    }

    @Test
    void fallsBackToBodyTextWhenNoArticleOrMain() {
        String html = "<html><body><div><h2>标题</h2><p>正文内容足够长以通过校验。</p></div></body></html>";

        HtmlContentExtractor.Extracted extracted = extractor.extract(
                html.getBytes(StandardCharsets.UTF_8), "https://example.com/plain");

        assertThat(extracted.text()).contains("## 标题", "正文内容足够长以通过校验。");
    }
}
