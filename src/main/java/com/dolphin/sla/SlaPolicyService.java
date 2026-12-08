package com.dolphin.sla;

import com.dolphin.sla.repo.SlaPolicyEntity;
import com.dolphin.sla.repo.SlaPolicyRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * SLA 策略解析与维护:把「租户 + 优先级 → 响应/解决时限」做成可配置数据。
 *
 * <p>解析优先级(高 → 低):
 * <ol>
 *   <li>租户覆盖行({@code scope_key=租户ID});</li>
 *   <li>全局默认行({@code scope_key='*'});</li>
 *   <li>{@code dolphin.sla.response/resolve} 配置(存量部署零迁移即可用)。</li>
 * </ol>
 *
 * <p>巡检每轮调用一次 {@link #load()} 拿到快照,循环内不再查库:
 * 一轮扫描用同一份策略,避免扫描途中配置变更导致同一批工单口径不一致。
 */
@Service
public class SlaPolicyService {

    private static final Set<String> VALID_PRIORITIES =
            Set.of(SlaPriorityRules.P1, SlaPriorityRules.P2, SlaPriorityRules.P3, SlaPriorityRules.P4);

    private final SlaPolicyRepository repository;
    private final SlaProperties properties;
    private final Clock clock;

    public SlaPolicyService(SlaPolicyRepository repository, SlaProperties properties, Clock clock) {
        this.repository = repository;
        this.properties = properties;
        this.clock = clock;
    }

    /** 生效时限 + 来源(便于审计/排障:这条时限到底来自租户、全局还是配置文件) */
    public record Limits(Duration response, Duration resolve, String source) {
    }

    /** 策略快照:巡检一轮只加载一次 */
    public static final class PolicySet {

        private final Map<String, SlaPolicyEntity> byScopePriority;
        private final SlaProperties properties;

        private PolicySet(Map<String, SlaPolicyEntity> byScopePriority, SlaProperties properties) {
            this.byScopePriority = byScopePriority;
            this.properties = properties;
        }

        public Limits limits(String tenantId, String priority) {
            String p = priority == null || priority.isBlank() ? SlaPriorityRules.P3 : priority;
            SlaPolicyEntity tenant = tenantId == null || tenantId.isBlank()
                    ? null : byScopePriority.get(key(tenantId, p));
            if (tenant != null) {
                return new Limits(Duration.ofMinutes(tenant.getResponseMinutes()),
                        Duration.ofMinutes(tenant.getResolveMinutes()), "TENANT");
            }
            SlaPolicyEntity global = byScopePriority.get(key(SlaPolicyEntity.GLOBAL_SCOPE, p));
            if (global != null) {
                return new Limits(Duration.ofMinutes(global.getResponseMinutes()),
                        Duration.ofMinutes(global.getResolveMinutes()), "GLOBAL");
            }
            return new Limits(properties.responseOf(p), properties.resolveOf(p), "CONFIG");
        }

        private static String key(String scope, String priority) {
            return scope + "|" + priority;
        }
    }

    /** 运营配置视图(对外只读;id 用于前端定位,scopeKey='*' 为全局) */
    public record PolicyView(Long id, String scopeKey, String priority, int responseMinutes,
                             int resolveMinutes, boolean enabled, String updatedAt) {
    }

    /** 加载启用策略快照 */
    public PolicySet load() {
        Map<String, SlaPolicyEntity> map = new HashMap<>();
        for (SlaPolicyEntity e : repository.findByEnabledTrue()) {
            map.put(e.getScopeKey() + "|" + e.getPriority(), e);
        }
        return new PolicySet(map, properties);
    }

    /** 全量策略列表(含停用行),按 scope/priority 排序 */
    public List<PolicyView> list() {
        return repository.findAllByOrderByScopeKeyAscPriorityAsc().stream()
                .map(SlaPolicyService::toView)
                .toList();
    }

    /**
     * 新增或更新一条策略(scopeKey 空 → 全局默认 '*'）。
     *
     * @throws IllegalArgumentException 优先级非法或时限非正数
     */
    @Transactional
    public PolicyView upsert(String scopeKey, String priority, int responseMinutes,
                             int resolveMinutes, boolean enabled) {
        String scope = scopeKey == null || scopeKey.isBlank()
                ? SlaPolicyEntity.GLOBAL_SCOPE : scopeKey.trim();
        if (!VALID_PRIORITIES.contains(priority)) {
            throw new IllegalArgumentException("priority 须为 P1/P2/P3/P4");
        }
        if (responseMinutes <= 0 || resolveMinutes <= 0) {
            throw new IllegalArgumentException("response/resolve 时限必须为正整数分钟");
        }
        Instant now = clock.instant();
        SlaPolicyEntity entity = repository.findByScopeKeyAndPriority(scope, priority)
                .orElseGet(() -> new SlaPolicyEntity(scope, priority, responseMinutes,
                        resolveMinutes, enabled, now));
        entity.update(responseMinutes, resolveMinutes, enabled, now);
        return toView(repository.save(entity));
    }

    private static PolicyView toView(SlaPolicyEntity e) {
        return new PolicyView(e.getId(), e.getScopeKey(), e.getPriority(),
                e.getResponseMinutes(), e.getResolveMinutes(), e.isEnabled(),
                e.getUpdatedAt() == null ? null : e.getUpdatedAt().toString());
    }
}
