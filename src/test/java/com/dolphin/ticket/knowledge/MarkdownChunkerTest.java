package com.dolphin.ticket.knowledge;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 分块回归:标题路径、超长段落切分、chunk 上限。 */
class MarkdownChunkerTest {

    @Test
    void headingAwareChunksCarryHeadingPath() {
        KnowledgeProperties properties = new KnowledgeProperties();
        MarkdownChunker chunker = new MarkdownChunker(properties);
        String text = """
                # ECS
                ECS 实例的重置密码流程说明,需要先登录控制台并选择目标实例。
                ## 密码
                重置密码后需要重启实例才能生效,云助手正常时可免重启。
                ## 密钥
                密钥对登录需要妥善保管私钥文件,丢失后只能重置。""";

        List<MarkdownChunker.Chunk> chunks = chunker.chunk(text);

        assertThat(chunks).isNotEmpty();
        assertThat(chunks).anyMatch(c -> c.headingPath().contains("ECS > 密码"));
        assertThat(chunks).anyMatch(c -> c.headingPath().contains("ECS > 密钥"));
        assertThat(chunks).allMatch(c -> !c.text().isBlank() && c.tokenCount() > 0);
    }

    @Test
    void longParagraphIsSplitIntoMultipleChunks() {
        KnowledgeProperties properties = new KnowledgeProperties();
        properties.setChunkMaxChars(300);
        properties.setChunkOverlapChars(30);
        MarkdownChunker chunker = new MarkdownChunker(properties);
        String text = ("这是一段用于验证超长段落切分的中文说明。" + "内容需要足够长才能触发切分。").repeat(30);

        List<MarkdownChunker.Chunk> chunks = chunker.chunk(text);

        assertThat(chunks.size()).isGreaterThan(1);
        assertThat(chunks).allMatch(c -> c.text().length() <= 300);
    }

    @Test
    void headingInsideCodeFenceIsNotTreatedAsHeading() {
        KnowledgeProperties properties = new KnowledgeProperties();
        MarkdownChunker chunker = new MarkdownChunker(properties);
        String text = """
                # 顶层
                说明文字足够长,用于形成正文 chunk。
                ```bash
                # 这是注释不是标题
                echo hello
                ```
                结尾说明文字。""";

        List<MarkdownChunker.Chunk> chunks = chunker.chunk(text);

        assertThat(chunks).allMatch(c -> !c.headingPath().contains("这是注释不是标题"));
        assertThat(chunks).anyMatch(c -> c.text().contains("# 这是注释不是标题"));
    }

    @Test
    void exceedingMaxChunksIsRejected() {
        KnowledgeProperties properties = new KnowledgeProperties();
        properties.setMaxChunks(1);
        properties.setChunkMaxChars(200);
        MarkdownChunker chunker = new MarkdownChunker(properties);
        String text = "# A\n" + "内容一".repeat(100) + "\n# B\n" + "内容二".repeat(100);

        assertThatThrownBy(() -> chunker.chunk(text))
                .isInstanceOf(KnowledgePipelineException.class)
                .hasMessageContaining("分块数超过上限");
    }
}
