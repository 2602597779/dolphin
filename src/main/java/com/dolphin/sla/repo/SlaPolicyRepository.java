package com.dolphin.sla.repo;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/** SLA 策略仓库(表 sla_policy) */
public interface SlaPolicyRepository extends JpaRepository<SlaPolicyEntity, Long> {

    /** 全部启用策略(巡检每轮加载一次,避免逐单查库) */
    List<SlaPolicyEntity> findByEnabledTrue();

    /** 全量策略(运营配置页展示,含停用行) */
    List<SlaPolicyEntity> findAllByOrderByScopeKeyAscPriorityAsc();

    /** 精确定位一行(租户覆盖/全局默认),用于 upsert */
    Optional<SlaPolicyEntity> findByScopeKeyAndPriority(String scopeKey, String priority);
}
