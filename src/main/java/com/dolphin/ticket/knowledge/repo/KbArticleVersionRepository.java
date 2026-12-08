package com.dolphin.ticket.knowledge.repo;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/** 文章版本仓库(表 kb_article_version) */
public interface KbArticleVersionRepository extends JpaRepository<KbArticleVersionEntity, Long> {

    List<KbArticleVersionEntity> findByArticleIdOrderByVersionDesc(String articleId);

    Optional<KbArticleVersionEntity> findByArticleIdAndVersion(String articleId, int version);
}
