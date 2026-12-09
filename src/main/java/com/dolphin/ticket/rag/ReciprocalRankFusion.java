package com.dolphin.ticket.rag;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reciprocal Rank Fusion(RRF):把多路召回结果按排名融合成一个分数。
 *
 * <p>公式:{@code score(d) = Σ 1 / (k + rank_i(d))},rank 从 1 开始。
 * 只看排名不看原始分数量纲,因此向量相似度与关键词命中率可以直接融合。
 * 同一文档在多路都靠前时分数更高;未出现在某一路不扣分。
 */
public final class ReciprocalRankFusion {

    private ReciprocalRankFusion() {
    }

    /** 融合后的条目,id 为 chunkId,score 为 RRF 分数 */
    public record Ranked(String id, double score) {
    }

    /**
     * @param vectorIds  向量召回 id,按相关度降序
     * @param keywordIds 关键词召回 id,按相关度降序
     * @param k          RRF 常数,常用 60
     */
    public static List<Ranked> fuse(List<String> vectorIds, List<String> keywordIds, int k) {
        int safeK = Math.max(1, k);
        Map<String, Double> scores = new LinkedHashMap<>();
        addRanks(scores, vectorIds, safeK);
        addRanks(scores, keywordIds, safeK);
        return scores.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .map(entry -> new Ranked(entry.getKey(), entry.getValue()))
                .toList();
    }

    private static void addRanks(Map<String, Double> scores, List<String> ids, int k) {
        if (ids == null) {
            return;
        }
        for (int i = 0; i < ids.size(); i++) {
            scores.merge(ids.get(i), 1.0 / (k + i + 1), Double::sum);
        }
    }
}
