package com.dolphin.notify.repo;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

/** 客户通知 outbox 仓库(表 customer_notification_outbox) */
public interface CustomerNotificationOutboxRepository
        extends JpaRepository<CustomerNotificationOutboxEntity, Long> {

    List<CustomerNotificationOutboxEntity> findTop50ByStatusAndNextAttemptAtLessThanEqualOrderByIdAsc(
            String status, Instant now);

    List<CustomerNotificationOutboxEntity> findTop100ByStatusOrderByIdAsc(String status);

    List<CustomerNotificationOutboxEntity> findByTicketIdOrderByIdAsc(String ticketId);

    long countByStatus(String status);

    /** 条件抢占:多实例下同一行只允许一个实例从 PENDING 翻到 PROCESSING */
    @Modifying(clearAutomatically = true)
    @Query("update CustomerNotificationOutboxEntity e set e.status = :to, e.updatedAt = :now "
            + "where e.id = :id and e.status = :from")
    int markStatus(@Param("id") Long id, @Param("from") String from,
                   @Param("to") String to, @Param("now") Instant now);
}
