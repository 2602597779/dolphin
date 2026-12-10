package com.dolphin.ticket.rag;

import com.dolphin.ticket.knowledge.KnowledgeProperties;
import com.dolphin.ticket.knowledge.repo.KbFeedbackRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 反馈回流排序回归:贝叶斯平滑、样本门禁、因子上下限与批量映射。 */
class KnowledgeFeedbackRankerTest {

    private final KbFeedbackRepository repository = mock(KbFeedbackRepository.class);
    private final KnowledgeProperties properties = new KnowledgeProperties();
    private final KnowledgeFeedbackRanker ranker =
            new KnowledgeFeedbackRanker(repository, properties);

    @Test
    void belowMinSamplesDoesNotAffectRanking() {
        assertThat(ranker.factor(2, 0)).isEqualTo(1.0);
        assertThat(ranker.factor(2, 2)).isEqualTo(1.0);
    }

    @Test
    void highHelpfulRateBoostsAndLowRatePenalizes() {
        assertThat(ranker.factor(10, 9)).isGreaterThan(1.0);
        assertThat(ranker.factor(10, 1)).isLessThan(1.0);
    }

    @Test
    void factorIsClampedToConfiguredBounds() {
        KnowledgeProperties tight = new KnowledgeProperties();
        tight.getRetrieval().setFeedbackMinFactor(0.95);
        tight.getRetrieval().setFeedbackMaxFactor(1.05);
        KnowledgeFeedbackRanker clamped = new KnowledgeFeedbackRanker(repository, tight);

        assertThat(clamped.factor(100, 0)).isEqualTo(0.95);
        assertThat(clamped.factor(100, 100)).isEqualTo(1.05);
    }

    @Test
    void disabledRankingReturnsEmptyFactors() {
        properties.getRetrieval().setFeedbackRankingEnabled(false);

        assertThat(ranker.factors(Set.of("kb-1"))).isEmpty();
    }

    @Test
    void factorsAreMappedFromAggregatesAndNeutralOnesSkipped() {
        when(repository.aggregateHelpfulByArticleIds(Set.of("kb-good", "kb-bad", "kb-new")))
                .thenReturn(List.of(
                        new Object[]{"kb-good", 10L, 9L},
                        new Object[]{"kb-bad", 10L, 1L},
                        new Object[]{"kb-new", 1L, 1L}));

        Map<String, Double> factors = ranker.factors(Set.of("kb-good", "kb-bad", "kb-new"));

        assertThat(factors.get("kb-good")).isGreaterThan(1.0);
        assertThat(factors.get("kb-bad")).isLessThan(1.0);
        assertThat(factors).doesNotContainKey("kb-new");
    }
}
