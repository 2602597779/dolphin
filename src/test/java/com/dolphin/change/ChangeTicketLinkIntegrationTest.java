package com.dolphin.change;

import com.dolphin.change.repo.ChangeRequestEntity;
import com.dolphin.change.repo.ChangeRequestRepository;
import com.dolphin.ticket.api.TicketController;
import com.dolphin.ticket.service.TicketService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 变更单接入工单执行链的端到端回归。
 *
 * <p>验证:需审批写操作在人工审批前自动建变更单;工单批准/驳回同步变更状态;
 * 执行结果回写 SUCCEEDED;免审批/无动作工单不产生变更;同一动作重复准备复用同一张单。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:dolphin-change-link;DB_CLOSE_DELAY=-1",
        "dolphin.sim.restart-latency=PT0.2S",
        "dolphin.verify.poll-interval=PT0.1S",
        "dolphin.rag.vector-store-path=target/dolphin-change-link-vector-store.json"
})
@ActiveProfiles("offline")
class ChangeTicketLinkIntegrationTest {

    private static final String RESTART_MESSAGE = "ECS 服务器 i-abc123 连不上了,请帮我重启实例恢复";
    private static final String CONSULT_MESSAGE = "SLB 健康检查怎么配置";
    private static final Set<String> IN_FLIGHT = Set.of(
            TicketService.STATUS_NEW, TicketService.STATUS_RUNNING, TicketService.STATUS_PROCESSING);
    private static final long TIMEOUT_SECONDS = 60;

    @Autowired
    private TicketController ticketController;
    @Autowired
    private TicketService ticketService;
    @Autowired
    private ChangeRequestRepository changeRepository;
    @Autowired
    private ChangeService changeService;

    @Test
    void approvalCreatesAndSucceedsChange() {
        String ticketId = submit(RESTART_MESSAGE);
        awaitStatus(ticketId, TicketService.STATUS_PENDING_APPROVAL);

        // 审批中断前已自动建单:待审批、绑定来源动作与目标
        ChangeRequestEntity pending = onlyChange(ticketId);
        assertThat(pending.getStatus()).isEqualTo(ChangeRequestEntity.STATUS_PENDING_APPROVAL);
        assertThat(pending.getSourceAction()).isEqualTo("restartInstance");
        assertThat(pending.getSourceTarget()).isEqualTo("i-abc123");
        assertThat(pending.getRiskLevel()).isEqualTo(ChangeRequestEntity.RISK_MEDIUM);
        assertThat(pending.getRequestedBy()).isEqualTo("system");

        approve(ticketId, true);
        awaitStatus(ticketId, TicketService.STATUS_CLOSED);

        ChangeRequestEntity done = onlyChange(ticketId);
        assertThat(done.getStatus()).isEqualTo(ChangeRequestEntity.STATUS_SUCCEEDED);
        assertThat(done.getExecutedAt()).isNotNull();
        assertThat(done.getResult()).contains("提交");
        assertThat(done.getResult()).contains("i-abc123");
    }

    @Test
    void rejectionMarksChangeRejected() {
        String ticketId = submit(RESTART_MESSAGE);
        awaitStatus(ticketId, TicketService.STATUS_PENDING_APPROVAL);

        approve(ticketId, false);
        awaitStatus(ticketId, TicketService.STATUS_ESCALATED);

        ChangeRequestEntity rejected = onlyChange(ticketId);
        assertThat(rejected.getStatus()).isEqualTo(ChangeRequestEntity.STATUS_REJECTED);
        assertThat(rejected.getExecutedAt()).isNull();
    }

    @Test
    void consultationTicketHasNoChange() {
        String ticketId = submit(CONSULT_MESSAGE);
        awaitStatus(ticketId, TicketService.STATUS_CLOSED);

        assertThat(changeRepository.findByTicketIdOrderByIdDesc(ticketId)).isEmpty();
    }

    @Test
    void repeatedPrepareReusesActiveChangeAndTerminalAllowsNew() {
        // 无工单审批链时的幂等语义:同一工单+动作+目标的重复准备复用活跃单
        Long first = changeService.openForAction("T-X", "restartInstance", "重启实例", "i-abc123",
                "WRITE", "plan", "rollback");
        Long second = changeService.openForAction("T-X", "restartInstance", "重启实例", "i-abc123",
                "WRITE", "plan", "rollback");
        assertThat(second).isEqualTo(first);

        changeService.applyTicketDecision("T-X", true, "审批人A", "同意");
        assertThat(changeRepository.findById(first).orElseThrow().getStatus())
                .isEqualTo(ChangeRequestEntity.STATUS_APPROVED);
        // 已决策的重复回调幂等:不改写状态
        changeService.applyTicketDecision("T-X", false, "审批人B", "重复驳回");
        assertThat(changeRepository.findById(first).orElseThrow().getStatus())
                .isEqualTo(ChangeRequestEntity.STATUS_APPROVED);

        changeService.applyExecutionResult("T-X", true, "重启完成");
        assertThat(changeRepository.findById(first).orElseThrow().getStatus())
                .isEqualTo(ChangeRequestEntity.STATUS_SUCCEEDED);

        // 终态后允许为同一动作再建新单(重新执行场景)
        Long next = changeService.openForAction("T-X", "restartInstance", "重启实例", "i-abc123",
                "WRITE", "plan", "rollback");
        assertThat(next).isNotEqualTo(first);
    }

    private String submit(String message) {
        Object body = ticketController
                .submit(new TicketController.SubmitRequest(message), new MockHttpServletRequest())
                .getBody();
        assertThat(body).isInstanceOf(java.util.Map.class);
        return String.valueOf(((java.util.Map<?, ?>) body).get("ticketId"));
    }

    private void approve(String ticketId, boolean approved) {
        ticketController.approve(ticketId, new TicketController.ApproveRequest(
                approved, "link-test", approved ? "变更风险可控" : "未提供回滚验证"), new MockHttpServletRequest());
    }

    private ChangeRequestEntity onlyChange(String ticketId) {
        List<ChangeRequestEntity> rows = changeRepository.findByTicketIdOrderByIdDesc(ticketId);
        assertThat(rows).hasSize(1);
        return rows.get(0);
    }

    private void awaitStatus(String ticketId, String expected) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        String status = null;
        while (System.nanoTime() < deadline) {
            status = ticketService.get(ticketId).map(TicketService.Ticket::status).orElse(null);
            if (expected.equals(status)) {
                return;
            }
            if (status != null && !IN_FLIGHT.contains(status)) {
                break;
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("等待工单状态超时/不符 ticketId=" + ticketId
                + " expected=" + expected + " actual=" + status);
    }
}
