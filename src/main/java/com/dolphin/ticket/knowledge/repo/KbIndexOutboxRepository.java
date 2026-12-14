package com.dolphin.ticket.knowledge.repo;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

/** 索引 outbox 仓库:条件更新抢占,供单实例/多实例安全消费。 */
public interface KbIndexOutboxRepository extends JpaRepository<KbIndexOutboxEntity, Long> {

    List<KbIndexOutboxEntity> findTop50ByStatusOrderByIdAsc(String status);

    /** 管理接口按状态回查(最多 100 条,避免一次拉全表) */
    List<KbIndexOutboxEntity> findTop100ByStatusOrderByIdAsc(String status);

    long countByStatus(String status);

    /** 手工重放:仅 FAILED 可回到 PENDING,同时清零失败计数,重放后仍按 max-attempts 计 */
    @Modifying
    @Query("update KbIndexOutboxEntity e set e.status = 'PENDING', e.attempts = 0, "
            + "e.lastError = null, e.updatedAt = :now where e.id = :id and e.status = 'FAILED'")
    int requeueFailed(@Param("id") Long id, @Param("now") Instant now);

    /** 仅当仍处于期望状态时更新,返回 1 表示抢占成功 */
    @Modifying
    @Query("update KbIndexOutboxEntity e set e.status = :target, e.updatedAt = :now "
            + "where e.id = :id and e.status = :expected")
    int markStatus(@Param("id") Long id,
                   @Param("expected") String expected,
                   @Param("target") String target,
                   @Param("now") Instant now);

    /** 记录一次消费结果(重试或终态) */
    @Modifying
    @Query("update KbIndexOutboxEntity e set e.status = :status, e.attempts = :attempts, "
            + "e.lastError = :error, e.updatedAt = :now where e.id = :id")
    int finish(@Param("id") Long id,
               @Param("status") String status,
               @Param("attempts") int attempts,
               @Param("error") String error,
               @Param("now") Instant now);

    /** 回收长时间停留在 PROCESSING 的行(进程崩溃/线程丢失) */
    @Modifying
    @Query("update KbIndexOutboxEntity e set e.status = 'PENDING', e.updatedAt = :now "
            + "where e.status = 'PROCESSING' and e.updatedAt < :cutoff")
    int resetStale(@Param("cutoff") Instant cutoff, @Param("now") Instant now);
}
