package com.dolphin.ticket.rag;

import com.dolphin.ticket.knowledge.KnowledgeProperties;
import com.dolphin.ticket.knowledge.repo.KbFeedbackRepository;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 把文章有用率反馈回流到检索排序。
 *
 * <p>只对本次召回的候选文章批量取聚合值,用贝叶斯平滑抑制小样本噪声:
 * {@code smoothed = (helpful + priorWeight*priorRate) / (samples + priorWeight)}。
 * 因子 = {@code 1 + weight * (smoothed - 0.5)},并夹在 [minFactor, maxFactor];
 * 样本数低于 {@code minSamples} 的文章不参与(因子=1),避免一条差评直接沉底。
 *
 * <p>反馈只调整排序,不改变质量闸门的「资料是否足够」判断。
 */
@Component
public class KnowledgeFeedbackRanker {

    private final KbFeedbackRepository feedbackRepository;
    private final KnowledgeProperties properties;

    public KnowledgeFeedbackRanker(KbFeedbackRepository feedbackRepository,
                                   KnowledgeProperties properties) {
        this.feedbackRepository = feedbackRepository;
        this.properties = properties;
    }

    /** articleId -> 排序因子;无反馈/样本不足的文章不在 Map 中(调用方按 1.0 处理) */
    public Map<String, Double> factors(Collection<String> articleIds) {
        KnowledgeProperties.Retrieval config = properties.getRetrieval();
        if (!config.isFeedbackRankingEnabled() || articleIds == null || articleIds.isEmpty()) {
            return Map.of();
        }
        List<Object[]> rows = feedbackRepository.aggregateHelpfulByArticleIds(articleIds);
        if (rows == null || rows.isEmpty()) {
            return Map.of();
        }
        Map<String, Double> factors = new HashMap<>();
        for (Object[] row : rows) {
            String articleId = (String) row[0];
            long samples = ((Number) row[1]).longValue();
            long helpful = row[2] == null ? 0 : ((Number) row[2]).longValue();
            double factor = factor(samples, helpful);
            if (factor != 1.0) {
                factors.put(articleId, factor);
            }
        }
        return factors;
    }

    /** 贝叶斯平滑后的排序因子;package 可见便于单测边界 */
    double factor(long samples, long helpful) {
        KnowledgeProperties.Retrieval config = properties.getRetrieval();
        if (samples < Math.max(1, config.getFeedbackMinSamples())
                || config.getFeedbackWeight() <= 0) {
            return 1.0;
        }
        int priorWeight = Math.max(0, config.getFeedbackPriorWeight());
        double priorRate = config.getFeedbackPriorRate();
        double smoothed = (helpful + priorWeight * priorRate) / (samples + priorWeight);
        double factor = 1.0 + config.getFeedbackWeight() * (smoothed - 0.5);
        double min = Math.min(config.getFeedbackMinFactor(), config.getFeedbackMaxFactor());
        double max = Math.max(config.getFeedbackMinFactor(), config.getFeedbackMaxFactor());
        return Math.max(min, Math.min(max, factor));
    }
}
