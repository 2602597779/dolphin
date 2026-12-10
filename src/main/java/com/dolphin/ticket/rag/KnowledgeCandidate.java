package com.dolphin.ticket.rag;

/**
 * 检索候选:融合后、过滤前的 chunk 视图。
 *
 * <p>同时保留向量分、关键词分与 RRF 融合分,便于 rerank/质量闸门
 * 按不同口径判断,也便于调试时解释「为什么这条被召回」。
 */
public record KnowledgeCandidate(String chunkId, String articleId, int version, String title,
                                 String headingPath, String text,
                                 double vectorScore, double keywordScore, double fusedScore,
                                 double rerankScore) {

    /** 未经过 rerank 的候选(rerankScore=0) */
    public KnowledgeCandidate(String chunkId, String articleId, int version, String title,
                              String headingPath, String text,
                              double vectorScore, double keywordScore, double fusedScore) {
        this(chunkId, articleId, version, title, headingPath, text,
                vectorScore, keywordScore, fusedScore, 0.0);
    }
}
