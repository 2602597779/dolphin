package com.dolphin.ticket.auth;

import com.dolphin.identity.ForbiddenException;
import com.dolphin.identity.NotFoundException;
import com.dolphin.identity.Principal;
import com.dolphin.identity.Role;
import com.dolphin.ticket.service.HumanTicketPool;
import com.dolphin.ticket.service.TicketService;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * 资源级授权:角色管"能不能做这个动作",这里管"能不能对这张单/这个任务做"。
 *
 * <p>数据范围(Phase 2):
 * <ul>
 *   <li>ADMIN / SYSTEM:全量;</li>
 *   <li>CUSTOMER:仅本租户;</li>
 *   <li>运营(AGENT/APPROVER/VIEWER):本 team 的工单 + 未指派 team 的共享工单;
 *       跨 team 已指派工单一律 404(不泄露存在性);无 team 的运营只看共享工单。</li>
 * </ul>
 */
@Component
public class AuthorizationService {

    private final TicketService ticketService;

    public AuthorizationService(TicketService ticketService) {
        this.ticketService = ticketService;
    }

    /** 按主体解析可见工单;不可见返回 empty,调用方统一转 404 */
    public Optional<TicketService.Ticket> visibleTicket(Principal principal, String ticketId) {
        if (principal == null || principal.isSystem()
                || principal.role() == Role.ADMIN) {
            return ticketService.get(ticketId);
        }
        if (principal.isCustomer()) {
            return ticketService.getForCustomer(ticketId, principal.tenantId());
        }
        return ticketService.getForTeam(ticketId, principal.teamId());
    }

    /** 按主体解析可见工单列表(客户=本租户;运营=本 team + 共享;ADMIN=全量) */
    public List<TicketService.Ticket> visibleTickets(Principal principal, String status, int limit) {
        if (principal == null || principal.isSystem()
                || principal.role() == Role.ADMIN) {
            return ticketService.listForCustomer(null, status, limit);
        }
        if (principal.isCustomer()) {
            return ticketService.listForCustomer(principal.tenantId(), status, limit);
        }
        return ticketService.listForTeam(principal.teamId(), status, limit);
    }

    /** 客户只能看自己的单;运营限本 team + 共享单;SYSTEM/ADMIN 直调放行。 */
    public void requireTicketVisible(Principal principal, String ticketId) {
        if (principal == null || principal.isSystem()) {
            return;
        }
        if (visibleTicket(principal, ticketId).isEmpty()) {
            throw new NotFoundException("工单不存在: " + ticketId);
        }
    }

    /** 人工任务完结:认领人本人或 ADMIN;SYSTEM 直调放行。 */
    public void requireTaskOwnerOrAdmin(Principal principal, HumanTicketPool.HumanTask task) {
        if (principal == null || principal.isSystem() || principal.role() == Role.ADMIN) {
            return;
        }
        String owner = task.owner();
        if (!owner.equals(principal.displayName()) && !owner.equals(principal.id())) {
            throw new ForbiddenException("只能完结本人认领的任务");
        }
    }
}
