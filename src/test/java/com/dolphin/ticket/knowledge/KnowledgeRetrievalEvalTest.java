package com.dolphin.ticket.knowledge;

import com.dolphin.ticket.rag.TicketRetriever;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 检索质量回归:20 条「问题 → 期望文章」评测集,计算 recall@3。
 *
 * <p>使用 offline HashEmbedding + 种子知识,重点验证混合召回(RRF)在
 * 产品名/错误码/中文短语上的召回能力;阈值 0.80 是防止检索参数退化,
 * 不是模型效果上限。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:dolphin-kb-eval;DB_CLOSE_DELAY=-1",
        "dolphin.rag.vector-store-path=target/dolphin-kb-eval-vector-store.json",
        "dolphin.knowledge.retrieval.rrf-k=42"
})
@ActiveProfiles("offline")
class KnowledgeRetrievalEvalTest {

    private static final int TOP_K = 3;
    private static final double MIN_RECALL = 0.80;

    @Autowired
    private TicketRetriever retriever;
    @Autowired
    private KnowledgeProperties properties;

    @Test
    void retrievalPropertiesAreBound() {
        assertThat(properties.getRetrieval().getRrfK()).isEqualTo(42);
        assertThat(properties.getRetrieval().isHybridEnabled()).isTrue();
    }

    @Test
    void recallAt3MeetsBaseline() throws Exception {
        List<EvalCase> cases = loadCases();
        assertThat(cases).hasSize(20);

        int hit = 0;
        for (EvalCase evalCase : cases) {
            List<TicketRetriever.KnowledgeHit> hits = retriever.searchGlobal(evalCase.query(), TOP_K);
            boolean matched = hits.stream()
                    .anyMatch(h -> evalCase.expected().equals(h.articleId()));
            if (matched) {
                hit++;
            }
            System.out.printf("[eval] %s -> %s (expected=%s)%n",
                    evalCase.query(),
                    hits.stream().map(TicketRetriever.KnowledgeHit::articleId).toList(),
                    evalCase.expected());
        }

        double recall = hit / (double) cases.size();
        System.out.printf("[eval] recall@%d = %.3f (%d/%d)%n", TOP_K, recall, hit, cases.size());
        assertThat(recall).as("recall@%d", TOP_K).isGreaterThanOrEqualTo(MIN_RECALL);
    }

    private List<EvalCase> loadCases() throws Exception {
        InputStream in = getClass().getResourceAsStream("/knowledge/eval-set.jsonl");
        assertThat(in).as("评测集文件").isNotNull();
        ObjectMapper mapper = new ObjectMapper();
        List<EvalCase> cases = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.isBlank()) {
                    cases.add(mapper.readValue(line, EvalCase.class));
                }
            }
        }
        return cases;
    }

    record EvalCase(String query, String expected) {
    }
}
