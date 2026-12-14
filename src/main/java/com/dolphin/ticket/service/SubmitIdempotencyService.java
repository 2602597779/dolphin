package com.dolphin.ticket.service;

import com.dolphin.ticket.repo.RequestIdempotencyEntity;
import com.dolphin.ticket.repo.RequestIdempotencyRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Optional;

/**
 * 提交入口幂等。
 *
 * <p>客户端自带 requestId 时:同一凭证范围内同一 requestId 只受理一次。
 * 先查已记录的直接返回首次工单号;未命中则创建后回写,并发由
 * (scope, idem_key) 唯一约束兜底——写冲突时读回胜出者的工单号。
 *
 * <p>scope 绑定凭证而非全局:不同客户使用相同 requestId 互不影响,
 * 也不会出现跨租户命中他人工单的可能。
 */
@Component
public class SubmitIdempotencyService {

    /** 内部渠道(告警自动开单/直调)的 scope */
    public static final String SCOPE_INTERNAL = "internal";

    private final RequestIdempotencyRepository repository;

    public SubmitIdempotencyService(RequestIdempotencyRepository repository) {
        this.repository = repository;
    }

    /** 提交范围:客户按租户隔离,无归属走内部渠道 */
    public static String scopeOf(String customerId) {
        return customerId == null || customerId.isBlank() ? SCOPE_INTERNAL : "customer:" + customerId;
    }

    /** 查询该请求号是否已受理,命中返回首次工单号 */
    public Optional<String> findTicket(String scope, String requestId) {
        return repository.findById(new RequestIdempotencyEntity.Key(scope, requestId))
                .map(RequestIdempotencyEntity::getTicketId);
    }

    /**
     * 记录本次受理并发返回胜出的工单号。
     *
     * <p>正常情况下返回 {@code ticketId};若并发请求已先写入(唯一约束冲突),
     * 返回先写入者的工单号,调用方据此回放首次结果、不再重复跑图。
     */
    public String recordOrGet(String scope, String requestId, String ticketId) {
        try {
            repository.saveAndFlush(
                    new RequestIdempotencyEntity(scope, requestId, ticketId, Instant.now()));
            return ticketId;
        } catch (DataIntegrityViolationException e) {
            return repository.findById(new RequestIdempotencyEntity.Key(scope, requestId))
                    .map(RequestIdempotencyEntity::getTicketId)
                    .orElse(ticketId);
        }
    }
}
