package com.dolphin.ticket.rag;

import com.dolphin.ticket.knowledge.KnowledgeProperties;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 知识质量闸门:判断召回结果是否足以支撑回答。
 *
 * <p>置信度取最高相关度(向量相似度与关键词命中率的较大值),
 * 再按命中条数做小幅加成;低于阈值时调用方应明确告知「资料不足」,
 * 而不是让模型在弱相关片段上自由发挥。
 */
@Component
public class KnowledgeQualityGate {

    private final KnowledgeProperties properties;

    public KnowledgeQualityGate(KnowledgeProperties properties) {
        this.properties = properties;
    }

    /** 质量评估结果 */
    public record Assessment(boolean sufficient, double confidence, String reason) {
    }

    public Assessment assess(List<TicketRetriever.KnowledgeHit> hits) {
        if (hits == null || hits.isEmpty()) {
            return new Assessment(false, 0.0, "无召回");
        }
        double maxScore = hits.stream()
                .mapToDouble(TicketRetriever.KnowledgeHit::score)
                .max()
                .orElse(0.0);
        double confidence = Math.min(1.0, maxScore + 0.03 * (hits.size() - 1));
        confidence = Math.round(confidence * 1000.0) / 1000.0;
        boolean sufficient = confidence >= properties.getRetrieval().getQualityMinConfidence();
        return new Assessment(sufficient, confidence,
                sufficient ? "资料充分" : "资料不足,建议转人工或补充信息");
    }
}
