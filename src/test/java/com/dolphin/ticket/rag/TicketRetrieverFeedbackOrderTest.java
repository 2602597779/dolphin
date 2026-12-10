package com.dolphin.ticket.rag;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 反馈因子参与最终排序:高有用率文章可小幅上浮,无因子时保持原顺序。 */
class TicketRetrieverFeedbackOrderTest {

    @Test
    void higherFeedbackFactorReordersCloseCandidates() {
        KnowledgeCandidate first = candidate("chunk-a", "kb-a", 0.70, 0.0);
        KnowledgeCandidate second = candidate("chunk-b", "kb-b", 0.68, 0.0);
        KnowledgeCandidate third = candidate("chunk-c", "kb-c", 0.50, 0.0);

        List<KnowledgeCandidate> ordered = TicketRetriever.orderByFeedback(
                List.of(first, second, third),
                Map.of("kb-b", 1.2, "kb-a", 0.8));

        assertThat(ordered).extracting(KnowledgeCandidate::chunkId)
                .containsExactly("chunk-b", "chunk-a", "chunk-c");
    }

    @Test
    void rerankScoreIsUsedAsBaseScore() {
        KnowledgeCandidate rrfHighRerankLow = candidate("chunk-a", "kb-a", 0.9, 0.3);
        KnowledgeCandidate rrfLowRerankHigh = candidate("chunk-b", "kb-b", 0.1, 0.9);

        List<KnowledgeCandidate> ordered = TicketRetriever.orderByFeedback(
                List.of(rrfHighRerankLow, rrfLowRerankHigh), Map.of("kb-a", 1.0, "kb-b", 1.0));

        assertThat(ordered).extracting(KnowledgeCandidate::chunkId)
                .containsExactly("chunk-b", "chunk-a");
    }

    @Test
    void noFactorsKeepsOriginalOrder() {
        KnowledgeCandidate first = candidate("chunk-a", "kb-a", 0.7, 0.0);
        KnowledgeCandidate second = candidate("chunk-b", "kb-b", 0.8, 0.0);

        assertThat(TicketRetriever.orderByFeedback(List.of(first, second), Map.of()))
                .containsExactly(first, second);
    }

    private static KnowledgeCandidate candidate(String chunkId, String articleId,
                                                double fusedScore, double rerankScore) {
        return new KnowledgeCandidate(chunkId, articleId, 1, "标题", "", "片段",
                0.5, 0.4, fusedScore, rerankScore);
    }
}
