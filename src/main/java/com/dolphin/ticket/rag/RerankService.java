package com.dolphin.ticket.rag;

import java.util.List;

/**
 * 重排抽象:对融合后的候选做二次排序。
 *
 * <p>默认实现为 no-op(保持 RRF 顺序),不引入外部依赖;
 * 接入百炼/本地 cross-encoder 时新增实现并注册为 Bean 即可,
 * {@link TicketRetriever} 无需改动。
 */
public interface RerankService {

    /**
     * @param query      用户问题
     * @param candidates 融合后的候选,按 RRF 分数降序
     * @param topN       最多返回条数
     * @return 重排后的候选
     */
    List<KnowledgeCandidate> rerank(String query, List<KnowledgeCandidate> candidates, int topN);
}
