package com.dolphin.ticket.rag;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 引用后处理:把召回片段编号后交给模型,并在答案末尾追加参考文档。
 *
 * <p>编号按文章去重(同一文章多个 chunk 只占一个编号),与
 * {@link TicketRetriever} 的 article 级去重保持一致。模型输出里是否
 * 带 {@code [n]} 不影响参考文档章节的生成,避免依赖模型自觉。
 */
public final class CitationPostProcessor {

    private static final Pattern EXISTING_REFERENCE_SECTION =
            Pattern.compile("(?m)^###\\s*(参考文档|References)\\s*$");

    private CitationPostProcessor() {
    }

    /** 拼给模型的单条上下文:编号 + 标题/标题路径 + 片段 */
    public static String formatForPrompt(int index, TicketRetriever.KnowledgeHit hit) {
        String heading = hit.headingPath() == null || hit.headingPath().isBlank()
                ? "" : " / " + hit.headingPath();
        return "[" + index + "] " + hit.title() + heading + "\n" + hit.snippet();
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
            sb.append("（").append(hit.articleId()).append("）\n");
        }
        return sb.toString();
    }
}
