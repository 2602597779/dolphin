package com.dolphin.ticket.infra.audit;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

/** 审计留痕仓库(表 audit_log) */
public interface AuditLogRepository extends JpaRepository<AuditLogEntity, Long> {

    /** 按动作名查询(如 quality-review:运营指标质检通过率的数据来源) */
    List<AuditLogEntity> findByAction(String action);

    /**
     * 按业务主标识(工单号)查询全部留痕,按自增 id 升序。
     *
     * <p>时间线还原必须用 id 而不是 at:同一毫秒内的多条事件 at 会并列,id 严格单调。
     */
    List<AuditLogEntity> findBySessionIdOrderByIdAsc(String sessionId);

    /** 保留策略:删除早于 cutoff 的审计行(单条 DELETE 下推,不加载实体) */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from AuditLogEntity a where a.at < :cutoff")
    int deleteByAtBefore(@Param("cutoff") Instant cutoff);
}
