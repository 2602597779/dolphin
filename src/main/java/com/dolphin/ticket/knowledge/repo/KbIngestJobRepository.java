package com.dolphin.ticket.knowledge.repo;

import org.springframework.data.jpa.repository.JpaRepository;

/** 摄取任务仓库(表 kb_ingest_job) */
public interface KbIngestJobRepository extends JpaRepository<KbIngestJobEntity, String> {
}
