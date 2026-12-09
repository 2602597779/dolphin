package com.dolphin.web;

import com.dolphin.identity.Permission;
import com.dolphin.identity.Principal;
import com.dolphin.identity.Principals;
import com.dolphin.identity.RequirePermission;
import com.dolphin.ticket.infra.audit.AuditLogger;
import com.dolphin.ticket.knowledge.KnowledgeArticleService;
import com.dolphin.ticket.rag.TicketRetriever;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 知识库兼容入口:直接摄取并发布 + 检索调试。
 *
 * <p>新代码请走 {@code /api/knowledge/articles} 的草稿/审核/发布生命周期;
 * 本入口保留给演示与旧脚本,语义为“管理员直接发布一篇全局知识”。
 */
@RestController
@RequestMapping("/api/knowledge")
public class KnowledgeController {

    /** 摄取请求体(docId 兼容旧脚本,作为标题兜底) */
    public record IngestRequest(String docId, String title, String content, String category) {
    }

    /** 检索调试请求体 */
    public record QueryRequest(String query, Integer topK) {
    }

    private final KnowledgeArticleService articleService;
    private final TicketRetriever ticketRetriever;
    private final AuditLogger auditLogger;

    public KnowledgeController(KnowledgeArticleService articleService,
                               TicketRetriever ticketRetriever,
                               AuditLogger auditLogger) {
        this.articleService = articleService;
        this.ticketRetriever = ticketRetriever;
        this.auditLogger = auditLogger;
    }

    /** 直接发布一篇全局知识(兼容旧入口;新代码用文章生命周期) */
    @RequirePermission(Permission.KNOWLEDGE_MANAGE)
    @PostMapping("/ingest")
    public ResponseEntity<Map<String, Object>> ingest(@RequestBody IngestRequest request,
                                                      HttpServletRequest httpRequest) {
        if (request == null || request.content() == null || request.content().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "content 不能为空"));
        }
        Principal principal = Principals.from(httpRequest);
        try {
            String title = request.title() == null || request.title().isBlank()
                    ? request.docId() : request.title();
            var draft = articleService.createDraft(null, title, request.content(), request.category(),
                    List.of(), KnowledgeArticleService.VISIBILITY_GLOBAL, List.of(),
                    KnowledgeArticleService.SOURCE_MANUAL, null, principal);
            articleService.submit(draft.id(), principal);
            var published = articleService.approve(draft.id(), principal);
            auditLogger.log(draft.id(), "knowledge-ingest", "title=" + published.title(), principal);
            return ResponseEntity.ok(Map.of("status", "ok", "articleId", draft.id(),
                    "version", published.version()));
        } catch (Exception e) {
            // Embedding 服务不可用(无 Key/网络)时明确报错,不静默吞掉
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("error", "摄取失败: " + e.getMessage()));
        }
    }

    /** 检索调试:返回结构化引用(文章/版本/标题/片段),按当前主体 ACL 过滤 */
    @RequirePermission(Permission.KNOWLEDGE_READ)
    @PostMapping("/search")
    public Map<String, Object> search(@RequestBody QueryRequest request,
                                      HttpServletRequest httpRequest) {
        if (request == null || request.query() == null || request.query().isBlank()) {
            return Map.of("results", List.of());
        }
        int topK = request.topK() == null || request.topK() <= 0 ? 5 : Math.min(request.topK(), 20);
        try {
            List<TicketRetriever.KnowledgeHit> hits = ticketRetriever.search(
                    request.query(), topK, Principals.from(httpRequest));
            return Map.of("query", request.query(), "results", hits,
                    "quality", ticketRetriever.assess(hits));
        } catch (Exception e) {
            return Map.of("results", List.of(), "error", "检索失败: " + e.getMessage());
        }
    }
}
