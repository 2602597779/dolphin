package com.dolphin.ticket.routing;

import com.dolphin.ticket.service.TicketService;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * 确定性技能路由:按工单分类/子分类/优先级匹配静态规则,产出团队与处理人。
 *
 * <p>为什么规则先行:路由是高风险写操作(决定谁处理、是否跨团队),用可审计的显式规则
 * 比让模型自由发挥更可控。规则命中后由人工池在转人工时落指派并留痕;未命中保持未指派,
 * 继续走共享池认领。
 */
@Component
public class TicketRouter {

    private final RoutingProperties properties;
    private final TicketService ticketService;

    public TicketRouter(RoutingProperties properties, TicketService ticketService) {
        this.properties = properties;
        this.ticketService = ticketService;
    }

    /** 路由结果:团队/处理人至少一个非空 */
    public record Assignment(String teamId, String assignee) {
    }

    /** 为工单计算指派;无规则命中或开关关闭时返回 empty */
    public Optional<Assignment> route(String ticketId) {
        if (!properties.isEnabled() || ticketId == null || ticketId.isBlank()) {
            return Optional.empty();
        }
        Optional<TicketService.Ticket> found = ticketService.get(ticketId);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        TicketService.Ticket ticket = found.get();
        for (RoutingProperties.Rule rule : properties.getRules()) {
            if (matches(rule.getCategory(), ticket.category())
                    && matches(rule.getSubcategory(), ticket.subcategory())) {
                if (isBlank(rule.getTeamId()) && isBlank(rule.getAssignee())) {
                    continue;
                }
                return Optional.of(new Assignment(blankToNull(rule.getTeamId()),
                        blankToNull(rule.getAssignee())));
            }
        }
        return Optional.empty();
    }

    private static boolean matches(String expected, String actual) {
        if (isBlank(expected)) {
            return true;
        }
        return actual != null && expected.trim().equalsIgnoreCase(actual.trim());
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String blankToNull(String value) {
        return isBlank(value) ? null : value.trim();
    }
}
