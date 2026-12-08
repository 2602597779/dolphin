package com.dolphin.ticket.knowledge;

import com.dolphin.ticket.knowledge.repo.KbArticleEntity;
import com.dolphin.ticket.knowledge.repo.KbArticleRepository;
import com.dolphin.ticket.knowledge.repo.KbFeedbackRepository;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/** 知识库运营统计:文章状态分布、反馈有用率、低有用率待复核列表。 */
@Service
public class KnowledgeStatsService {

    private static final double LOW_HELPFUL_THRESHOLD = 60.0;
    private static final long MIN_SAMPLES = 3;

    private final KbArticleRepository articleRepository;
    private final KbFeedbackRepository feedbackRepository;

    public KnowledgeStatsService(KbArticleRepository articleRepository,
                                 KbFeedbackRepository feedbackRepository) {
        this.articleRepository = articleRepository;
        this.feedbackRepository = feedbackRepository;
    }

    public record LowHelpfulArticle(String articleId, String title, long samples, double helpfulRatePct) {
    }

    public record Stats(long draft, long pendingReview, long published, long archived,
                        long feedbackSamples, long helpful, double helpfulRatePct,
                        List<LowHelpfulArticle> lowHelpful) {
    }

    public Stats stats() {
        long draft = articleRepository.countByStatus(KbArticleEntity.STATUS_DRAFT);
        long pending = articleRepository.countByStatus(KbArticleEntity.STATUS_PENDING_REVIEW);
        long published = articleRepository.countByStatus(KbArticleEntity.STATUS_PUBLISHED);
        long archived = articleRepository.countByStatus(KbArticleEntity.STATUS_ARCHIVED);

        List<KbArticleEntity> publishedArticles = articleRepository
                .findByStatusOrderByUpdatedAtDesc(KbArticleEntity.STATUS_PUBLISHED);
        long samples = 0;
        long helpful = 0;
        List<LowHelpfulArticle> low = new ArrayList<>();
        for (KbArticleEntity article : publishedArticles) {
            long articleSamples = feedbackRepository.countByArticleId(article.getId());
            long articleHelpful = feedbackRepository.countByArticleIdAndHelpfulTrue(article.getId());
            samples += articleSamples;
            helpful += articleHelpful;
            if (articleSamples >= MIN_SAMPLES) {
                double rate = round1(articleHelpful * 100.0 / articleSamples);
                if (rate < LOW_HELPFUL_THRESHOLD) {
                    low.add(new LowHelpfulArticle(article.getId(), article.getTitle(),
                            articleSamples, rate));
                }
            }
        }
        return new Stats(draft, pending, published, archived, samples, helpful,
                samples == 0 ? 0.0 : round1(helpful * 100.0 / samples), low);
    }

    private static double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }
}
