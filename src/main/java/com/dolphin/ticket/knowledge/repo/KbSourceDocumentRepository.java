package com.dolphin.ticket.knowledge.repo;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/** 知识来源原文仓库(表 kb_source_document) */
public interface KbSourceDocumentRepository extends JpaRepository<KbSourceDocumentEntity, String> {

    Optional<KbSourceDocumentEntity> findByContentKey(String contentKey);
}
