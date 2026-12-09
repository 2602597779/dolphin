package com.dolphin.ticket.rag;

import java.util.List;

/**
 * 默认重排实现:不做二次排序,只截断到 topN。
 *
 * <p>保留 RRF 融合顺序,保证未接重排模型时行为可预测。
 */
public class NoOpRerankService implements RerankService {

    @Override
    public List<KnowledgeCandidate> rerank(String query, List<KnowledgeCandidate> candidates, int topN) {
        if (candidates == null || candidates.isEmpty() || topN <= 0) {
            return List.of();
        }
        return candidates.stream().limit(topN).toList();
    }
}
