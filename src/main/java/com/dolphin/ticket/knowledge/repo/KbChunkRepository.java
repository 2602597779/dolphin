package com.dolphin.ticket.knowledge.repo;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

/** 知识 chunk 台账仓库(表 kb_chunk) */
public interface KbChunkRepository extends JpaRepository<KbChunkEntity, Long> {

    List<KbChunkEntity> findByArticleIdAndVersionOrderByChunkIndexAsc(String articleId, int version);

    List<KbChunkEntity> findByArticleId(String articleId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from KbChunkEntity c where c.articleId = :articleId and c.version = :version")
    int deleteByArticleIdAndVersion(@Param("articleId") String articleId, @Param("version") int version);
}
