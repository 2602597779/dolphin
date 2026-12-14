package com.dolphin.ticket.repo;

import org.springframework.data.jpa.repository.JpaRepository;

/** 提交幂等记录仓库(表 request_idempotency) */
public interface RequestIdempotencyRepository
        extends JpaRepository<RequestIdempotencyEntity, RequestIdempotencyEntity.Key> {
}
