package com.dolphin.ticket.repo;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** 工单附件元数据仓储。 */
public interface TicketAttachmentRepository extends JpaRepository<TicketAttachmentEntity, Long> {

    List<TicketAttachmentEntity> findByTicketIdOrderByIdAsc(String ticketId);
}
