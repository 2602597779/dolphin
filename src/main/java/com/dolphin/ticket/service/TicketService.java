package com.dolphin.ticket.service;

import com.dolphin.cluster.TicketIdGenerator;
import com.dolphin.ticket.repo.TicketEntity;
import com.dolphin.ticket.repo.TicketRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * 工单台账服务(P0 起持久化:H2 文件默认 / mysql profile 可切)。
 *
 * <p>对外 API 与骨架期一致:创建返回工单号、按号查询、状态流转;
 * 内部由 ConcurrentHashMap 换为 {@link TicketRepository},重启后台账完好。
 *
 * <p>租户隔离(阶段1):创建带归属 customerId;客户侧查询走
 * {@link #getForCustomer}/{@link #listForCustomer},非本客户的工单一律"不存在"。
 */
@Component
public class TicketService {

    /** 工单状态常量 */
    public static final String STATUS_NEW = "NEW";
    public static final String STATUS_RUNNING = "RUNNING";
    /**
     * 异步执行中(阶段 O8):受理闸门翻转后的状态——请求已受理(202),
     * 图在后台线程池执行;本轮结束落到 CLOSED/PENDING_APPROVAL/ESCALATED。
     */
    public static final String STATUS_PROCESSING = "PROCESSING";
    public static final String STATUS_PENDING_APPROVAL = "PENDING_APPROVAL";
    public static final String STATUS_CLOSED = "CLOSED";
    public static final String STATUS_ESCALATED = "ESCALATED";

    /**
     * 工单领域对象(record,对外只读)。
     *
     * @param id          工单号
     * @param rawMessage  用户原始工单文本
     * @param status      当前状态
     * @param customerId  归属客户(null = 内部渠道:告警自动开单/历史数据)
     */
    public record Ticket(String id, String rawMessage, String status, String customerId,
                         String title, String category, String subcategory, List<String> tags,
                         String channel, String assignee, String teamId, String resolutionCode,
                         int reopenCount, Integer csatScore) {

        /** 兼容旧调用(测试/内部):只关心四要素时其余字段取默认值 */
        public Ticket(String id, String rawMessage, String status, String customerId) {
            this(id, rawMessage, status, customerId, null, null, null, List.of(),
                    null, null, null, null, 0, null);
        }
    }

    private final TicketRepository repository;

    /**
     * 发号器(P0 多实例就绪:从"内联序号"抽成接口)。
     *
     * <p>工单号生成不再是本类的私有状态:单实例默认 {@link com.dolphin.cluster.LocalTicketIdGenerator}
     * (毫秒 base36 + 进程内序号,行为与改造前一致),多实例切
     * {@link com.dolphin.cluster.WorkerTicketIdGenerator} 号段隔离——本类对此无感知。
     */
    private final TicketIdGenerator idGenerator;

    public TicketService(TicketRepository repository, TicketIdGenerator idGenerator) {
        this.repository = repository;
        this.idGenerator = idGenerator;
    }

    /** 创建工单(内部渠道:告警自动开单等系统链路),返回生成的工单号 */
    public String create(String rawMessage) {
        return create(rawMessage, null);
    }

    /** 创建工单并绑定归属客户,返回生成的工单号 */
    public String create(String rawMessage, String customerId) {
        return create(rawMessage, customerId, "API", null, List.of());
    }

    /**
     * 创建工单(完整入口):渠道/标题/标签随受理落库。
     * 标题为空时按原始文本截断派生,保证列表/看板有可读标题。
     */
    public String create(String rawMessage, String customerId, String channel,
                         String title, List<String> tags) {
        String id = idGenerator.next();
        Instant now = Instant.now();
        TicketEntity entity = new TicketEntity(id, rawMessage, STATUS_NEW, customerId, now, now);
        entity.setTitle(title == null || title.isBlank() ? deriveTitle(rawMessage) : title.trim());
        entity.setChannel(channel == null || channel.isBlank() ? "API" : channel.trim());
        entity.setTags(joinTags(tags));
        repository.save(entity);
        return id;
    }

    /** 按工单号查询(内部/运营视角,不看归属) */
    public Optional<Ticket> get(String id) {
        return repository.findById(id).map(TicketService::toDomain);
    }

    /**
     * 客户侧查询:只可见本客户的工单,他人工单一律 empty(404 语义,不泄露存在性)。
     * customerId 为 null 表示内部渠道直调(如单测),此时退化为全量可见。
     */
    public Optional<Ticket> getForCustomer(String id, String customerId) {
        if (customerId == null) {
            return get(id);
        }
        return repository.findByIdAndCustomerId(id, customerId).map(TicketService::toDomain);
    }

    /** 客户侧工单列表(新→旧);status 为 null/空表示全部 */
    public List<Ticket> listForCustomer(String customerId, String status, int limit) {
        Pageable pageable = PageRequest.of(0, Math.max(1, Math.min(limit, 100)));
        boolean allStatus = status == null || status.isBlank();
        List<TicketEntity> entities;
        if (customerId == null) {
            // 内部渠道直调(单测/运营):全量视角
            entities = allStatus
                    ? repository.findAllByOrderByCreatedAtDesc(pageable)
                    : repository.findByStatusOrderByCreatedAtDesc(status, pageable);
        } else {
            entities = repository.findByCustomer(customerId, allStatus ? null : status, pageable);
        }
        return entities.stream().map(TicketService::toDomain).toList();
    }

    /**
     * 运营 team 视角查询:本 team 的工单 + 未指派 team 的共享工单;
     * 跨 team 已指派工单返回 empty(上层按 404 处理,不泄露存在性)。
     *
     * @param teamId 运营所属 team;null/空表示只看共享(未指派)工单
     */
    public Optional<Ticket> getForTeam(String id, String teamId) {
        Optional<TicketEntity> found = (teamId == null || teamId.isBlank())
                ? repository.findByIdAndTeamIdIsNull(id)
                : repository.findByIdVisibleToTeam(id, teamId);
        return found.map(TicketService::toDomain);
    }

    /** 运营 team 列表(新→旧):本 team + 未指派共享工单;status 为 null/空表示全部 */
    public List<Ticket> listForTeam(String teamId, String status, int limit) {
        Pageable pageable = PageRequest.of(0, Math.max(1, Math.min(limit, 100)));
        boolean allStatus = status == null || status.isBlank();
        List<TicketEntity> entities;
        if (teamId == null || teamId.isBlank()) {
            entities = allStatus
                    ? repository.findByTeamIdIsNullOrderByCreatedAtDesc(pageable)
                    : repository.findByTeamIdIsNullAndStatusOrderByCreatedAtDesc(status, pageable);
        } else if (allStatus) {
            entities = repository.findVisibleToTeam(teamId, pageable);
        } else {
            entities = repository.findVisibleToTeamAndStatus(teamId, status, pageable);
        }
        return entities.stream().map(TicketService::toDomain).toList();
    }

    /** 更新工单优先级(分诊结论落库;工单不存在时静默忽略) */
    public void updatePriority(String id, String priority) {
        repository.findById(id).ifPresent(e -> {
            e.setPriority(priority);
            e.setUpdatedAt(Instant.now());
            repository.save(e);
        });
    }

    /** 分诊分类落库:category=type(故障/咨询),subcategory=product(产品线) */
    public void updateClassification(String id, String category, String subcategory) {
        repository.findById(id).ifPresent(e -> {
            e.setCategory(blankToNull(category));
            e.setSubcategory(blankToNull(subcategory));
            e.setUpdatedAt(Instant.now());
            repository.save(e);
        });
    }

    /** 指派处理人/团队(teamId 为 null 时保留原团队) */
    public void assign(String id, String assignee, String teamId) {
        repository.findById(id).ifPresent(e -> {
            e.setAssignee(blankToNull(assignee));
            if (teamId != null) {
                e.setTeamId(blankToNull(teamId));
            }
            e.setUpdatedAt(Instant.now());
            repository.save(e);
        });
    }

    /** 覆盖工单标签(去重、去空、逗号分隔落库) */
    public void updateTags(String id, List<String> tags) {
        repository.findById(id).ifPresent(e -> {
            e.setTags(joinTags(tags));
            e.setUpdatedAt(Instant.now());
            repository.save(e);
        });
    }

    /** 客户满意度评价(1~5,调用方负责校验范围与结单状态) */
    public void recordCsat(String id, int score) {
        repository.findById(id).ifPresent(e -> {
            e.setCsatScore(score);
            e.setUpdatedAt(Instant.now());
            repository.save(e);
        });
    }

    /** 人工结单前写入解决码(自动结单由 updateStatus 兜底写 AUTO) */
    public void setResolutionCode(String id, String code) {
        repository.findById(id).ifPresent(e -> {
            e.setResolutionCode(blankToNull(code));
            e.setUpdatedAt(Instant.now());
            repository.save(e);
        });
    }

    /**
     * 暂停 SLA 计时(等待客户补充/第三方处理)。返回 false 表示工单不存在或已在暂停中。
     */
    @Transactional
    public boolean pauseSla(String id) {
        return repository.pauseSla(id, Instant.now()) > 0;
    }

    /**
     * 恢复 SLA 计时:把本次暂停时长累加进累计暂停秒数。返回 false 表示未处于暂停态。
     */
    @Transactional
    public boolean resumeSla(String id) {
        Instant now = Instant.now();
        return repository.findById(id)
                .filter(e -> e.getSlaPausedAt() != null)
                .map(e -> {
                    long seconds = Math.max(0, Duration.between(e.getSlaPausedAt(), now).getSeconds());
                    return repository.resumeSla(id, seconds, now) > 0;
                })
                .orElse(false);
    }

    /**
     * 条件状态流转(阶段 O8 受理闸门):仅当工单当前状态等于 {@code expected} 时才落到 {@code target}。
     *
     * <p>返回 false 表示状态已被并发受理或流程改变,调用方应拒绝(409 语义)。
     * 单条 UPDATE 的原子性即互斥语义:同一工单的并发受理只有一个赢家,
     * 天然多实例安全——取代进程内锁(TicketLockRegistry,O1)的串行化职责。
     */
    @Transactional
    public boolean tryTransition(String id, String expected, String target) {
        return repository.transitionStatusIf(id, expected, target, Instant.now()) > 0;
    }

    /** 更新工单状态(工单不存在时静默忽略);结单落 closed_at 戳,重开清空(再次结单重新计时) */
    public void updateStatus(String id, String status) {
        repository.findById(id).ifPresent(e -> {
            boolean reopening = STATUS_CLOSED.equals(e.getStatus()) && !STATUS_CLOSED.equals(status);
            e.setStatus(status);
            Instant now = Instant.now();
            e.setUpdatedAt(now);
            if (reopening) {
                e.setReopenCount((e.getReopenCount() == null ? 0 : e.getReopenCount()) + 1);
            }
            if (STATUS_CLOSED.equals(status)) {
                // 首次结单时间戳为 MTTR 统计口径;重复置 CLOSED 保持首戳不变
                if (e.getClosedAt() == null) {
                    e.setClosedAt(now);
                }
                // 未显式写解决码时按自动结单兜底;人工结单会先 setResolutionCode 覆盖
                if (e.getResolutionCode() == null) {
                    e.setResolutionCode("AUTO");
                }
            } else if (e.getClosedAt() != null) {
                // 重开(如质检驳回转 ESCALATED/人工重处理):清空结单时间
                e.setClosedAt(null);
            }
            repository.save(e);
        });
    }

    private static Ticket toDomain(TicketEntity e) {
        return new Ticket(e.getId(), e.getRawMessage(), e.getStatus(), e.getCustomerId(),
                e.getTitle(), e.getCategory(), e.getSubcategory(), splitTags(e.getTags()),
                e.getChannel(), e.getAssignee(), e.getTeamId(), e.getResolutionCode(),
                e.getReopenCount() == null ? 0 : e.getReopenCount(), e.getCsatScore());
    }

    private static String deriveTitle(String rawMessage) {
        if (rawMessage == null || rawMessage.isBlank()) {
            return null;
        }
        String oneLine = rawMessage.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= 60 ? oneLine : oneLine.substring(0, 60) + "...";
    }

    private static String joinTags(List<String> tags) {
        if (tags == null || tags.isEmpty()) {
            return null;
        }
        String joined = tags.stream()
                .filter(tag -> tag != null && !tag.isBlank())
                .map(String::trim)
                .distinct()
                .collect(Collectors.joining(","));
        return joined.isBlank() ? null : joined;
    }

    private static List<String> splitTags(String tags) {
        if (tags == null || tags.isBlank()) {
            return List.of();
        }
        return Arrays.stream(tags.split(","))
                .map(String::trim)
                .filter(tag -> !tag.isEmpty())
                .toList();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
