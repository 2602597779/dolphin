package com.dolphin.ticket.api;

import com.dolphin.identity.Principal;
import com.dolphin.identity.Principals;
import com.dolphin.ticket.service.AttachmentService;
import com.dolphin.ticket.service.TicketService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 工单附件元数据接口:登记/查询文件名、大小、URL(不接对象存储)。
 *
 * <p>租户隔离:客户只能操作自己的工单(404 不泄露存在性);运营可操作任意工单。
 */
@RestController
@RequestMapping("/api/tickets")
public class TicketAttachmentController {

    /** 附件登记请求体 */
    public record AttachmentRequest(String filename, Long sizeBytes, String url) {
    }

    private final AttachmentService attachmentService;
    private final TicketService ticketService;

    public TicketAttachmentController(AttachmentService attachmentService, TicketService ticketService) {
        this.attachmentService = attachmentService;
        this.ticketService = ticketService;
    }

    @PostMapping("/{id}/attachments")
    public ResponseEntity<Map<String, Object>> add(@PathVariable String id,
                                                   @RequestBody AttachmentRequest request,
                                                   HttpServletRequest httpRequest) {
        if (request == null || request.filename() == null || request.filename().isBlank()
                || request.url() == null || request.url().isBlank()
                || request.sizeBytes() == null || request.sizeBytes() < 0) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "filename/url 不能为空,sizeBytes 须 >= 0"));
        }
        if (!visible(id, httpRequest)) {
            return notFound(id);
        }
        AttachmentService.Attachment attachment = attachmentService.add(
                id, request.filename().trim(), request.sizeBytes(), request.url().trim());
        return ResponseEntity.ok(Map.of(
                "id", attachment.id(),
                "ticketId", attachment.ticketId(),
                "filename", attachment.filename(),
                "sizeBytes", attachment.sizeBytes(),
                "url", attachment.url(),
                "createdAt", attachment.createdAt()));
    }

    @GetMapping("/{id}/attachments")
    public ResponseEntity<Map<String, Object>> list(@PathVariable String id,
                                                    HttpServletRequest httpRequest) {
        if (!visible(id, httpRequest)) {
            return notFound(id);
        }
        List<AttachmentService.Attachment> attachments = attachmentService.list(id);
        return ResponseEntity.ok(Map.of("ticketId", id, "count", attachments.size(),
                "attachments", attachments));
    }

    private boolean visible(String ticketId, HttpServletRequest request) {
        Principal principal = Principals.from(request);
        String customerId = principal.isCustomer() ? principal.tenantId() : null;
        return ticketService.getForCustomer(ticketId, customerId).isPresent();
    }

    private static ResponseEntity<Map<String, Object>> notFound(String ticketId) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(Map.of("error", "工单不存在: " + ticketId));
    }
}
