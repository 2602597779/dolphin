package com.dolphin.ticket.rag;

import com.dolphin.ticket.knowledge.KnowledgeArticleService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 启动时灌入种子知识(演示用,均为自造样例,不含任何真实客户/内部数据)。
 *
 * <p>种子走完整生命周期:文章 + 版本 + chunk + 索引 + 发布,与人工创建的知识同一套数据模型。
 * 已存在的文章跳过,重启不重复调用 Embedding;Embedding 不可用时仅告警,不阻塞启动。
 */
@Component
public class KnowledgeSeeder implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeSeeder.class);

    private final KnowledgeArticleService articleService;

    public KnowledgeSeeder(KnowledgeArticleService articleService) {
        this.articleService = articleService;
    }

    @Override
    public void run(String... args) {
        int created = 0;
        for (SeedDoc doc : SEED_DOCS) {
            try {
                articleService.seedPublished(doc.id(), doc.title(), doc.content(), doc.category());
                created++;
            } catch (Exception e) {
                log.warn("[rag] 种子知识灌入失败 docId={}(检查 Embedding 端点与 DOLPHIN_API_KEY): {}",
                        doc.id(), e.getMessage());
            }
        }
        log.info("[rag] 种子知识检查完成,共 {} 篇(已存在的跳过)", created);
    }

    private record SeedDoc(String id, String title, String category, String content) {
    }

    /** 知识库 + 历史工单样例 */
    private static final List<SeedDoc> SEED_DOCS = List.of(
            new SeedDoc("kb-ecs-reset-password", "ECS 实例重置密码流程", "ECS", """
                    ECS 实例重置密码流程:登录控制台进入实例列表,选择目标实例,
                    点击"更多-密码/密钥对-重置实例密码",输入新密码后需重启实例才能生效。
                    若实例安装了云助手 Agent 且状态正常,部分场景支持免重启重置。"""),
            new SeedDoc("kb-rds-backup", "RDS 备份策略与恢复", "RDS", """
                    RDS 备份策略:默认开启自动备份,保留周期 7~730 天可配置。
                    全量备份在业务低峰期执行,日志备份(-binlog)支持恢复到任意时间点(PITR)。
                    跨地域备份需单独开启并会产生额外存储费用。"""),
            new SeedDoc("kb-oss-open", "对象存储 OSS 开通步骤", "OSS", """
                    对象存储 OSS 开通步骤:控制台开通服务后创建 Bucket,选择地域与读写权限。
                    上传大文件建议分片上传(>100MB),跨地域访问需评估带宽与传输加速开关。"""),
            new SeedDoc("ticket-10001", "历史工单#10001:ECS CPU 打满", "历史工单", """
                    历史工单#10001:ECS 实例 CPU 持续打满,根因定位为凌晨定时任务风暴
                    (crontab 配置错误导致任务堆积)。处理:kill 堆积进程并修正 crontab,
                    后续建议接入云监控 CPU 告警。"""),
            new SeedDoc("ticket-10002", "历史工单#10002:RDS 连接池耗尽", "历史工单", """
                    历史工单#10002:RDS 连接池耗尽导致业务超时,根因为应用侧连接泄漏
                    (未归还连接)。处理:重启应用并调大 max_connections,建议升级连接池版本修复泄漏。"""),
            new SeedDoc("ticket-10003", "历史工单#10003:模型推理 5xx 突增", "历史工单", """
                    历史工单#10003:模型推理服务返回 5xx 突增,排查发现单 UID 流量激增
                    触发后端实例 OOM。处理:对该 UID 限流并扩容实例,建议按 UID 维度配置配额告警。"""),
            new SeedDoc("kb-throttle-quota", "限流与配额说明", "配额", """
                    限流与配额说明:API 默认按 UID+模型 维度限流(QPS 与 TPM 双阈值),
                    超限返回 429/Throttled。配额可在控制台提交工单申请提升,审批一般 1 个工作日内完成。"""));
}
