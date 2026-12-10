package com.dolphin.ticket.rag;

import com.dolphin.ticket.knowledge.KnowledgeProperties;
import com.dolphin.ticket.knowledge.repo.KbChunkEntity;
import com.dolphin.ticket.knowledge.repo.KbChunkRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 关键词召回:对 {@code kb_chunk} 做轻量包含匹配,补足纯向量检索对
 * 产品名/错误码/专有名词不敏感的问题。
 *
 * <p>中文没有空格,这里用「ASCII 词 + 中文 bigram」切分,既能命中
 * {@code ECS}/{@code 429} 这类 token,也能命中「重置密码」这类短语。
 * 只做粗召回,版本/ACL 由 {@link TicketRetriever} 统一裁决。
 */
@Component
public class KeywordKnowledgeSearcher {

    private static final Pattern ASCII_TERM = Pattern.compile("[a-z0-9][a-z0-9._-]{1,}");
    private static final Pattern CJK_RUN = Pattern.compile("[\\u4e00-\\u9fff]+");

    private final KbChunkRepository chunkRepository;
    private final KnowledgeProperties properties;

    public KeywordKnowledgeSearcher(KbChunkRepository chunkRepository, KnowledgeProperties properties) {
        this.chunkRepository = chunkRepository;
        this.properties = properties;
    }

    /** 关键词命中:chunk + 命中 term 占比(0~1) */
    public record KeywordHit(KbChunkEntity chunk, double score) {
    }

    public List<KeywordHit> search(String query) {
        return search(query, null, false);
    }

    /**
     * @param tenantId   客户租户;null=运营视角(不做租户前置过滤)
     * @param globalOnly 系统内部视角:只召回 GLOBAL 文档
     */
    public List<KeywordHit> search(String query, String tenantId, boolean globalOnly) {
        KnowledgeProperties.Retrieval config = properties.getRetrieval();
        List<String> terms = tokenize(query, config.getKeywordMaxTerms());
        if (terms.isEmpty()) {
            return List.of();
        }
        int termLimit = Math.max(1, config.getKeywordTermLimit());
        Map<String, KbChunkEntity> chunks = new LinkedHashMap<>();
        Map<String, Integer> matched = new LinkedHashMap<>();
        for (String term : terms) {
            List<KbChunkEntity> rows = queryRows(likePattern(term), tenantId, globalOnly,
                    PageRequest.of(0, termLimit));
            for (KbChunkEntity row : rows) {
                chunks.putIfAbsent(row.getChunkId(), row);
                matched.merge(row.getChunkId(), 1, Integer::sum);
            }
        }
        // 命中率按「最多 5 个 term」归一:长查询里命中 2~3 个关键词已经足够相关,
        // 不因为 term 多而被稀释到阈值以下(排序仍由命中数决定,不受影响)
        double denominator = Math.min(terms.size(), 5);
        return chunks.values().stream()
                .map(chunk -> new KeywordHit(chunk,
                        Math.min(1.0, matched.getOrDefault(chunk.getChunkId(), 0) / denominator)))
                .sorted(Comparator.comparingDouble(KeywordHit::score).reversed()
                        .thenComparing(hit -> hit.chunk().getArticleId())
                        .thenComparingInt(hit -> hit.chunk().getChunkIndex()))
                .limit(Math.max(1, config.getKeywordTopK()))
                .toList();
    }

    private List<KbChunkEntity> queryRows(String pattern, String tenantId, boolean globalOnly,
                                          PageRequest page) {
        if (globalOnly) {
            return chunkRepository.searchByTermGlobal(pattern, page);
        }
        if (tenantId != null && !tenantId.isBlank()) {
            return chunkRepository.searchByTermForTenant(pattern, tenantId, page);
        }
        return chunkRepository.searchByTerm(pattern, page);
    }

    /** 转义 LIKE 通配符,避免用户输入 {@code %} / {@code _} 扩大匹配范围 */
    private static String likePattern(String term) {
        String escaped = term.toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
        return "%" + escaped + "%";
    }

    /**
     * 查询分词:ASCII 词 + 中文 bigram,去重后截断。
     *
     * <p>package 可见,便于单测覆盖分词边界。
     */
    static List<String> tokenize(String query, int maxTerms) {
        if (query == null || query.isBlank() || maxTerms <= 0) {
            return List.of();
        }
        String normalized = query.toLowerCase(Locale.ROOT);
        LinkedHashSet<String> terms = new LinkedHashSet<>();

        Matcher ascii = ASCII_TERM.matcher(normalized);
        while (ascii.find() && terms.size() < maxTerms) {
            terms.add(ascii.group());
        }

        Matcher cjk = CJK_RUN.matcher(normalized);
        while (cjk.find() && terms.size() < maxTerms) {
            String run = cjk.group();
            if (run.length() <= 2) {
                terms.add(run);
                continue;
            }
            for (int i = 0; i + 2 <= run.length() && terms.size() < maxTerms; i++) {
                terms.add(run.substring(i, i + 2));
            }
        }

        return new ArrayList<>(terms);
    }
}
