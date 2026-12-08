package com.dolphin.sla;

import com.dolphin.sla.repo.SlaPolicyEntity;
import com.dolphin.sla.repo.SlaPolicyRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * SLA 策略解析回归:租户 > 全局 > 配置文件三级回退,停用行不生效,upsert 幂等且校验输入。
 */
@DataJpaTest
class SlaPolicyServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-03T12:00:00Z");

    @Autowired
    private SlaPolicyRepository repository;

    private SlaPolicyService service;

    @BeforeEach
    void setUp() {
        SlaProperties properties = new SlaProperties();
        properties.setResponse(Map.of("P1", Duration.ofMinutes(5), "P3", Duration.ofMinutes(60)));
        properties.setResolve(Map.of("P1", Duration.ofMinutes(30), "P3", Duration.ofMinutes(480)));
        service = new SlaPolicyService(repository, properties, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void fallsBackToConfigWhenNoPolicyRows() {
        SlaPolicyService.Limits limits = service.load().limits("cust-001", "P1");

        assertThat(limits.response()).isEqualTo(Duration.ofMinutes(5));
        assertThat(limits.resolve()).isEqualTo(Duration.ofMinutes(30));
        assertThat(limits.source()).isEqualTo("CONFIG");
    }

    @Test
    void globalPolicyOverridesConfigAndTenantOverridesGlobal() {
        repository.save(new SlaPolicyEntity(SlaPolicyEntity.GLOBAL_SCOPE, "P1", 15, 90, true, NOW));
        repository.save(new SlaPolicyEntity("cust-001", "P1", 20, 120, true, NOW));

        SlaPolicyService.PolicySet policies = service.load();

        SlaPolicyService.Limits tenant = policies.limits("cust-001", "P1");
        assertThat(tenant.response()).isEqualTo(Duration.ofMinutes(20));
        assertThat(tenant.resolve()).isEqualTo(Duration.ofMinutes(120));
        assertThat(tenant.source()).isEqualTo("TENANT");

        SlaPolicyService.Limits otherTenant = policies.limits("cust-002", "P1");
        assertThat(otherTenant.response()).isEqualTo(Duration.ofMinutes(15));
        assertThat(otherTenant.resolve()).isEqualTo(Duration.ofMinutes(90));
        assertThat(otherTenant.source()).isEqualTo("GLOBAL");
    }

    @Test
    void disabledPolicyIsIgnored() {
        repository.save(new SlaPolicyEntity(SlaPolicyEntity.GLOBAL_SCOPE, "P1", 15, 90, false, NOW));

        SlaPolicyService.Limits limits = service.load().limits(null, "P1");

        assertThat(limits.source()).isEqualTo("CONFIG");
        assertThat(limits.response()).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void upsertCreatesThenUpdatesSameRowAndBlankScopeMeansGlobal() {
        SlaPolicyService.PolicyView created = service.upsert(" ", "P2", 10, 60, true);
        assertThat(created.scopeKey()).isEqualTo(SlaPolicyEntity.GLOBAL_SCOPE);
        assertThat(created.responseMinutes()).isEqualTo(10);

        SlaPolicyService.PolicyView updated = service.upsert(null, "P2", 12, 70, false);
        assertThat(updated.id()).isEqualTo(created.id());
        assertThat(updated.responseMinutes()).isEqualTo(12);
        assertThat(updated.resolveMinutes()).isEqualTo(70);
        assertThat(updated.enabled()).isFalse();
        assertThat(repository.count()).isEqualTo(1);
    }

    @Test
    void invalidPriorityOrNonPositiveMinutesIsRejected() {
        assertThatThrownBy(() -> service.upsert("*", "P9", 10, 60, true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("P1/P2/P3/P4");
        assertThatThrownBy(() -> service.upsert("*", "P1", 0, 60, true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("正整数");
        assertThat(repository.count()).isZero();
    }
}
