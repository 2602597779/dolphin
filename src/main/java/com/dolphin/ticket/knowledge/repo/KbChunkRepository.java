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

    /** 已写入向量库的 chunk 台账(一致性巡检用) */
    List<KbChunkEntity> findByIndexedAtIsNotNull();

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from KbChunkEntity c where c.articleId = :articleId and c.version = :version")
    int deleteByArticleIdAndVersion(@Param("articleId") String articleId, @Param("version") int version);

    /**
     * 关键词召回:只扫「已发布文章的当前发布版本」,大小写不敏感包含匹配。
     *
     * <p>状态/版本条件下推到 SQL,避免草稿与历史版本 chunk 进入候选集——
     * 既减少扫描量,也避免上层过滤前把无关内容算进 RRF 排名。
     * 租户与 ACL 仍是行级规则,由 {@code TicketRetriever} 统一裁决。
     *
     * <p>chunk_text 是 CLOB,Hibernate 的 {@code lower()} 不接受 CLOB 参数,
     * 因此用 native SQL 先 CAST 成 VARCHAR 再比较;H2 与 PostgreSQL 均支持。
     */
    @Query(value = "select c.* from kb_chunk c "
            + "join kb_article a on a.id = c.article_id "
            + "where a.status = 'PUBLISHED' and a.published_version is not null "
            + "and c.version = a.published_version "
            + "and lower(cast(c.chunk_text as varchar)) like ?1 escape '\\' "
            + "order by c.article_id asc, c.chunk_index asc",
            nativeQuery = true)
    List<KbChunkEntity> searchByTerm(String pattern, Pageable pageable);

    /**
     * 关键词召回(租户前置过滤):GLOBAL 或本租户;全局受限文档(tenant_id 为空)
     * 也保留在候选集,由 ACL 行级裁决。
     */
    @Query(value = "select c.* from kb_chunk c "
            + "join kb_article a on a.id = c.article_id "
            + "where a.status = 'PUBLISHED' and a.published_version is not null "
            + "and c.version = a.published_version "
            + "and (a.visibility = 'GLOBAL' or a.tenant_id = ?2 "
            + "or (a.visibility = 'RESTRICTED' and a.tenant_id is null)) "
            + "and lower(cast(c.chunk_text as varchar)) like ?1 escape '\\' "
            + "order by c.article_id asc, c.chunk_index asc",
            nativeQuery = true)
    List<KbChunkEntity> searchByTermForTenant(String pattern, String tenantId, Pageable pageable);

    /** 关键词召回(全局视角):仅 GLOBAL 文档 */
    @Query(value = "select c.* from kb_chunk c "
            + "join kb_article a on a.id = c.article_id "
            + "where a.status = 'PUBLISHED' and a.published_version is not null "
            + "and c.version = a.published_version and a.visibility = 'GLOBAL' "
            + "and lower(cast(c.chunk_text as varchar)) like ?1 escape '\\' "
            + "order by c.article_id asc, c.chunk_index asc",
            nativeQuery = true)
    List<KbChunkEntity> searchByTermGlobal(String pattern, Pageable pageable);
}
