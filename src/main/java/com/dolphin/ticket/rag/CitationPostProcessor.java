package com.dolphin.ticket.rag;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 引用后处理:把召回片段编号后交给模型,并把模型输出的引用标签渲染成可读格式。
 *
 * <p>模型约定输出 {@code <cite:doc_N>}(N 为资料编号);这里替换为
 * {@code <sup>[n]</sup>},编号按文章去重。最终帧在答案末尾追加「参考文档」,
 * 只列实际被引用的文章;模型未输出 cite 标签时退回「列出全部召回文章」的旧行为。
 *
 * <p>流式场景可传 {@code finalFrame=false},此时会截断末尾不完整的 {@code <cite:}
 * 片段,避免前端渲染出半个标签。
 */
public final class CitationPostProcessor {

    private static final Pattern EXISTING_REFERENCE_SECTION =
            Pattern.compile("(?m)^###\\s*(参考文档|References)\\s*$");

    /** 兼容模型在标签内插入空格:<cite:doc_1> / < cit e : doc_ 1 > */
    private static final Pattern CITE_DOC_PATTERN =
            Pattern.compile("<\\s*c\\s*i\\s*t\\s*e\\s*:\\s*doc_\\s*(\\d+)\\s*>");

    /** 末尾不完整的 cite 片段 */
    private static final Pattern INCOMPLETE_CITE_TAIL =
            Pattern.compile("<\\s*c\\s*i\\s*t\\s*e[^>]*$");

    private CitationPostProcessor() {
    }

    /** 拼给模型的单条上下文:编号 + 标题/标题路径 + 片段 */
    public static String formatForPrompt(int index, TicketRetriever.KnowledgeHit hit) {
        String heading = hit.headingPath() == null || hit.headingPath().isBlank()
                ? "" : " / " + hit.headingPath();
        String locator = hit.chunkIndex() < 0 ? "" : "（片段 " + hit.chunkIndex() + "）";
        return "[" + index + "] " + hit.title() + heading + locator + "\n" + hit.snippet();
    }

    /** 提示词里的引用格式约定 */
    public static String citationInstruction() {
        return "引用资料时在句末输出 <cite:doc_N>,N 为资料编号。";
    }

    /**
     * 渲染引用标签并(最终帧)追加参考文档。
     *
     * @param answer     模型输出
     * @param hits       召回命中(已按文章去重)
     * @param finalFrame 是否最终帧;false 时截断末尾残缺cite标签
     */
    public static String process(String answer, List<TicketRetriever.KnowledgeHit> hits,
                                 boolean finalFrame) {
        if (answer == null || answer.isBlank()) {
            return answer;
        }
        List<TicketRetriever.KnowledgeHit> safeHits = hits == null ? List.of() : hits;
        Set<String> cited = new LinkedHashSet<>();
        String rendered = replaceDocCites(answer, safeHits, cited);
        if (!finalFrame) {
            return truncateIncompleteCiteTail(rendered);
        }
        if (cited.isEmpty()) {
            return appendReferences(rendered, safeHits);
        }
        List<TicketRetriever.KnowledgeHit> citedHits = new ArrayList<>();
        for (TicketRetriever.KnowledgeHit hit : safeHits) {
            if (cited.contains(hit.articleId())) {
                citedHits.add(hit);
            }
        }
        return appendReferences(rendered, citedHits);
    }

    /** 在答案末尾追加「参考文档」章节;已有该章节时不重复追加 */
    public static String appendReferences(String answer, List<TicketRetriever.KnowledgeHit> hits) {
        if (answer == null || answer.isBlank() || hits == null || hits.isEmpty()) {
            return answer;
        }
        if (EXISTING_REFERENCE_SECTION.matcher(answer).find()) {
            return answer;
        }
        StringBuilder sb = new StringBuilder(answer);
        if (!answer.endsWith("\n")) {
            sb.append("\n");
        }
        sb.append("\n### 参考文档\n");
        int index = 1;
        for (TicketRetriever.KnowledgeHit hit : hits) {
            sb.append(index++).append(". ").append(hit.title());
            if (hit.headingPath() != null && !hit.headingPath().isBlank()) {
                sb.append(" / ").append(hit.headingPath());
            }
            sb.append("（").append(hit.articleId());
            if (hit.chunkIndex() >= 0) {
                sb.append("#chunk-").append(hit.chunkIndex());
            }
            sb.append("）\n");
        }
        return sb.toString();
    }

    private static String replaceDocCites(String answer, List<TicketRetriever.KnowledgeHit> hits,
                                          Set<String> cited) {
        if (!answer.contains("cit") || !answer.contains("doc_")) {
            return answer;
        }
        Matcher matcher = CITE_DOC_PATTERN.matcher(answer);
        StringBuffer sb = new StringBuffer();
        while (matcher.find()) {
            int number = parseIndex(matcher.group(1));
            TicketRetriever.KnowledgeHit hit = number >= 1 && number <= hits.size()
                    ? hits.get(number - 1) : null;
            String replacement;
            if (hit == null) {
                replacement = "";
            } else {
                cited.add(hit.articleId());
                replacement = "<sup>[" + number + "]</sup>";
            }
            matcher.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    /** 截断末尾不完整的 {@code <cite:} 片段(流式非最终帧) */
    static String truncateIncompleteCiteTail(String content) {
        if (content == null || !content.contains("cit")) {
            return content;
        }
        Matcher matcher = INCOMPLETE_CITE_TAIL.matcher(content);
        return matcher.find() ? content.substring(0, matcher.start()) : content;
    }

    private static int parseIndex(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
