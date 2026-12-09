package com.dolphin.ticket.rag;

import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SimpleVectorStore;

import java.util.Set;

/**
 * 暴露内部 ID 集合的 {@link SimpleVectorStore},仅用于索引一致性巡检。
 *
 * <p>不改变任何检索/写入语义,只是把 protected 的 {@code store} 映射为只读 ID 快照。
 */
public class InspectableSimpleVectorStore extends SimpleVectorStore implements VectorStoreInventory {

    public InspectableSimpleVectorStore(EmbeddingModel embeddingModel) {
        super(SimpleVectorStore.builder(embeddingModel));
    }

    @Override
    public Set<String> indexedIds() {
        return Set.copyOf(store.keySet());
    }
}
