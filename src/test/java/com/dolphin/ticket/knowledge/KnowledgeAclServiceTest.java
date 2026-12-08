package com.dolphin.ticket.knowledge;

import com.dolphin.identity.Principal;
import com.dolphin.identity.Role;
import com.dolphin.ticket.knowledge.repo.KbAclEntryEntity;
import com.dolphin.ticket.knowledge.repo.KbAclEntryRepository;
import com.dolphin.ticket.knowledge.repo.KbArticleEntity;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** ACL 回归:全局/租户/受限(角色、用户、团队)与系统主体。 */
class KnowledgeAclServiceTest {

    private final KbAclEntryRepository repository = mock(KbAclEntryRepository.class);
    private final KnowledgeAclService service = new KnowledgeAclService(repository);

    @Test
    void globalIsVisibleToEveryAuthenticatedPrincipal() {
        KbArticleEntity article = article("a1", null, KbArticleEntity.VISIBILITY_GLOBAL);

        assertThat(service.canRead(article, Principal.customer("cust-001", "客户A"))).isTrue();
        assertThat(service.canRead(article, Principal.operator("u1", "坐席", Role.AGENT))).isTrue();
        assertThat(service.canRead(article, null)).isFalse();
    }

    @Test
    void tenantArticleIsVisibleOnlyToSameTenant() {
        KbArticleEntity article = article("a2", "cust-001", KbArticleEntity.VISIBILITY_TENANT);

        assertThat(service.canRead(article, Principal.customer("cust-001", "客户A"))).isTrue();
        assertThat(service.canRead(article, Principal.customer("cust-002", "客户B"))).isFalse();
        assertThat(service.canRead(article, Principal.operator("u1", "坐席", Role.AGENT))).isFalse();
    }

    @Test
    void restrictedMatchesRoleUserOrTeam() {
        KbArticleEntity article = article("a3", "cust-001", KbArticleEntity.VISIBILITY_RESTRICTED);
        when(repository.findByArticleId("a3")).thenReturn(List.of(
                new KbAclEntryEntity("a3", KbAclEntryEntity.SUBJECT_ROLE, "AGENT"),
                new KbAclEntryEntity("a3", KbAclEntryEntity.SUBJECT_USER, "u-2"),
                new KbAclEntryEntity("a3", KbAclEntryEntity.SUBJECT_TEAM, "team-ops")));

        assertThat(service.canRead(article, Principal.customer("cust-001", "客户A"))).isFalse();
        assertThat(service.canRead(article, Principal.operator("u1", "只读", Role.VIEWER))).isFalse();
        assertThat(service.canRead(article, Principal.operator("u1", "坐席", Role.AGENT)))
                .isTrue();
        assertThat(service.canRead(article, Principal.operator("u-2", "指定用户", Role.VIEWER)))
                .isTrue();
    }

    @Test
    void systemBypassesAllChecks() {
        KbArticleEntity article = article("a4", "cust-001", KbArticleEntity.VISIBILITY_RESTRICTED);

        assertThat(service.canRead(article, Principal.system())).isTrue();
    }

    private static KbArticleEntity article(String id, String tenantId, String visibility) {
        return new KbArticleEntity(id, tenantId, "标题", "ECS", null,
                KbArticleEntity.SOURCE_MANUAL, null, "author", visibility, Instant.now());
    }
}
