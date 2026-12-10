package com.dolphin.ticket.knowledge.repo;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

/** 知识反馈仓库(表 kb_feedback) */
public interface KbFeedbackRepository extends JpaRepository<KbFeedbackEntity, Long> {

    List<KbFeedbackEntity> findByArticleIdOrderByCreatedAtDesc(String articleId);

    long countByArticleId(String articleId);

    long countByArticleIdAndHelpfulTrue(String articleId);

    /**
     * 批量聚合候选文章的有用率:返回 [articleId, samples, helpful]。
     *
     * <p>只对本次召回的候选文章查询,避免全表扫描;样本不足由上层按阈值忽略。
     */
    @Query("select f.articleId, count(f), "
            + "sum(case when f.helpful = true then 1 else 0 end) "
            + "from KbFeedbackEntity f where f.articleId in :articleIds group by f.articleId")
    List<Object[]> aggregateHelpfulByArticleIds(@Param("articleIds") Collection<String> articleIds);
}
