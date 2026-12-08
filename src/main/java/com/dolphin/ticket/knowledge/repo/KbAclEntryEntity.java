package com.dolphin.ticket.knowledge.repo;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 受限知识 ACL 条目(表 kb_acl_entry):角色/用户/团队三种主体。 */
@Entity
@Table(name = "kb_acl_entry")
public class KbAclEntryEntity {

    public static final String SUBJECT_ROLE = "ROLE";
    public static final String SUBJECT_USER = "USER";
    public static final String SUBJECT_TEAM = "TEAM";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "article_id", nullable = false, length = 64)
    private String articleId;

    @Column(name = "subject_type", nullable = false, length = 16)
    private String subjectType;

    @Column(name = "subject_id", nullable = false, length = 64)
    private String subjectId;

    protected KbAclEntryEntity() {
    }

    public KbAclEntryEntity(String articleId, String subjectType, String subjectId) {
        this.articleId = articleId;
        this.subjectType = subjectType;
        this.subjectId = subjectId;
    }

    public Long getId() {
        return id;
    }

    public String getArticleId() {
        return articleId;
    }

    public String getSubjectType() {
        return subjectType;
    }

    public String getSubjectId() {
        return subjectId;
    }
}
