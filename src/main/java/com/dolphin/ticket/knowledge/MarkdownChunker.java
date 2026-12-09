package com.dolphin.ticket.knowledge;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 标题感知分块器:优先按 Markdown 标题层级切段,超长段落再按段落/句子/窗口切分。
 *
 * <p>为什么不用纯固定窗口:知识文档的语义边界通常就是标题与段落;
 * 标题感知能让每个 chunk 带 {@code headingPath},检索命中后引用可读、可回溯。
 * 字符数按中英文混合估算 token(约 2 字符/token),仅用于容量控制,不作为计费口径。
 */
@Component
public class MarkdownChunker {

    private static final Pattern HEADING = Pattern.compile("^(#{1,6})\\s+(.+?)\\s*$");
    private static final Pattern SENTENCE_END = Pattern.compile("[。！？.!?\\n]");

    private final KnowledgeProperties properties;

    public MarkdownChunker(KnowledgeProperties properties) {
        this.properties = properties;
    }

    /** 分块结果:正文 + 标题路径 + 估算 token 数 */
    public record Chunk(String text, String headingPath, int tokenCount) {
    }

    public List<Chunk> chunk(String text) {
        List<Chunk> chunks = new ArrayList<>();
        List<Heading> stack = new ArrayList<>();
        StringBuilder buffer = new StringBuilder();
        String currentPath = "";
        boolean inFence = false;

        for (String line : text.split("\n", -1)) {
            String trimmed = line.stripLeading();
            // 代码块里的 "# 注释" 不是 Markdown 标题,不能改变 headingPath
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                inFence = !inFence;
                buffer.append(line).append('\n');
                continue;
            }
            if (!inFence) {
                Matcher matcher = HEADING.matcher(line);
                if (matcher.matches()) {
                    flush(buffer, currentPath, chunks);
                    int level = matcher.group(1).length();
                    while (!stack.isEmpty() && stack.get(stack.size() - 1).level() >= level) {
                        stack.remove(stack.size() - 1);
                    }
                    stack.add(new Heading(level, matcher.group(2).trim()));
                    currentPath = stack.stream().map(Heading::title)
                            .reduce((a, b) -> a + " > " + b).orElse("");
                    continue;
                }
            }
            buffer.append(line).append('\n');
        }
        flush(buffer, currentPath, chunks);

        if (chunks.size() > properties.getMaxChunks()) {
            throw new KnowledgePipelineException("CHUNKING",
                    "分块数超过上限 " + properties.getMaxChunks() + ",请拆分文档后重试");
        }
        return chunks;
    }

    private void flush(StringBuilder buffer, String headingPath, List<Chunk> chunks) {
        String section = buffer.toString().strip();
        buffer.setLength(0);
        if (section.isEmpty()) {
            return;
        }
        splitSection(section, headingPath, chunks);
    }

    private void splitSection(String section, String headingPath, List<Chunk> chunks) {
        int max = Math.max(200, properties.getChunkMaxChars());
        if (section.length() <= max) {
            addChunk(section, headingPath, chunks);
            return;
        }
        StringBuilder current = new StringBuilder();
        for (String paragraph : section.split("\\n\\s*\\n")) {
            String p = paragraph.strip();
            if (p.isEmpty()) {
                continue;
            }
            if (p.length() > max) {
                flushCurrent(current, headingPath, chunks);
                splitLongParagraph(p, headingPath, chunks);
                continue;
            }
            if (current.length() > 0 && current.length() + p.length() + 2 > max) {
                flushCurrent(current, headingPath, chunks);
            }
            if (current.length() > 0) {
                current.append("\n\n");
            }
            current.append(p);
        }
        flushCurrent(current, headingPath, chunks);
    }

    private void splitLongParagraph(String paragraph, String headingPath, List<Chunk> chunks) {
        int max = Math.max(200, properties.getChunkMaxChars());
        int overlap = Math.max(0, Math.min(properties.getChunkOverlapChars(), max / 2));
        int start = 0;
        while (start < paragraph.length()) {
            int end = Math.min(paragraph.length(), start + max);
            if (end < paragraph.length()) {
                int boundary = lastSentenceBoundary(paragraph, start + max / 2, end);
                if (boundary > start) {
                    end = boundary;
                }
            }
            addChunk(paragraph.substring(start, end).strip(), headingPath, chunks);
            if (end >= paragraph.length()) {
                break;
            }
            start = Math.max(start + 1, end - overlap);
        }
    }

    private static int lastSentenceBoundary(String text, int from, int to) {
        int index = -1;
        Matcher matcher = SENTENCE_END.matcher(text);
        matcher.region(from, to);
        while (matcher.find()) {
            index = matcher.end();
        }
        return index;
    }

    private void flushCurrent(StringBuilder current, String headingPath, List<Chunk> chunks) {
        String value = current.toString().strip();
        current.setLength(0);
        if (!value.isEmpty()) {
            addChunk(value, headingPath, chunks);
        }
    }

    private void addChunk(String text, String headingPath, List<Chunk> chunks) {
        String value = text.strip();
        if (value.isEmpty()) {
            return;
        }
        int min = Math.max(1, properties.getChunkMinChars());
        // 只在同一标题路径内合并短片段;跨标题合并会丢失 headingPath,破坏引用可读性
        if (value.length() < min && !chunks.isEmpty()) {
            Chunk previous = chunks.get(chunks.size() - 1);
            if (java.util.Objects.equals(previous.headingPath(), headingPath)) {
                chunks.remove(chunks.size() - 1);
                String merged = previous.text() + "\n\n" + value;
                chunks.add(new Chunk(merged, previous.headingPath(), estimateTokens(merged)));
                return;
            }
        }
        chunks.add(new Chunk(value, headingPath, estimateTokens(value)));
    }

    private static int estimateTokens(String text) {
        return Math.max(1, (int) Math.ceil(text.length() / 2.0));
    }

    private record Heading(int level, String title) {
    }
}
