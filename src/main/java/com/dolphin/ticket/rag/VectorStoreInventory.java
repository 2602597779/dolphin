package com.dolphin.ticket.rag;

import java.util.Set;

/**
 * 向量库可枚举能力:索引一致性巡检需要知道向量库里实际有哪些 ID。
 *
 * <p>Spring AI 的 {@code VectorStore} 接口只提供增删查,不暴露全量枚举;
 * SimpleVectorStore 实现通过 {@link InspectableSimpleVectorStore} 暴露。
 * 迁移 pgvector/Qdrant 时由对应适配器实现本接口(或提供等价的 ID 列举查询)。
 */
public interface VectorStoreInventory {

    /** 当前向量库中的全部文档 ID(只读快照) */
    Set<String> indexedIds();
}
