package com.dolphin.ticket.knowledge;

import com.dolphin.identity.Principal;
import com.dolphin.ticket.knowledge.repo.KbAclEntryEntity;
import com.dolphin.ticket.knowledge.repo.KbAclEntryRepository;
import com.dolphin.ticket.knowledge.repo.KbArticleEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 知识数据权限(ACL)裁决:文档级可见性 + 受限条目的主体匹配。
 *
 * <p>规则:
 * <ul>
 *   <li>SYSTEM 内部链路全可见(告警诊断/后台任务);</li>
 *   <li>GLOBAL:所有已认证主体;</li>
 *   <li>TENANT:主体租户必须等于文章租户;</li>
 *   <li>RESTRICTED:TENANT 基础上,角色/用户/团队任一命中 ACL 条目。</li>
 * </ul>
 * 检索时先过滤再拼 prompt,不把越权内容交给模型"自行忽略"。
 */
@Service
public class KnowledgeAclService {

    private final KbAclEntryRepository aclRepository;

    public KnowledgeAclService(KbAclEntryRepository aclRepository) {
        this.aclRepository = aclRepository;
    }

    /** 单篇裁决(详情/编辑等场景) */
    public boolean canRead(KbArticleEntity article, Principal principal) {
        return canRead(article, principal, Map.of());
    }

    /** 批量裁决:传入预加载的 ACL 映射,避免检索时逐篇查库 */
    public boolean canRead(KbArticleEntity article, Principal principal,
                           Map<String, List<KbAclEntryEntity>> aclByArticle) {
        if (principal == null) {
            return false;
        }
        if (principal.isSystem()) {
            return true;
        }
        String visibility = article.getVisibility();
        if (KbArticleEntity.VISIBILITY_GLOBAL.equals(visibility)) {
            return true;
        }
        boolean tenantMatches = article.getTenantId() == null
                || article.getTenantId().equals(principal.tenantId());
        if (KbArticleEntity.VISIBILITY_TENANT.equals(visibility)) {
            return tenantMatches;
        }
        // RESTRICTED:内部运营可按角色/用户/团队跨租户访问;客户仍必须同租户
        if (!tenantMatches && !principal.isOperator()) {
            return false;
        }
        List<KbAclEntryEntity> entries = aclByArticle.getOrDefault(article.getId(),
                aclRepository.findByArticleId(article.getId()));
        return entries.stream().anyMatch(entry -> matches(entry, principal));
    }

    /** 预加载候选文章的 ACL 条目 */
    public Map<String, List<KbAclEntryEntity>> loadAcl(Collection<String> articleIds) {
        if (articleIds == null || articleIds.isEmpty()) {
            return Map.of();
        }
        return aclRepository.findByArticleIdIn(articleIds).stream()
                .collect(Collectors.groupingBy(KbAclEntryEntity::getArticleId));
    }

    /** 覆盖文章 ACL(仅 RESTRICTED 需要条目;其他可见性清空条目) */
    @Transactional
    public void replaceAcl(String articleId, List<AclEntry> entries) {
        aclRepository.deleteByArticleId(articleId);
        if (entries == null) {
            return;
        }
        List<KbAclEntryEntity> rows = entries.stream()
                .filter(e -> e != null && e.subjectType() != null && e.subjectId() != null
                        && !e.subjectId().isBlank())
                .map(e -> new KbAclEntryEntity(articleId, normalizeType(e.subjectType()),
                        e.subjectId().trim()))
                .toList();
        aclRepository.saveAll(rows);
    }

    public List<AclEntry> entries(String articleId) {
        return aclRepository.findByArticleId(articleId).stream()
                .map(e -> new AclEntry(e.getSubjectType(), e.getSubjectId()))
                .toList();
    }

    private static boolean matches(KbAclEntryEntity entry, Principal principal) {
        return switch (entry.getSubjectType()) {
            case KbAclEntryEntity.SUBJECT_ROLE ->
                    principal.role() != null && principal.role().name().equals(entry.getSubjectId());
            case KbAclEntryEntity.SUBJECT_USER -> principal.id() != null
                    && principal.id().equals(entry.getSubjectId());
            case KbAclEntryEntity.SUBJECT_TEAM -> principal.teamId() != null
                    && principal.teamId().equals(entry.getSubjectId());
            default -> false;
        };
    }

    private static String normalizeType(String type) {
        String upper = type.trim().toUpperCase();
        if (!List.of(KbAclEntryEntity.SUBJECT_ROLE, KbAclEntryEntity.SUBJECT_USER,
                KbAclEntryEntity.SUBJECT_TEAM).contains(upper)) {
            throw new IllegalArgumentException("subjectType 须为 ROLE/USER/TEAM");
        }
        return upper;
    }

    /** ACL 写入条目 */
    public record AclEntry(String subjectType, String subjectId) {
    }
}
