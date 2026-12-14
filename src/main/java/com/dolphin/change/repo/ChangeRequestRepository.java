package com.dolphin.change.repo;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** 变更单仓库(表 change_request) */
public interface ChangeRequestRepository extends JpaRepository<ChangeRequestEntity, Long> {

    List<ChangeRequestEntity> findTop100ByOrderByIdDesc();

    List<ChangeRequestEntity> findTop100ByStatusOrderByIdDesc(String status);

    List<ChangeRequestEntity> findByTicketIdOrderByIdDesc(String ticketId);
}
