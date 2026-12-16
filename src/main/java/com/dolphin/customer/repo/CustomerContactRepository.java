package com.dolphin.customer.repo;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** 客户联系方式仓库(表 customer_contact) */
public interface CustomerContactRepository extends JpaRepository<CustomerContactEntity, Long> {

    List<CustomerContactEntity> findByTenantIdAndEnabledTrueOrderByIdAsc(String tenantId);
}
