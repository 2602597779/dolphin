package com.dolphin.ticket.knowledge.repo;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** 知识文章仓库(表 kb_article) */
public interface KbArticleRepository extends JpaRepository<KbArticleEntity, String> {

    List<KbArticleEntity> findByTenantIdOrderByUpdatedAtDesc(String tenantId);

    List<KbArticleEntity> findByStatusOrderByUpdatedAtDesc(String status);

    List<KbArticleEntity> findByStatusAndTenantIdOrderByUpdatedAtDesc(String status, String tenantId);

    long countByStatus(String status);
}
