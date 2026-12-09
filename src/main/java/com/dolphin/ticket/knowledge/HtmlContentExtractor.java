package com.dolphin.ticket.knowledge;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import java.util.Locale;

/**
 * HTML 正文提取:去导航/脚本/页脚,保留标题、段落、列表、代码块与表格结构。
 *
 * <p>直接 {@code body().text()} 会把整页压成一段,丢失 headingPath 与表格列边界;
 * 这里按块级元素转成近似 Markdown 的纯文本,后续分块器可直接复用。
 */
@Component
public class HtmlContentExtractor {

    private static final List<String> NOISE_TAGS = List.of(
            "script", "style", "noscript", "nav", "footer", "header", "aside",
            "form", "iframe", "svg", "canvas", "template");

    /** 提取结果:页面标题(优先 title,其次首个 h1)+ 正文 */
    public record Extracted(String title, String text) {
    }

    public Extracted extract(byte[] html, String baseUri) {
        Document document;
        try {
            document = Jsoup.parse(new ByteArrayInputStream(html), null, baseUri);
        } catch (IOException e) {
            throw new KnowledgePipelineException("PARSING", "HTML 解析失败: " + e.getMessage());
        }
        String title = firstNonBlank(document.title(), textOfFirst(document, "h1"));
        for (String tag : NOISE_TAGS) {
            document.select(tag).remove();
        }

        Element root = firstPresent(document.select("article"), document.select("main"),
                document.select("[role=main]"), document.select("#content"),
                document.select(".content"));
        if (root == null) {
            root = document.body();
        }
        if (root == null) {
            return new Extracted(title, "");
        }

        StringBuilder text = new StringBuilder();
        for (Element child : root.children()) {
            appendElement(child, text);
        }
        if (text.toString().isBlank()) {
            text.append(root.text());
        }
        String normalized = text.toString()
                .replaceAll("[ \\t\\x0B\\f]+", " ")
                .replaceAll("\\n{3,}", "\n\n")
                .strip();
        return new Extracted(title, normalized);
    }

    private static void appendElement(Element element, StringBuilder text) {
        String tag = element.tagName().toLowerCase(Locale.ROOT);
        switch (tag) {
            case "h1", "h2", "h3", "h4", "h5", "h6" -> {
                int level = Integer.parseInt(tag.substring(1));
                text.append("#".repeat(level)).append(' ')
                        .append(element.text().strip()).append("\n\n");
            }
            case "p" -> text.append(element.text().strip()).append("\n\n");
            case "li" -> text.append("- ").append(element.text().strip()).append('\n');
            case "pre" -> text.append("```\n").append(element.wholeText().strip())
                    .append("\n```\n\n");
            case "blockquote" -> text.append("> ").append(element.text().strip()).append("\n\n");
            case "table" -> appendTable(element, text);
            case "br" -> text.append('\n');
            case "script", "style", "noscript", "nav", "footer", "header", "aside",
                    "form", "iframe", "svg", "canvas", "template" -> {
                // 已在入口移除,这里兜底
            }
            default -> {
                String ownText = element.ownText().strip();
                if (!ownText.isEmpty()) {
                    text.append(ownText).append('\n');
                }
                for (Element child : element.children()) {
                    appendElement(child, text);
                }
            }
        }
    }

    private static void appendTable(Element table, StringBuilder text) {
        for (Element row : table.select("tr")) {
            List<String> cells = row.select("th,td").stream()
                    .map(Element::text)
                    .map(String::strip)
                    .toList();
            if (cells.stream().anyMatch(cell -> !cell.isEmpty())) {
                text.append(String.join(" | ", cells)).append('\n');
            }
        }
        text.append('\n');
    }

    private static String textOfFirst(Document document, String selector) {
        Element element = document.selectFirst(selector);
        return element == null ? null : element.text().strip();
    }

    @SafeVarargs
    private static Element firstPresent(List<Element>... candidates) {
        for (List<Element> candidate : candidates) {
            if (!candidate.isEmpty()) {
                return candidate.get(0);
            }
        }
        return null;
    }

    private static String firstNonBlank(String first, String second) {
        if (first != null && !first.isBlank()) {
            return first.strip();
        }
        return second == null || second.isBlank() ? null : second.strip();
    }
}
