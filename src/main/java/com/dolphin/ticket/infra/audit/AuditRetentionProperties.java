package com.dolphin.ticket.infra.audit;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 审计保留策略({@code dolphin.audit.*})。
 *
 * <p>合规口径:审计日志按保留天数定期清理,避免无限增长;
 * 保留期内的数据完整可查,清理动作本身只留运行日志与指标,不再写审计(避免自引用)。
 */
@ConfigurationProperties(prefix = "dolphin.audit")
public class AuditRetentionProperties {

    /** 保留天数;<=0 表示不清理(演示默认 180 天) */
    private int retentionDays = 180;

    /** 清理任务 cron(默认每天 03:30) */
    private String retentionCron = "0 30 3 * * *";

    public int getRetentionDays() {
        return retentionDays;
    }

    public void setRetentionDays(int retentionDays) {
        this.retentionDays = retentionDays;
    }

    public String getRetentionCron() {
        return retentionCron;
    }

    public void setRetentionCron(String retentionCron) {
        this.retentionCron = retentionCron;
    }
}
