package com.dolphin.metrics;

import com.dolphin.identity.Permission;
import com.dolphin.identity.RequirePermission;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.Set;

/**
 * 运营指标 REST 接口(阶段2)。
 *
 * <p>运营侧接口:与告警 webhook、人工池同属内部网络边界,由
 * {@code @RequirePermission} 统一鉴权(运营 key 见 {@code ApiKeyAuthFilter})。
 *
 * <p>报表下钻:窗口报表支持 {@code groupBy=tenant|agent|category|channel|priority|status},
 * 并可用 {@code /tickets.csv} 导出同口径 CSV 供 Excel/BI 复核。
 */
@RestController
@RequestMapping("/api/metrics")
@RequirePermission(Permission.METRICS_READ)
public class MetricsController {

    private static final Set<String> GROUP_BY = Set.of(
            "tenant", "agent", "category", "channel", "priority", "status");

    private final MetricsService metricsService;

    public MetricsController(MetricsService metricsService) {
        this.metricsService = metricsService;
    }

    /**
     * 全量汇总:自动化结单率/人工升级率/审批触发率/质检通过率/MTTR。
     */
    @GetMapping("/summary")
    public MetricsService.Summary summary() {
        return metricsService.summary();
    }

    /**
     * 时间窗口报表:from/to 为 ISO-8601 时刻(如 2026-11-01T00:00:00Z),
     * 缺省 from=epoch、to=当前时刻;返回窗口内创建工单的状态/优先级分布、按日创建/结单曲线与 MTTR。
     * 传 groupBy 时额外返回下钻分组(创建/结单/超时/CSAT/MTTR)。
     */
    @GetMapping("/tickets")
    public ResponseEntity<?> tickets(@RequestParam(required = false) String from,
                                     @RequestParam(required = false) String to,
                                     @RequestParam(required = false) String groupBy) {
        Window window;
        try {
            window = Window.parse(from, to, groupBy);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
        if (window.invalidRange()) {
            return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                    .body(Map.of("error", "from 不能晚于 to"));
        }
        return ResponseEntity.ok(metricsService.tickets(window.from(), window.to(), window.groupBy()));
    }

    /** 同口径 CSV 导出(附件下载);未传 groupBy 时默认按 status 分组 */
    @GetMapping(value = "/tickets.csv", produces = "text/csv;charset=UTF-8")
    public ResponseEntity<?> ticketsCsv(@RequestParam(required = false) String from,
                                        @RequestParam(required = false) String to,
                                        @RequestParam(required = false) String groupBy) {
        Window window;
        try {
            window = Window.parse(from, to, groupBy == null || groupBy.isBlank() ? "status" : groupBy);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
        if (window.invalidRange()) {
            return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                    .body(Map.of("error", "from 不能晚于 to"));
        }
        String csv = metricsService.ticketsCsv(window.from(), window.to(), window.groupBy());
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"dolphin-tickets-" + window.groupBy() + ".csv\"")
                .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
                .body(csv);
    }

    /** 解析后的查询窗口;groupBy 已校验 */
    private record Window(Instant from, Instant to, String groupBy) {

        static Window parse(String from, String to, String groupBy) {
            Instant f;
            Instant t;
            try {
                f = from == null || from.isBlank() ? null : Instant.parse(from);
                t = to == null || to.isBlank() ? null : Instant.parse(to);
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException(
                        "from/to 须为 ISO-8601 时刻(如 2026-11-01T00:00:00Z)");
            }
            if (groupBy != null && !groupBy.isBlank() && !GROUP_BY.contains(groupBy)) {
                throw new IllegalArgumentException(
                        "groupBy 须为 tenant/agent/category/channel/priority/status 之一");
            }
            return new Window(f, t, groupBy == null || groupBy.isBlank() ? null : groupBy);
        }

        boolean invalidRange() {
            return from != null && to != null && from.isAfter(to);
        }
    }
}
