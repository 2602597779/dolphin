package com.dolphin.change.repo;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/** 变更审批决策仓库(表 change_approval) */
public interface ChangeApprovalRepository extends JpaRepository<ChangeApprovalEntity, Long> {

    List<ChangeApprovalEntity> findByChangeIdOrderByIdAsc(Long changeId);

    Optional<ChangeApprovalEntity> findByChangeIdAndApprover(Long changeId, String approver);

    long countByChangeIdAndApprovedTrue(Long changeId);
}
