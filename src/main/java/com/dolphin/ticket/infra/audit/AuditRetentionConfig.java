package com.dolphin.ticket.infra.audit;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** 合规装配:注册 {@code dolphin.audit.*} 保留策略。 */
@Configuration
@EnableConfigurationProperties(AuditRetentionProperties.class)
public class AuditRetentionConfig {
}
