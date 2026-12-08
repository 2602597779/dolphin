package com.dolphin.ticket.infra.audit;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/** 审计保留策略回归:只删除保留期外的行,保留期内完整保留。 */
@DataJpaTest
class AuditRetentionJobTest {

    private static final Instant NOW = Instant.parse("2026-12-08T10:00:00Z");

    @Autowired
    private AuditLogRepository repository;

    @Test
    void purgesOnlyRowsOlderThanRetentionWindow() {
        repository.save(new AuditLogEntity("t-old", "sla-breach", "旧审计", NOW.minusSeconds(31L * 24 * 3600)));
        repository.save(new AuditLogEntity("t-new", "sla-breach", "新审计", NOW.minusSeconds(29L * 24 * 3600)));

        AuditRetentionProperties properties = new AuditRetentionProperties();
        properties.setRetentionDays(30);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        AuditRetentionJob job = new AuditRetentionJob(repository, properties, registry,
                Clock.fixed(NOW, ZoneOffset.UTC));

        job.purge();

        assertThat(repository.findAll()).extracting(AuditLogEntity::getSessionId)
                .containsExactly("t-new");
        assertThat(registry.get("dolphin.audit.retention_deleted").counter().count())
                .isEqualTo(1.0);
    }

    @Test
    void nonPositiveRetentionKeepsEverything() {
        repository.save(new AuditLogEntity("t-old", "sla-breach", "旧审计", NOW.minusSeconds(365L * 24 * 3600)));

        AuditRetentionProperties properties = new AuditRetentionProperties();
        properties.setRetentionDays(0);
        AuditRetentionJob job = new AuditRetentionJob(repository, properties,
                new SimpleMeterRegistry(), Clock.fixed(NOW, ZoneOffset.UTC));

        job.purge();

        assertThat(repository.count()).isEqualTo(1);
    }
}
