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

    /** 单文件上传上限(字节;PDF/Word 等二进制格式需要比纯文本更宽松) */
    private long maxUploadBytes = 20L * 1024 * 1024;

    /** OCR 参数(图片/扫描件 PDF) */
    private Ocr ocr = new Ocr();

    /** 索引 outbox 参数(发布/归档后的向量写入重试) */
    private Outbox outbox = new Outbox();

    /** URL 抓取参数 */
    private UrlFetch urlFetch = new UrlFetch();

    /** 在线检索质量工程参数 */
    private Retrieval retrieval = new Retrieval();

    /** 索引一致性巡检参数 */
    private Consistency consistency = new Consistency();

    /** 审核时效与内容复审治理参数 */
    private Governance governance = new Governance();

    /** 知识缺口分析参数 */
    private Gap gap = new Gap();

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

    public long getMaxUploadBytes() {
        return maxUploadBytes;
    }

    public void setMaxUploadBytes(long maxUploadBytes) {
        this.maxUploadBytes = maxUploadBytes;
    }

    public Ocr getOcr() {
        return ocr;
    }

    public void setOcr(Ocr ocr) {
        this.ocr = ocr;
    }

    public Outbox getOutbox() {
        return outbox;
    }

    public void setOutbox(Outbox outbox) {
        this.outbox = outbox;
    }

    public UrlFetch getUrlFetch() {
        return urlFetch;
    }

    public void setUrlFetch(UrlFetch urlFetch) {
        this.urlFetch = urlFetch;
    }

    public Retrieval getRetrieval() {
        return retrieval;
    }

    public void setRetrieval(Retrieval retrieval) {
        this.retrieval = retrieval;
    }

    public Consistency getConsistency() {
        return consistency;
    }

    public void setConsistency(Consistency consistency) {
        this.consistency = consistency;
    }

    public Governance getGovernance() {
        return governance;
    }

    public void setGovernance(Governance governance) {
        this.governance = governance;
    }

    public Gap getGap() {
        return gap;
    }

    public void setGap(Gap gap) {
        this.gap = gap;
    }

    /**
     * 知识缺口分析:无召回/低置信查询留痕与聚合。
     *
     * <p>只记录「检索没解决」的查询,避免把正常问答全部落库;查询文本截断后保存,
     * 按保留天数清理。聚合接口需要 KNOWLEDGE_MANAGE。
     */
    public static class Gap {

        /** 是否记录缺口 */
        private boolean enabled = true;

        /** 查询文本最大保存字符数 */
        private int maxQueryChars = 512;

        /** 留痕保留天数(<=0 不清理) */
        private int retentionDays = 180;

        /** 清理任务 cron(默认每天 03:40) */
        private String retentionCron = "0 40 3 * * *";

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public int getMaxQueryChars() {
            return maxQueryChars;
        }

        public void setMaxQueryChars(int maxQueryChars) {
            this.maxQueryChars = maxQueryChars;
        }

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

    /**
     * 审核时效与内容复审治理:待审超时提醒、发布内容到期复审提醒、复审顺延。
     *
     * <p>提醒走既有通知通道(未配置 webhook 时降级为审计日志);同一文章在
     * {@code remind-interval} 内只提醒一次,避免巡检反复轰炸。
     */
    public static class Governance {

        /** 是否启用定时治理巡检 */
        private boolean enabled = true;

        /** 巡检周期 */
        private String scanInterval = "1h";

        /** 启动后首次巡检延迟 */
        private String initialDelay = "5m";

        /** 待审超时阈值:提交后超过该时长仍未审核 → 提醒 */
        private java.time.Duration reviewSla = java.time.Duration.ofHours(24);

        /** 同一文章两次提醒的最小间隔 */
        private java.time.Duration remindInterval = java.time.Duration.ofHours(24);

        /** 发布内容的复审周期:发布时设置 nextReviewAt = now + reviewInterval */
        private java.time.Duration reviewInterval = java.time.Duration.ofDays(90);

        /** 提交审核时是否立即通知审核人 */
        private boolean notifyOnSubmit = true;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getScanInterval() {
            return scanInterval;
        }

        public void setScanInterval(String scanInterval) {
            this.scanInterval = scanInterval;
        }

        public String getInitialDelay() {
            return initialDelay;
        }

        public void setInitialDelay(String initialDelay) {
            this.initialDelay = initialDelay;
        }

        public java.time.Duration getReviewSla() {
            return reviewSla;
        }

        public void setReviewSla(java.time.Duration reviewSla) {
            this.reviewSla = reviewSla;
        }

        public java.time.Duration getRemindInterval() {
            return remindInterval;
        }

        public void setRemindInterval(java.time.Duration remindInterval) {
            this.remindInterval = remindInterval;
        }

        public java.time.Duration getReviewInterval() {
            return reviewInterval;
        }

        public void setReviewInterval(java.time.Duration reviewInterval) {
            this.reviewInterval = reviewInterval;
        }

        public boolean isNotifyOnSubmit() {
            return notifyOnSubmit;
        }

        public void setNotifyOnSubmit(boolean notifyOnSubmit) {
            this.notifyOnSubmit = notifyOnSubmit;
        }
    }

    /**
     * 索引一致性巡检:比对已发布版本的 chunk 台账与向量库实际 ID。
     *
     * <p>向量库是派生索引,发布中途失败、快照损坏、embedding 模型切换都会造成漂移;
     * 巡检负责发现并(可选)自动修复,避免"文章已发布但检索不到"。
     */
    public static class Consistency {

        /** 是否启用定时巡检 */
        private boolean enabled = true;

        /** 巡检周期 */
        private String scanInterval = "1h";

        /** 启动后首次巡检延迟 */
        private String initialDelay = "5m";

        /** 发现漂移时是否自动修复(重索引缺失 + 删除孤儿向量) */
        private boolean autoRepair = true;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getScanInterval() {
            return scanInterval;
        }

        public void setScanInterval(String scanInterval) {
            this.scanInterval = scanInterval;
        }

        public String getInitialDelay() {
            return initialDelay;
        }

        public void setInitialDelay(String initialDelay) {
            this.initialDelay = initialDelay;
        }

        public boolean isAutoRepair() {
            return autoRepair;
        }

        public void setAutoRepair(boolean autoRepair) {
            this.autoRepair = autoRepair;
        }
    }

    /**
     * 索引 outbox:发布/归档落待办,向量写入在事务提交后执行,失败异步重试。
     *
     * <p>{@code max-attempts} 为最大消费次数;达到后置 FAILED 留痕,不再自动重试。
     */
    public static class Outbox {

        /** 是否启用定时消费(关闭后仍会在提交后立即尝试一次) */
        private boolean enabled = true;

        /** 定时消费周期 */
        private String scanInterval = "10s";

        /** 启动后首次消费延迟 */
        private String initialDelay = "5s";

        /** 单次消费行数上限 */
        private int batchSize = 20;

        /** 最大消费次数(含首次) */
        private int maxAttempts = 5;

        /** PROCESSING 超过该时长视为滞留并回收 */
        private java.time.Duration staleAfter = java.time.Duration.ofMinutes(5);

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getScanInterval() {
            return scanInterval;
        }

        public void setScanInterval(String scanInterval) {
            this.scanInterval = scanInterval;
        }

        public String getInitialDelay() {
            return initialDelay;
        }

        public void setInitialDelay(String initialDelay) {
            this.initialDelay = initialDelay;
        }

        public int getBatchSize() {
            return batchSize;
        }

        public void setBatchSize(int batchSize) {
            this.batchSize = batchSize;
        }

        public int getMaxAttempts() {
            return maxAttempts;
        }

        public void setMaxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
        }

        public java.time.Duration getStaleAfter() {
            return staleAfter;
        }

        public void setStaleAfter(java.time.Duration staleAfter) {
            this.staleAfter = staleAfter;
        }
    }

    /**
     * OCR 参数:OpenAI 兼容的多模态对话接口(内网小鲁班网关同一协议)。
     *
     * <p>默认关闭:未配置开关/Key 时,图片与扫描件 PDF 明确拒绝,不影响纯文本链路。
     * {@code model} 必须是支持图片输入的模型;网关上的 {@code auto} 可能路由到纯文本模型,
     * 部署时按实际可用的多模态模型填写。
     */
    public static class Ocr {

        /** 是否启用 OCR */
        private boolean enabled = false;

        /** 多模态对话接口地址 */
        private String apiUrl = "http://xiaoluban.rnd.huawei.com:80/y/llm/v1/chat/completions";

        /** Authorization 凭证;空=未配置,自动视为不可用 */
        private String apiKey = "";

        /** Authorization 前缀(如 Bearer);空=直接使用 apiKey */
        private String authPrefix = "";

        /** 模型名(必须支持图片输入) */
        private String model = "auto";

        /** 识别提示词 */
        private String prompt = "请仔细识别图片中的所有文字内容，完整准确地输出，不要遗漏任何内容，"
                + "不要分析或解释，仅输出原始文字。";

        /** 单次调用最大输出 token;<=0 不传 */
        private int maxTokens = 4000;

        /** 单次调用超时(秒) */
        private int timeoutSeconds = 180;

        /** 扫描件 PDF 最多识别页数(超出部分标注未处理) */
        private int maxPages = 50;

        /** 扫描件 PDF 渲染 DPI */
        private int dpi = 200;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getApiUrl() {
            return apiUrl;
        }

        public void setApiUrl(String apiUrl) {
            this.apiUrl = apiUrl;
        }

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public String getAuthPrefix() {
            return authPrefix;
        }

        public void setAuthPrefix(String authPrefix) {
            this.authPrefix = authPrefix;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public String getPrompt() {
            return prompt;
        }

        public void setPrompt(String prompt) {
            this.prompt = prompt;
        }

        public int getMaxTokens() {
            return maxTokens;
        }

        public void setMaxTokens(int maxTokens) {
            this.maxTokens = maxTokens;
        }

        public int getTimeoutSeconds() {
            return timeoutSeconds;
        }

        public void setTimeoutSeconds(int timeoutSeconds) {
            this.timeoutSeconds = timeoutSeconds;
        }

        public int getMaxPages() {
            return maxPages;
        }

        public void setMaxPages(int maxPages) {
            this.maxPages = maxPages;
        }

        public int getDpi() {
            return dpi;
        }

        public void setDpi(int dpi) {
            this.dpi = dpi;
        }
    }

    /**
     * URL 抓取参数:超时、体积、重定向与内网访问控制。
     */
    public static class UrlFetch {

        /** 是否启用 URL 摄取入口 */
        private boolean enabled = true;

        /** 连接超时(秒) */
        private int connectTimeoutSeconds = 5;

        /** 读取超时(秒) */
        private int readTimeoutSeconds = 10;

        /** 单页最大字节数 */
        private long maxBytes = 2L * 1024 * 1024;

        /** 最大重定向次数 */
        private int maxRedirects = 3;

        /** 是否拒绝内网/回环/链路本地/云元数据地址(SSRF 防护) */
        private boolean blockPrivateNetworks = true;

        /** 抓取 User-Agent */
        private String userAgent = "DolphinKnowledgeBot/1.0";

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public int getConnectTimeoutSeconds() {
            return connectTimeoutSeconds;
        }

        public void setConnectTimeoutSeconds(int connectTimeoutSeconds) {
            this.connectTimeoutSeconds = connectTimeoutSeconds;
        }

        public int getReadTimeoutSeconds() {
            return readTimeoutSeconds;
        }

        public void setReadTimeoutSeconds(int readTimeoutSeconds) {
            this.readTimeoutSeconds = readTimeoutSeconds;
        }

        public long getMaxBytes() {
            return maxBytes;
        }

        public void setMaxBytes(long maxBytes) {
            this.maxBytes = maxBytes;
        }

        public int getMaxRedirects() {
            return maxRedirects;
        }

        public void setMaxRedirects(int maxRedirects) {
            this.maxRedirects = maxRedirects;
        }

        public boolean isBlockPrivateNetworks() {
            return blockPrivateNetworks;
        }

        public void setBlockPrivateNetworks(boolean blockPrivateNetworks) {
            this.blockPrivateNetworks = blockPrivateNetworks;
        }

        public String getUserAgent() {
            return userAgent;
        }

        public void setUserAgent(String userAgent) {
            this.userAgent = userAgent;
        }
    }

    /**
     * 在线检索参数:混合召回、RRF 融合、rerank、质量闸门与引用。
     *
     * <p>所有开关默认值都保证「不接外部服务也能跑」:混合召回默认开,
     * rerank 默认关(no-op),质量闸门阈值可调。
     */
    public static class Retrieval {

        /** 是否启用关键词召回(关闭后退化为纯向量检索) */
        private boolean hybridEnabled = true;

        /** 向量召回相似度阈值 */
        private double vectorSimilarityThreshold = 0.30;

        /** 向量召回过采样倍数(内存过滤前多取一些) */
        private int oversampleFactor = 3;

        /** 关键词召回返回条数上限 */
        private int keywordTopK = 30;

        /** 查询分词最多保留的 term 数 */
        private int keywordMaxTerms = 12;

        /** 单个 term 最多扫描的 chunk 数 */
        private int keywordTermLimit = 100;

        /** RRF 融合常数 k(越大越平滑) */
        private int rrfK = 60;

        /** 是否启用 rerank(默认 no-op,接入真实模型后打开) */
        private boolean rerankEnabled = false;

        /** rerank 候选条数上限 */
        private int rerankTopN = 20;

        /** rerank 服务根地址(百炼 DashScope) */
        private String rerankBaseUrl = "https://dashscope.aliyuncs.com";

        /** rerank 接口路径 */
        private String rerankPath = "/api/v1/services/rerank/text-rerank/text-rerank";

        /** rerank API Key;空=未配置,自动降级为 no-op */
        private String rerankApiKey = "";

        /** rerank 模型(qwen3-rerank / gte-rerank-v2) */
        private String rerankModel = "qwen3-rerank";

        /** rerank 调用超时(秒) */
        private int rerankTimeoutSeconds = 5;

        /** rerank 最低相关度;低于该值从候选集中剔除 */
        private double rerankMinRelevanceScore = 0.0;

        /** 质量闸门最低置信度;低于该值视为资料不足 */
        private double qualityMinConfidence = 0.35;

        /** 是否在答案末尾追加参考文档 */
        private boolean citationEnabled = true;

        /** 是否把文章有用率反馈回流到排序 */
        private boolean feedbackRankingEnabled = true;

        /** 反馈样本低于该值不参与排序(避免单条反馈扰动) */
        private int feedbackMinSamples = 3;

        /** 贝叶斯平滑先验样本数 */
        private int feedbackPriorWeight = 5;

        /** 贝叶斯平滑先验有用率 */
        private double feedbackPriorRate = 0.7;

        /** 有用率对排序分的影响权重(0=关闭影响) */
        private double feedbackWeight = 0.5;

        /** 反馈因子下限(最低降权) */
        private double feedbackMinFactor = 0.8;

        /** 反馈因子上限(最高加权) */
        private double feedbackMaxFactor = 1.2;

        public boolean isHybridEnabled() {
            return hybridEnabled;
        }

        public void setHybridEnabled(boolean hybridEnabled) {
            this.hybridEnabled = hybridEnabled;
        }

        public double getVectorSimilarityThreshold() {
            return vectorSimilarityThreshold;
        }

        public void setVectorSimilarityThreshold(double vectorSimilarityThreshold) {
            this.vectorSimilarityThreshold = vectorSimilarityThreshold;
        }

        public int getOversampleFactor() {
            return oversampleFactor;
        }

        public void setOversampleFactor(int oversampleFactor) {
            this.oversampleFactor = oversampleFactor;
        }

        public int getKeywordTopK() {
            return keywordTopK;
        }

        public void setKeywordTopK(int keywordTopK) {
            this.keywordTopK = keywordTopK;
        }

        public int getKeywordMaxTerms() {
            return keywordMaxTerms;
        }

        public void setKeywordMaxTerms(int keywordMaxTerms) {
            this.keywordMaxTerms = keywordMaxTerms;
        }

        public int getKeywordTermLimit() {
            return keywordTermLimit;
        }

        public void setKeywordTermLimit(int keywordTermLimit) {
            this.keywordTermLimit = keywordTermLimit;
        }

        public int getRrfK() {
            return rrfK;
        }

        public void setRrfK(int rrfK) {
            this.rrfK = rrfK;
        }

        public boolean isRerankEnabled() {
            return rerankEnabled;
        }

        public void setRerankEnabled(boolean rerankEnabled) {
            this.rerankEnabled = rerankEnabled;
        }

        public int getRerankTopN() {
            return rerankTopN;
        }

        public void setRerankTopN(int rerankTopN) {
            this.rerankTopN = rerankTopN;
        }

        public String getRerankBaseUrl() {
            return rerankBaseUrl;
        }

        public void setRerankBaseUrl(String rerankBaseUrl) {
            this.rerankBaseUrl = rerankBaseUrl;
        }

        public String getRerankPath() {
            return rerankPath;
        }

        public void setRerankPath(String rerankPath) {
            this.rerankPath = rerankPath;
        }

        public String getRerankApiKey() {
            return rerankApiKey;
        }

        public void setRerankApiKey(String rerankApiKey) {
            this.rerankApiKey = rerankApiKey;
        }

        public String getRerankModel() {
            return rerankModel;
        }

        public void setRerankModel(String rerankModel) {
            this.rerankModel = rerankModel;
        }

        public int getRerankTimeoutSeconds() {
            return rerankTimeoutSeconds;
        }

        public void setRerankTimeoutSeconds(int rerankTimeoutSeconds) {
            this.rerankTimeoutSeconds = rerankTimeoutSeconds;
        }

        public double getRerankMinRelevanceScore() {
            return rerankMinRelevanceScore;
        }

        public void setRerankMinRelevanceScore(double rerankMinRelevanceScore) {
            this.rerankMinRelevanceScore = rerankMinRelevanceScore;
        }

        public double getQualityMinConfidence() {
            return qualityMinConfidence;
        }

        public void setQualityMinConfidence(double qualityMinConfidence) {
            this.qualityMinConfidence = qualityMinConfidence;
        }

        public boolean isCitationEnabled() {
            return citationEnabled;
        }

        public void setCitationEnabled(boolean citationEnabled) {
            this.citationEnabled = citationEnabled;
        }

        public boolean isFeedbackRankingEnabled() {
            return feedbackRankingEnabled;
        }

        public void setFeedbackRankingEnabled(boolean feedbackRankingEnabled) {
            this.feedbackRankingEnabled = feedbackRankingEnabled;
        }

        public int getFeedbackMinSamples() {
            return feedbackMinSamples;
        }

        public void setFeedbackMinSamples(int feedbackMinSamples) {
            this.feedbackMinSamples = feedbackMinSamples;
        }

        public int getFeedbackPriorWeight() {
            return feedbackPriorWeight;
        }

        public void setFeedbackPriorWeight(int feedbackPriorWeight) {
            this.feedbackPriorWeight = feedbackPriorWeight;
        }

        public double getFeedbackPriorRate() {
            return feedbackPriorRate;
        }

        public void setFeedbackPriorRate(double feedbackPriorRate) {
            this.feedbackPriorRate = feedbackPriorRate;
        }

        public double getFeedbackWeight() {
            return feedbackWeight;
        }

        public void setFeedbackWeight(double feedbackWeight) {
            this.feedbackWeight = feedbackWeight;
        }

        public double getFeedbackMinFactor() {
            return feedbackMinFactor;
        }

        public void setFeedbackMinFactor(double feedbackMinFactor) {
            this.feedbackMinFactor = feedbackMinFactor;
        }

        public double getFeedbackMaxFactor() {
            return feedbackMaxFactor;
        }

        public void setFeedbackMaxFactor(double feedbackMaxFactor) {
            this.feedbackMaxFactor = feedbackMaxFactor;
        }
    }
}
