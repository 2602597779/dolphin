package com.dolphin.ticket.service;

import com.dolphin.ticket.repo.TicketAttachmentEntity;
import com.dolphin.ticket.repo.TicketAttachmentRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

/**
 * 工单附件元数据服务:只登记文件名/大小/URL,不接对象存储。
 *
 * <p>租户可见性由调用方(Controller)先用 {@link TicketService#getForCustomer} 校验,
 * 本服务只负责持久化与 DTO 映射。
 */
@Service
public class AttachmentService {

    /** 附件对外 DTO */
    public record Attachment(Long id, String ticketId, String filename, long sizeBytes,
                             String url, String createdAt) {
    }

    private final TicketAttachmentRepository repository;

    public AttachmentService(TicketAttachmentRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public Attachment add(String ticketId, String filename, long sizeBytes, String url) {
        TicketAttachmentEntity entity = repository.save(
                new TicketAttachmentEntity(ticketId, filename, sizeBytes, url, Instant.now()));
        return toDto(entity);
    }

    @Transactional(readOnly = true)
    public List<Attachment> list(String ticketId) {
        return repository.findByTicketIdOrderByIdAsc(ticketId).stream()
                .map(AttachmentService::toDto)
                .toList();
    }

    private static Attachment toDto(TicketAttachmentEntity e) {
        return new Attachment(e.getId(), e.getTicketId(), e.getFilename(), e.getSizeBytes(),
                e.getUrl(), e.getCreatedAt().toString());
    }
}
