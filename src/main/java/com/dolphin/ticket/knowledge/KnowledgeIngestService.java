package com.dolphin.ticket.knowledge;

import com.dolphin.identity.Principal;
import com.dolphin.ticket.knowledge.repo.KbIngestJobEntity;
import com.dolphin.ticket.knowledge.repo.KbIngestJobRepository;
import com.dolphin.ticket.knowledge.repo.KbSourceDocumentEntity;
import com.dolphin.ticket.knowledge.repo.KbSourceDocumentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;

/**
 * 知识摄取流水线:来源登记 → 解析 → 清洗 → 分块 → 草稿落库。
 *
 * <p>向量化/入库发生在审核通过时(见 {@link KnowledgeArticleService#approve}),
 * 草稿阶段只做文本处理,避免为未发布内容浪费 embedding 配额。
 *
 * <p>异步执行:接口返回 jobId(202),客户端轮询任务状态;失败保留阶段与原因,可重试。
 * 去重按「租户 + 内容 SHA-256」,重复内容直接返回已有文章,不重复建草稿。
 */
@Service
public class KnowledgeIngestService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeIngestService.class);

    private final KbSourceDocumentRepository sourceRepository;
    private final KbIngestJobRepository jobRepository;
    private final KnowledgeCleaner cleaner;
    private final MarkdownChunker chunker;
    private final DocumentParserRegistry parserRegistry;
    private final UrlContentFetcher urlFetcher;
    private final KnowledgeArticleService articleService;
    private final KnowledgeProperties properties;
    private final ThreadPoolTaskExecutor executor;
    private final Clock clock;

    public KnowledgeIngestService(KbSourceDocumentRepository sourceRepository,
                                  KbIngestJobRepository jobRepository,
                                  KnowledgeCleaner cleaner, MarkdownChunker chunker,
                                  DocumentParserRegistry parserRegistry, UrlContentFetcher urlFetcher,
                                  KnowledgeArticleService articleService,
                                  KnowledgeProperties properties,
                                  @Qualifier("knowledgeExecutor") ThreadPoolTaskExecutor executor,
                                  Clock clock) {
        this.sourceRepository = sourceRepository;
        this.jobRepository = jobRepository;
        this.cleaner = cleaner;
        this.chunker = chunker;
        this.parserRegistry = parserRegistry;
        this.urlFetcher = urlFetcher;
        this.articleService = articleService;
        this.properties = properties;
        this.executor = executor;
        this.clock = clock;
    }

    public record JobView(String id, String status, String stage, int progress, String articleId,
                          String error, int attempts, String createdAt, String updatedAt) {
    }

    /** 粘贴文本/Markdown:登记来源 + 建任务 + 异步处理 */
    public JobView submitText(String tenantId, String title, String content, String visibility,
                              String filename, String mimeType, Principal principal) {
        requireEnabled();
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("content 不能为空");
        }
        if (content.length() > properties.getMaxContentChars()) {
            throw new IllegalArgumentException("内容超过最大字符数限制: " + properties.getMaxContentChars());
        }
        return submit(tenantId, title, content, visibility, KbSourceDocumentEntity.TYPE_PASTE,
                filename, mimeType, principal);
    }

    /** 上传文本/Markdown/PDF/Word(.docx),按扩展名选择解析器 */
    public JobView submitUpload(MultipartFile file, String tenantId, String title, String visibility,
                                Principal principal) {
        requireEnabled();
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("文件不能为空");
        }
        String filename = Optional.ofNullable(file.getOriginalFilename()).orElse("upload.txt");
        if (file.getSize() > properties.getMaxUploadBytes()) {
            throw new IllegalArgumentException("文件过大(上限 " + properties.getMaxUploadBytes() + " 字节)");
        }
        String content;
        try {
            DocumentParserRegistry.Parsed parsed = parserRegistry.parse(
                    file.getBytes(), filename, file.getContentType());
            content = parsed.text();
            log.info("[kb] 上传文件解析完成 file={} format={} chars={}",
                    filename, parsed.format(), content.length());
        } catch (KnowledgePipelineException e) {
            throw new IllegalArgumentException(e.getMessage());
        } catch (Exception e) {
            throw new IllegalArgumentException("文件读取失败: " + e.getMessage());
        }
        return submit(tenantId, title == null || title.isBlank() ? filename : title, content,
                visibility, KbSourceDocumentEntity.TYPE_UPLOAD, filename, file.getContentType(), principal);
    }

    /** 抓取 URL 并提取正文;标题优先用调用方传入,其次页面 title/h1,最后回退 URL */
    public JobView submitUrl(String tenantId, String title, String url, String visibility,
                             Principal principal) {
        requireEnabled();
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("url 不能为空");
        }
        try {
            UrlContentFetcher.Fetched fetched = urlFetcher.fetch(url);
            String filename = filenameOf(fetched.finalUrl(), fetched.contentType());
            DocumentParserRegistry.Parsed parsed = parserRegistry.parse(
                    fetched.body(), filename, fetched.contentType());
            String resolvedTitle = title;
            if (resolvedTitle == null || resolvedTitle.isBlank()) {
                resolvedTitle = parsed.title();
            }
            if (resolvedTitle == null || resolvedTitle.isBlank()) {
                resolvedTitle = fetched.finalUrl();
            }
            log.info("[kb] URL 解析完成 url={} format={} chars={}",
                    fetched.finalUrl(), parsed.format(), parsed.text().length());
            return submit(tenantId, resolvedTitle, parsed.text(), visibility,
                    KbSourceDocumentEntity.TYPE_URL, fetched.finalUrl(), fetched.contentType(), principal);
        } catch (KnowledgePipelineException e) {
            throw new IllegalArgumentException(e.getMessage());
        }
    }

    private static String filenameOf(String url, String contentType) {
        String path;
        try {
            path = URI.create(url).getPath();
        } catch (Exception e) {
            path = null;
        }
        String name = path == null ? "" : path.substring(path.lastIndexOf('/') + 1);
        if (name.isBlank()) {
            name = "url";
        }
        if (!name.contains(".")) {
            name += contentType != null && contentType.toLowerCase().contains("html") ? ".html" : ".txt";
        }
        return name;
    }

    private JobView submit(String tenantId, String title, String content, String visibility,
                           String sourceType, String filename, String mimeType, Principal principal) {
        String normalizedVisibility = visibility == null || visibility.isBlank() ? "TENANT" : visibility;
        if ("TENANT".equalsIgnoreCase(normalizedVisibility)
                && (tenantId == null || tenantId.isBlank())) {
            throw new IllegalArgumentException("TENANT 可见性必须指定 tenantId");
        }
        Instant now = clock.instant();
        String hash = KnowledgeArticleService.sha256(content);
        String contentKey = (tenantId == null || tenantId.isBlank() ? "GLOBAL" : tenantId) + "|" + hash;
        Optional<KbSourceDocumentEntity> existing = sourceRepository.findByContentKey(contentKey);
        if (existing.isPresent() && existing.get().getArticleId() != null) {
            // 幂等:同租户同内容直接返回已有文章,不重复建草稿
            KbIngestJobEntity job = new KbIngestJobEntity(newId("job"), existing.get().getId(), now);
            job.ready(existing.get().getArticleId(), now);
            jobRepository.save(job);
            return toView(job);
        }

        String sourceId = newId("src");
        KbSourceDocumentEntity source = new KbSourceDocumentEntity(sourceId, tenantId, sourceType,
                title, filename, mimeType, contentKey, hash, normalizedVisibility, content,
                principal == null ? "system" : principal.id(), now);
        sourceRepository.save(source);
        KbIngestJobEntity job = new KbIngestJobEntity(newId("job"), sourceId, now);
        jobRepository.save(job);
        schedule(job.getId());
        return toView(job);
    }

    /** 重试失败任务(从 RECEIVED 重新走流水线;已完成的阶段结果不保留) */
    public JobView retry(String jobId) {
        KbIngestJobEntity job = requireJob(jobId);
        job.retry(clock.instant());
        jobRepository.save(job);
        schedule(jobId);
        return toView(job);
    }

    public Optional<JobView> job(String jobId) {
        return jobRepository.findById(jobId).map(this::toView);
    }

    private void schedule(String jobId) {
        try {
            executor.execute(() -> process(jobId));
        } catch (RejectedExecutionException e) {
            KbIngestJobEntity job = requireJob(jobId);
            job.fail(KbIngestJobEntity.STAGE_RECEIVED, "摄取队列已满,请稍后重试", clock.instant());
            jobRepository.save(job);
        }
    }

    /** 同步执行流水线(测试直接调用;生产由线程池调度) */
    public void process(String jobId) {
        KbIngestJobEntity job = requireJob(jobId);
        KbSourceDocumentEntity source = sourceRepository.findById(job.getSourceDocumentId())
                .orElseThrow(() -> new IllegalStateException("来源文档不存在"));
        String stage = KbIngestJobEntity.STAGE_PARSING;
        try {
            advance(job, stage, 10);
            String raw = source.getRawContent();
            if (raw == null || raw.isBlank()) {
                throw new KnowledgePipelineException(stage, "原文为空");
            }

            stage = KbIngestJobEntity.STAGE_CLEANING;
            advance(job, stage, 35);
            String cleaned = cleaner.clean(raw, source.getMimeType());

            stage = KbIngestJobEntity.STAGE_CHUNKING;
            advance(job, stage, 65);
            chunker.chunk(cleaned);

            stage = KbIngestJobEntity.STAGE_READY;
            advance(job, stage, 90);
            var article = articleService.createDraft(source.getTenantId(),
                    source.getTitle(), cleaned, null, java.util.List.of(), visibilityOf(source),
                    java.util.List.of(), com.dolphin.ticket.knowledge.repo.KbArticleEntity.SOURCE_MANUAL,
                    null, com.dolphin.identity.Principal.operator(source.getCreatedBy(),
                            source.getCreatedBy(), com.dolphin.identity.Role.AGENT));
            source.setArticleId(article.id());
            sourceRepository.save(source);
            job.ready(article.id(), clock.instant());
            jobRepository.save(job);
            log.info("[kb] 摄取完成 jobId={} articleId={} chunks={}", jobId, article.id(), article.version());
        } catch (KnowledgePipelineException e) {
            fail(job, e.getStage(), e.getMessage());
        } catch (Exception e) {
            fail(job, stage, e.getMessage());
        }
    }

    private static String visibilityOf(KbSourceDocumentEntity source) {
        return source.getVisibility() == null || source.getVisibility().isBlank()
                ? com.dolphin.ticket.knowledge.repo.KbArticleEntity.VISIBILITY_TENANT
                : source.getVisibility();
    }

    private void advance(KbIngestJobEntity job, String stage, int progress) {
        job.advance(stage, progress, clock.instant());
        jobRepository.save(job);
    }

    private void fail(KbIngestJobEntity job, String stage, String message) {
        job.fail(stage, message, clock.instant());
        jobRepository.save(job);
        log.warn("[kb] 摄取失败 jobId={} stage={} error={}", job.getId(), stage, message);
    }

    private KbIngestJobEntity requireJob(String jobId) {
        return jobRepository.findById(jobId)
                .orElseThrow(() -> new IllegalArgumentException("任务不存在: " + jobId));
    }

    private void requireEnabled() {
        if (!properties.isEnabled()) {
            throw new IllegalStateException("知识库摄取已停用(dolphin.knowledge.enabled=false)");
        }
    }

    private static String newId(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    private JobView toView(KbIngestJobEntity job) {
        return new JobView(job.getId(), job.getStatus(), job.getStage(), job.getProgress(),
                job.getArticleId(), job.getError(), job.getAttempts(),
                job.getCreatedAt().toString(), job.getUpdatedAt().toString());
    }
}
