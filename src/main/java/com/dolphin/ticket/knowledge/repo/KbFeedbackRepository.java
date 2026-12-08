package com.dolphin.ticket.knowledge.repo;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** 知识反馈仓库(表 kb_feedback) */
public interface KbFeedbackRepository extends JpaRepository<KbFeedbackEntity, Long> {

    List<KbFeedbackEntity> findByArticleIdOrderByCreatedAtDesc(String articleId);

    long countByArticleId(String articleId);

    long countByArticleIdAndHelpfulTrue(String articleId);
}
