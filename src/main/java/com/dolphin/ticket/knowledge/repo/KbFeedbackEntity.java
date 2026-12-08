package com.dolphin.ticket.knowledge.repo;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** 知识有用性反馈(表 kb_feedback):按文章版本聚合有用率。 */
@Entity
@Table(name = "kb_feedback")
public class KbFeedbackEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "article_id", nullable = false, length = 64)
    private String articleId;

    @Column(name = "version", nullable = false)
    private int version;

    @Column(name = "ticket_id", length = 64)
    private String ticketId;

    @Column(name = "helpful", nullable = false)
    private boolean helpful;

    @Column(name = "comment", length = 1024)
    private String comment;

    @Column(name = "created_by", length = 64)
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected KbFeedbackEntity() {
    }

    public KbFeedbackEntity(String articleId, int version, String ticketId, boolean helpful,
                            String comment, String createdBy, Instant now) {
        this.articleId = articleId;
        this.version = version;
        this.ticketId = ticketId;
        this.helpful = helpful;
        this.comment = comment;
        this.createdBy = createdBy;
        this.createdAt = now;
    }

    public Long getId() {
        return id;
    }

    public String getArticleId() {
        return articleId;
    }

    public int getVersion() {
        return version;
    }

    public String getTicketId() {
        return ticketId;
    }

    public boolean isHelpful() {
        return helpful;
    }

    public String getComment() {
        return comment;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
