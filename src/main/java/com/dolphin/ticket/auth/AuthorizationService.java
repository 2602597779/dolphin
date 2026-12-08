package com.dolphin.ticket.auth;

import com.dolphin.identity.ForbiddenException;
import com.dolphin.identity.NotFoundException;
import com.dolphin.identity.Principal;
import com.dolphin.identity.Role;
import com.dolphin.ticket.service.HumanTicketPool;
import com.dolphin.ticket.service.TicketService;
import org.springframework.stereotype.Component;

/**
 * 资源级授权:角色管"能不能做这个动作",这里管"能不能对这张单/这个任务做"。
 *
 * <p>客户侧不可见一律返回 404(不泄露存在性);运营侧角色不足由拦截器返回 403,
 * 本类只处理归属(认领人本人或 ADMIN 才能完结)。
 */
@Component
public class AuthorizationService {

    private final TicketService ticketService;

    public AuthorizationService(TicketService ticketService) {
        this.ticketService = ticketService;
    }

    /** 客户只能看自己的单;运营可看任意单;SYSTEM 直调放行。 */
    public void requireTicketVisible(Principal principal, String ticketId) {
        if (principal == null || principal.isSystem()) {
            return;
        }
        String customerId = principal.isCustomer() ? principal.tenantId() : null;
        if (ticketService.getForCustomer(ticketId, customerId).isEmpty()) {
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
