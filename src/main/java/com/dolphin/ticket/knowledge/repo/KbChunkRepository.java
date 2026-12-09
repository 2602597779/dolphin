package com.dolphin.ticket.knowledge.repo;

import org.springframework.data.domain.Pageable;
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

    /**
     * 关键词召回:对 chunk 文本做大小写不敏感的包含匹配。
     *
     * <p>只做粗召回,是否可对外由上层按 publishedVersion + ACL 裁决;
     * 草稿/旧版本 chunk 也会被扫到,不能在这里直接返回给调用方。
     *
     * <p>chunk_text 是 CLOB,Hibernate 的 {@code lower()} 不接受 CLOB 参数,
     * 因此用 native SQL 先 CAST 成 VARCHAR 再比较;H2 与 PostgreSQL 均支持。
     */
    @Query(value = "select * from kb_chunk "
            + "where lower(cast(chunk_text as varchar)) like ?1 escape '\\' "
            + "order by article_id asc, chunk_index asc",
            nativeQuery = true)
    List<KbChunkEntity> searchByTerm(String pattern, Pageable pageable);
}
