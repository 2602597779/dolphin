package com.dolphin.ticket.repo;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * 工单附件元数据(表 ticket_attachment)。演示期只登记文件名/大小/URL,
 * 不接对象存储;生产可换成预签名上传 + 存储服务。
 */
@Entity
@Table(name = "ticket_attachment")
public class TicketAttachmentEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "ticket_id", nullable = false, length = 64)
    private String ticketId;

    @Column(name = "filename", nullable = false, length = 256)
    private String filename;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Column(name = "url", nullable = false, length = 1024)
    private String url;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected TicketAttachmentEntity() {
    }

    public TicketAttachmentEntity(String ticketId, String filename, long sizeBytes, String url, Instant createdAt) {
        this.ticketId = ticketId;
        this.filename = filename;
        this.sizeBytes = sizeBytes;
        this.url = url;
        this.createdAt = createdAt;
    }

    public Long getId() {
        return id;
    }

    public String getTicketId() {
        return ticketId;
    }

    public String getFilename() {
        return filename;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public String getUrl() {
        return url;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
