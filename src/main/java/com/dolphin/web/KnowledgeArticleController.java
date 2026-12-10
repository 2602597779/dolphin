package com.dolphin.web;

import com.dolphin.identity.Permission;
import com.dolphin.identity.Principal;
import com.dolphin.identity.Principals;
import com.dolphin.identity.RequirePermission;
import com.dolphin.identity.Role;
import com.dolphin.ticket.knowledge.KnowledgeAclService;
import com.dolphin.ticket.knowledge.KnowledgeArticleService;
import com.dolphin.ticket.knowledge.KnowledgeGapService;
import com.dolphin.ticket.knowledge.KnowledgeGovernanceService;
import com.dolphin.ticket.knowledge.KnowledgeIndexConsistencyService;
import com.dolphin.ticket.knowledge.KnowledgeIngestService;
import com.dolphin.ticket.knowledge.KnowledgeStatsService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/**
 * 知识库生命周期 API:来源摄取(粘贴/上传)、草稿/审核/发布/归档、ACL、反馈、统计、重建索引。
 *
 * <p>权限:读 KNOWLEDGE_READ、写草稿 KNOWLEDGE_INGEST、审核 KNOWLEDGE_REVIEW、
 * 归档/ACL/重建 KNOWLEDGE_MANAGE;客户只读,且检索/详情按租户+ACL 过滤。
 */
@RestController
@RequestMapping("/api/knowledge")
public class KnowledgeArticleController {

    private final KnowledgeIngestService ingestService;
    private final KnowledgeArticleService articleService;
    private final KnowledgeAclService aclService;
    private final KnowledgeStatsService statsService;
    private final KnowledgeIndexConsistencyService consistencyService;
    private final KnowledgeGovernanceService governanceService;
    private final KnowledgeGapService gapService;

    public KnowledgeArticleController(KnowledgeIngestService ingestService,
                                      KnowledgeArticleService articleService,
                                      KnowledgeAclService aclService,
                                      KnowledgeStatsService statsService,
                                      KnowledgeIndexConsistencyService consistencyService,
                                      KnowledgeGovernanceService governanceService,
                                      KnowledgeGapService gapService) {
        this.ingestService = ingestService;
        this.articleService = articleService;
        this.aclService = aclService;
        this.statsService = statsService;
        this.consistencyService = consistencyService;
        this.governanceService = governanceService;
        this.gapService = gapService;
    }

    // ---- 来源摄取 ----

    public record TextSourceRequest(String title, String content, String filename, String mimeType,
                                    String visibility, String tenantId) {
    }

    public record UrlSourceRequest(String url, String title, String visibility, String tenantId) {
    }

    @PostMapping("/sources/text")
    @RequirePermission(Permission.KNOWLEDGE_INGEST)
    public ResponseEntity<?> submitText(@RequestBody TextSourceRequest body, HttpServletRequest request) {
        Principal principal = Principals.from(request);
        try {
            var job = ingestService.submitText(tenantFor(principal, body.tenantId()), body.title(),
                    body.content(), visibilityFor(principal, body.visibility()), body.filename(),
                    body.mimeType(), principal);
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(job);
        } catch (Exception e) {
            return fail(e);
        }
    }

    @PostMapping("/sources/upload")
    @RequirePermission(Permission.KNOWLEDGE_INGEST)
    public ResponseEntity<?> upload(@RequestParam("file") MultipartFile file,
                                    @RequestParam(required = false) String title,
                                    @RequestParam(required = false) String visibility,
                                    @RequestParam(required = false) String tenantId,
                                    HttpServletRequest request) {
        Principal principal = Principals.from(request);
        try {
            var job = ingestService.submitUpload(file, tenantFor(principal, tenantId), title,
                    visibilityFor(principal, visibility), principal);
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(job);
        } catch (Exception e) {
            return fail(e);
        }
    }

    @PostMapping("/sources/url")
    @RequirePermission(Permission.KNOWLEDGE_INGEST)
    public ResponseEntity<?> submitUrl(@RequestBody UrlSourceRequest body, HttpServletRequest request) {
        Principal principal = Principals.from(request);
        try {
            var job = ingestService.submitUrl(tenantFor(principal, body.tenantId()), body.title(),
                    body.url(), visibilityFor(principal, body.visibility()), principal);
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(job);
        } catch (Exception e) {
            return fail(e);
        }
    }

    @GetMapping("/jobs/{jobId}")
    @RequirePermission(Permission.KNOWLEDGE_READ)
    public ResponseEntity<?> job(@PathVariable String jobId) {
        return ingestService.job(jobId)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND)
                        .body(Map.of("error", "任务不存在: " + jobId)));
    }

    @PostMapping("/jobs/{jobId}/retry")
    @RequirePermission(Permission.KNOWLEDGE_INGEST)
    public ResponseEntity<?> retry(@PathVariable String jobId) {
        try {
            return ResponseEntity.ok(ingestService.retry(jobId));
        } catch (Exception e) {
            return fail(e);
        }
    }

    // ---- 文章生命周期 ----

    public record CreateRequest(String title, String content, String category, List<String> tags,
                                String visibility, String tenantId,
                                List<KnowledgeAclService.AclEntry> acl) {
    }

    public record UpdateRequest(String title, String content, String category, List<String> tags,
                                String visibility, List<KnowledgeAclService.AclEntry> acl) {
    }

    public record RejectRequest(String note) {
    }

    public record AclRequest(List<KnowledgeAclService.AclEntry> entries) {
    }

    public record FeedbackRequest(boolean helpful, String comment, String ticketId) {
    }

    @GetMapping("/articles")
    @RequirePermission(Permission.KNOWLEDGE_READ)
    public List<KnowledgeArticleService.ArticleView> list(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String tenantId,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "20") int limit,
            HttpServletRequest request) {
        Principal principal = Principals.from(request);
        return articleService.list(principal, status, category,
                tenantFor(principal, tenantId), q, limit);
    }

    @GetMapping("/articles/{id}")
    @RequirePermission(Permission.KNOWLEDGE_READ)
    public ResponseEntity<?> detail(@PathVariable String id, HttpServletRequest request) {
        return articleService.detail(id, Principals.from(request))
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND)
                        .body(Map.of("error", "文章不存在: " + id)));
    }

    @PostMapping("/articles")
    @RequirePermission(Permission.KNOWLEDGE_INGEST)
    public ResponseEntity<?> create(@RequestBody CreateRequest body, HttpServletRequest request) {
        Principal principal = Principals.from(request);
        try {
            var view = articleService.createDraft(tenantFor(principal, body.tenantId()),
                    body.title(), body.content(), body.category(), body.tags(),
                    visibilityFor(principal, body.visibility()), body.acl(),
                    KnowledgeArticleService.SOURCE_MANUAL, null, principal);
            return ResponseEntity.status(HttpStatus.CREATED).body(view);
        } catch (Exception e) {
            return fail(e);
        }
    }

    @PutMapping("/articles/{id}")
    @RequirePermission(Permission.KNOWLEDGE_INGEST)
    public ResponseEntity<?> update(@PathVariable String id, @RequestBody UpdateRequest body,
                                    HttpServletRequest request) {
        try {
            return ResponseEntity.ok(articleService.updateDraft(id, body.title(), body.content(),
                    body.category(), body.tags(), body.visibility(), body.acl(),
                    Principals.from(request)));
        } catch (Exception e) {
            return fail(e);
        }
    }

    @PostMapping("/articles/{id}/submit")
    @RequirePermission(Permission.KNOWLEDGE_INGEST)
    public ResponseEntity<?> submit(@PathVariable String id, HttpServletRequest request) {
        try {
            return ResponseEntity.ok(articleService.submit(id, Principals.from(request)));
        } catch (Exception e) {
            return fail(e);
        }
    }

    @PostMapping("/articles/{id}/approve")
    @RequirePermission(Permission.KNOWLEDGE_REVIEW)
    public ResponseEntity<?> approve(@PathVariable String id, HttpServletRequest request) {
        try {
            return ResponseEntity.ok(articleService.approve(id, Principals.from(request)));
        } catch (Exception e) {
            return fail(e);
        }
    }

    @PostMapping("/articles/{id}/reject")
    @RequirePermission(Permission.KNOWLEDGE_REVIEW)
    public ResponseEntity<?> reject(@PathVariable String id, @RequestBody(required = false) RejectRequest body,
                                    HttpServletRequest request) {
        try {
            return ResponseEntity.ok(articleService.reject(id,
                    body == null ? null : body.note(), Principals.from(request)));
        } catch (Exception e) {
            return fail(e);
        }
    }

    @PostMapping("/articles/{id}/archive")
    @RequirePermission(Permission.KNOWLEDGE_MANAGE)
    public ResponseEntity<?> archive(@PathVariable String id, HttpServletRequest request) {
        try {
            return ResponseEntity.ok(articleService.archive(id, Principals.from(request)));
        } catch (Exception e) {
            return fail(e);
        }
    }

    @PostMapping("/articles/{id}/restore")
    @RequirePermission(Permission.KNOWLEDGE_MANAGE)
    public ResponseEntity<?> restore(@PathVariable String id, HttpServletRequest request) {
        try {
            return ResponseEntity.ok(articleService.restore(id, Principals.from(request)));
        } catch (Exception e) {
            return fail(e);
        }
    }

    @PutMapping("/articles/{id}/acl")
    @RequirePermission(Permission.KNOWLEDGE_MANAGE)
    public ResponseEntity<?> acl(@PathVariable String id, @RequestBody AclRequest body) {
        try {
            if (articleService.detail(id, Principal.system()).isEmpty()) {
                return ResponseEntity.status(HttpStatus.NOT_FOUND)
                        .body(Map.of("error", "文章不存在: " + id));
            }
            aclService.replaceAcl(id, body.entries());
            return ResponseEntity.ok(Map.of("articleId", id, "acl", aclService.entries(id)));
        } catch (Exception e) {
            return fail(e);
        }
    }

    @PostMapping("/articles/{id}/feedback")
    @RequirePermission(Permission.KNOWLEDGE_READ)
    public ResponseEntity<?> feedback(@PathVariable String id, @RequestBody FeedbackRequest body,
                                      HttpServletRequest request) {
        try {
            return ResponseEntity.ok(articleService.feedback(id, body.helpful(), body.comment(),
                    body.ticketId(), Principals.from(request)));
        } catch (Exception e) {
            return fail(e);
        }
    }

    @GetMapping("/stats")
    @RequirePermission(Permission.KNOWLEDGE_READ)
    public KnowledgeStatsService.Stats stats() {
        return statsService.stats();
    }

    @PostMapping("/admin/reindex")
    @RequirePermission(Permission.KNOWLEDGE_MANAGE)
    public ResponseEntity<?> reindex() {
        try {
            return ResponseEntity.ok(Map.of("indexedChunks", articleService.reindexAll()));
        } catch (Exception e) {
            return fail(e);
        }
    }

    /** 知识缺口排行:最近 N 天无召回/低置信查询按 query 聚合 */
    @GetMapping("/admin/gaps")
    @RequirePermission(Permission.KNOWLEDGE_MANAGE)
    public List<KnowledgeGapService.GapSummary> gaps(
            @RequestParam(defaultValue = "7") int days,
            @RequestParam(defaultValue = "20") int limit) {
        return gapService.topGaps(days, limit);
    }

    /** 审核/复审到期项(只读):待审超时 + 已发布内容复审到期 */
    @GetMapping("/admin/review-due")
    @RequirePermission(Permission.KNOWLEDGE_MANAGE)
    public List<KnowledgeGovernanceService.DueItem> reviewDue() {
        return governanceService.dueItems();
    }

    /** 复审确认:顺延到下一个复审周期 */
    @PostMapping("/articles/{id}/refresh-review")
    @RequirePermission(Permission.KNOWLEDGE_MANAGE)
    public ResponseEntity<?> refreshReview(@PathVariable String id, HttpServletRequest request) {
        try {
            return ResponseEntity.ok(articleService.refreshReview(id, Principals.from(request)));
        } catch (Exception e) {
            return fail(e);
        }
    }

    /** 索引一致性只读巡检:比对已发布 chunk 台账与向量库实际 ID */
    @GetMapping("/admin/index-consistency")
    @RequirePermission(Permission.KNOWLEDGE_MANAGE)
    public ResponseEntity<?> indexConsistency() {
        try {
            return ResponseEntity.ok(consistencyService.check());
        } catch (Exception e) {
            return fail(e);
        }
    }

    /** 索引一致性巡检并修复:重索引缺失/未标记/模型不一致,删除孤儿向量与残留版本 */
    @PostMapping("/admin/index-consistency/repair")
    @RequirePermission(Permission.KNOWLEDGE_MANAGE)
    public ResponseEntity<?> repairIndexConsistency() {
        try {
            return ResponseEntity.ok(consistencyService.repair());
        } catch (Exception e) {
            return fail(e);
        }
    }

    // ---- 内部 ----

    /** 客户强制本租户;运营按请求指定租户(空=全局/内部) */
    private static String tenantFor(Principal principal, String requested) {
        if (principal.isCustomer()) {
            return principal.tenantId();
        }
        return requested == null || requested.isBlank() ? null : requested.trim();
    }

    /** 非 ADMIN 不能创建 GLOBAL 知识,避免坐席把租户内容误发全局 */
    private static String visibilityFor(Principal principal, String requested) {
        String value = requested == null || requested.isBlank()
                ? KnowledgeArticleService.VISIBILITY_TENANT : requested.trim().toUpperCase();
        if (KnowledgeArticleService.VISIBILITY_GLOBAL.equals(value) && principal.role() != Role.ADMIN) {
            return KnowledgeArticleService.VISIBILITY_TENANT;
        }
        return value;
    }

    private static ResponseEntity<?> fail(Exception e) {
        String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        if (e instanceof IllegalArgumentException) {
            int status = message.contains("不存在") ? HttpStatus.NOT_FOUND.value()
                    : HttpStatus.BAD_REQUEST.value();
            return ResponseEntity.status(status).body(Map.of("error", message));
        }
        if (e instanceof IllegalStateException) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", message));
        }
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Map.of("error", message));
    }
}
