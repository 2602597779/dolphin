package com.dolphin.ticket.knowledge.repo;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

/** 受限知识 ACL 仓库(表 kb_acl_entry) */
public interface KbAclEntryRepository extends JpaRepository<KbAclEntryEntity, Long> {

    List<KbAclEntryEntity> findByArticleId(String articleId);

    List<KbAclEntryEntity> findByArticleIdIn(java.util.Collection<String> articleIds);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from KbAclEntryEntity a where a.articleId = :articleId")
    int deleteByArticleId(@Param("articleId") String articleId);
}
