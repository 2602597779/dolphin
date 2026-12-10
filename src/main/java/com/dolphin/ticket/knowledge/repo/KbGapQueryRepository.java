package com.dolphin.ticket.knowledge.repo;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

/** 知识缺口仓库(表 kb_gap_query) */
public interface KbGapQueryRepository extends JpaRepository<KbGapQueryEntity, Long> {

    List<KbGapQueryEntity> findByCreatedAtAfterOrderByCreatedAtDesc(Instant since);

    /** 按 query 聚合:出现次数、平均最高分、最近出现时间、涉及租户数 */
    @Query(value = "select query_text, count(*) as occurrences, avg(top_score), "
            + "max(created_at), count(distinct tenant_id) from kb_gap_query "
            + "where created_at >= ?1 group by query_text order by occurrences desc",
            nativeQuery = true)
    List<Object[]> aggregateSince(Instant since, Pageable pageable);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from KbGapQueryEntity g where g.createdAt < :before")
    int deleteByCreatedAtBefore(@Param("before") Instant before);
}
