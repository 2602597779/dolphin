package com.dolphin.ticket.knowledge;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 知识库摄取与治理配置({@code dolphin.knowledge.*})。
 *
 * <p>流水线参数集中在此:清洗质量门禁、分块大小、去重与自动草稿开关。
 * 变更分块参数不会自动重切历史文章,需重新摄取或重建索引。
 */
@ConfigurationProperties(prefix = "dolphin.knowledge")
public class KnowledgeProperties {

    /** 总开关;false=停用摄取接口(已有知识仍可检索) */
    private boolean enabled = true;

    /** 单篇原文最大字符数(超过拒绝,避免单请求打爆内存/向量库) */
    private int maxContentChars = 200_000;

    /** 清洗后最小字符数(低于视为空文档) */
    private int minContentChars = 20;

    /** 单篇最大 chunk 数(超过拒绝,提示拆分文档) */
    private int maxChunks = 500;

    /** 单 chunk 最大字符数 */
    private int chunkMaxChars = 1200;

    /** 相邻 chunk 重叠字符数 */
    private int chunkOverlapChars = 150;

    /** 单 chunk 最小字符数(过短片段并入上一块) */
    private int chunkMinChars = 40;

    /** 命中 API Key/Token/密码模式时整篇拒绝 */
    private boolean blockSecrets = true;

    /** 工单结单是否自动沉淀为知识草稿(只进草稿,不直接发布) */
    private boolean autoDraftFromTickets = true;

    /** 摄取线程池大小 */
    private int poolSize = 2;

    /** 摄取任务队列容量 */
    private int queueCapacity = 200;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getMaxContentChars() {
        return maxContentChars;
    }

    public void setMaxContentChars(int maxContentChars) {
        this.maxContentChars = maxContentChars;
    }

    public int getMinContentChars() {
        return minContentChars;
    }

    public void setMinContentChars(int minContentChars) {
        this.minContentChars = minContentChars;
    }

    public int getMaxChunks() {
        return maxChunks;
    }

    public void setMaxChunks(int maxChunks) {
        this.maxChunks = maxChunks;
    }

    public int getChunkMaxChars() {
        return chunkMaxChars;
    }

    public void setChunkMaxChars(int chunkMaxChars) {
        this.chunkMaxChars = chunkMaxChars;
    }

    public int getChunkOverlapChars() {
        return chunkOverlapChars;
    }

    public void setChunkOverlapChars(int chunkOverlapChars) {
        this.chunkOverlapChars = chunkOverlapChars;
    }

    public int getChunkMinChars() {
        return chunkMinChars;
    }

    public void setChunkMinChars(int chunkMinChars) {
        this.chunkMinChars = chunkMinChars;
    }

    public boolean isBlockSecrets() {
        return blockSecrets;
    }

    public void setBlockSecrets(boolean blockSecrets) {
        this.blockSecrets = blockSecrets;
    }

    public boolean isAutoDraftFromTickets() {
        return autoDraftFromTickets;
    }

    public void setAutoDraftFromTickets(boolean autoDraftFromTickets) {
        this.autoDraftFromTickets = autoDraftFromTickets;
    }

    public int getPoolSize() {
        return poolSize;
    }

    public void setPoolSize(int poolSize) {
        this.poolSize = poolSize;
    }

    public int getQueueCapacity() {
        return queueCapacity;
    }

    public void setQueueCapacity(int queueCapacity) {
        this.queueCapacity = queueCapacity;
    }
}
