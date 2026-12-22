package com.dolphin.ticket.memory;

import com.dolphin.ticket.memory.repo.IncidentEpisodeEntity;
import com.dolphin.ticket.memory.repo.IncidentEpisodeRepository;
import com.dolphin.ticket.service.TicketService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 长期情景记忆:工单结单时沉淀「症状 → 处置」,诊断时按租户召回相似事故。
 *
 * <p>检索是确定性的词面匹配(中文按单字 + 双字,英文/数字按词),不依赖向量库,
 * 因此离线可测;后续可替换为向量检索而不改变调用方。
 *
 * <p>租户隔离:非空租户只查本租户情景;内部渠道(null)可查全量。
 * 返回只含工单号、症状、根因、处置摘要,不含客户身份信息。
 */
@Service
public class IncidentMemoryService {

    private static final Logger log = LoggerFactory.getLogger(IncidentMemoryService.class);
    private static final Pattern CI_REF = Pattern.compile("\\bi-[a-z0-9]{3,}\\b", Pattern.CASE_INSENSITIVE);
    private static final int MAX_SYMPTOM = 2000;
    private static final int MAX_RESOLUTION = 4000;

    private final IncidentEpisodeRepository repository;
    private final TicketService ticketService;

    public IncidentMemoryService(IncidentEpisodeRepository repository, TicketService ticketService) {
        this.repository = repository;
        this.ticketService = ticketService;
    }

    /** 结单后沉淀情景;任何失败只告警,不影响工单主流程 */
    @Transactional
    public void captureClosedTicket(String ticketId, String resolution) {
        TicketService.Ticket ticket = ticketService.get(ticketId).orElse(null);
        if (ticket == null || ticket.rawMessage() == null || ticket.rawMessage().isBlank()) {
            return;
        }
        try {
            remember(ticket.customerId(), ticketId, extractCiRef(ticket.rawMessage()),
                    ticket.rawMessage(), null, resolution, "RESOLVED", qualityOf(ticket));
        } catch (RuntimeException e) {
            log.warn("情景记忆沉淀失败,忽略: ticketId={} error={}", ticketId, e.getMessage());
        }
    }

    @Transactional
    public void remember(String tenantId, String ticketId, String ciRef, String symptom,
                         String rootCause, String resolution, String outcome, double qualityScore) {
        repository.save(new IncidentEpisodeEntity(UUID.randomUUID().toString(), tenantId, ticketId,
                ciRef, truncate(symptom, MAX_SYMPTOM), truncate(rootCause, 2048),
                truncate(resolution, MAX_RESOLUTION), outcome == null ? "RESOLVED" : outcome,
                qualityScore, Instant.now()));
    }

    /** 按当前线程作用域租户召回 */
    public List<EpisodeView> recallSimilar(String query, int topK) {
        return recall(query, IncidentTenantContext.current(), topK);
    }

    public List<EpisodeView> recall(String query, String tenantId, int topK) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        int limit = Math.max(1, Math.min(topK, 10));
        List<IncidentEpisodeEntity> episodes = tenantId == null || tenantId.isBlank()
                ? repository.findTop50ByOrderByCreatedAtDesc()
                : repository.findTop50ByTenantIdOrderByCreatedAtDesc(tenantId);
        Set<String> queryTokens = tokens(query);
        if (queryTokens.isEmpty()) {
            return List.of();
        }
        List<EpisodeView> scored = new ArrayList<>();
        for (IncidentEpisodeEntity e : episodes) {
            double score = overlap(queryTokens, tokens(e.getSymptom() + " " + safe(e.getRootCause())
                    + " " + safe(e.getResolution())));
            if (score > 0) {
                scored.add(new EpisodeView(e.getId(), e.getTicketId(), e.getCiRef(), e.getSymptom(),
                        e.getRootCause(), e.getResolution(), e.getOutcome(), e.getQualityScore(),
                        score));
            }
        }
        scored.sort(Comparator.comparingDouble(EpisodeView::score).reversed()
                .thenComparing(Comparator.comparingDouble(EpisodeView::qualityScore).reversed())
                .thenComparing(EpisodeView::ticketId));
        return scored.stream().limit(limit).toList();
    }

    private static double overlap(Set<String> query, Set<String> document) {
        int hit = 0;
        for (String token : query) {
            if (document.contains(token)) {
                hit++;
            }
        }
        return hit / (double) query.size();
    }

    /** 中文按单字与双字,英文/数字按词,统一小写 */
    static Set<String> tokens(String text) {
        if (text == null || text.isBlank()) {
            return Set.of();
        }
        Set<String> result = new LinkedHashSet<>();
        StringBuilder ascii = new StringBuilder();
        StringBuilder han = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = Character.toLowerCase(text.charAt(i));
            if (Character.isLetterOrDigit(c) && c < 128) {
                ascii.append(c);
                flushHan(result, han);
            } else if (Character.isIdeographic(c)) {
                flushAscii(result, ascii);
                han.append(c);
                if (han.length() >= 2) {
                    result.add(han.substring(han.length() - 2));
                }
                result.add(String.valueOf(c));
            } else {
                flushAscii(result, ascii);
                flushHan(result, han);
            }
        }
        flushAscii(result, ascii);
        flushHan(result, han);
        return result;
    }

    private static void flushAscii(Set<String> result, StringBuilder ascii) {
        if (ascii.length() > 0) {
            result.add(ascii.toString());
            ascii.setLength(0);
        }
    }

    private static void flushHan(Set<String> result, StringBuilder han) {
        if (han.length() > 0) {
            han.setLength(0);
        }
    }

    private static String extractCiRef(String raw) {
        Matcher matcher = CI_REF.matcher(raw);
        return matcher.find() ? matcher.group() : null;
    }

    private static double qualityOf(TicketService.Ticket ticket) {
        Integer csat = ticket.csatScore();
        return csat == null ? 0.5 : Math.max(0, Math.min(1, csat / 5.0));
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    public record EpisodeView(String id, String ticketId, String ciRef, String symptom,
                              String rootCause, String resolution, String outcome,
                              double qualityScore, double score) {
    }
}
