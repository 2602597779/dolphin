package com.dolphin.ticket.agent.multi;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 一次多 Agent 协作的共享看板:角色产出与 handoff 按发生顺序留痕。
 *
 * <p>看板是内存对象,生命周期与一次诊断一致;持久化由 {@code AgentRunContext}
 * 的 step 轨迹承担,看板本身不做存储。
 */
public class AgentBoard {

    public record Entry(AgentRole role, String phase, String summary, String status) {
    }

    public record Handoff(AgentRole from, AgentRole to, String reason) {
    }

    private final List<Entry> entries = Collections.synchronizedList(new ArrayList<>());
    private final List<Handoff> handoffs = Collections.synchronizedList(new ArrayList<>());

    public void record(AgentRole role, String phase, String summary, String status) {
        entries.add(new Entry(role, phase, summary, status));
    }

    public void handoff(AgentRole from, AgentRole to, String reason) {
        handoffs.add(new Handoff(from, to, reason));
        record(from, "HANDOFF", "→ " + to + ": " + reason, "OK");
    }

    public List<Entry> entries() {
        synchronized (entries) {
            return List.copyOf(entries);
        }
    }

    public List<Handoff> handoffs() {
        return List.copyOf(handoffs);
    }

    /** 供审计/日志使用的单行摘要 */
    public String summary() {
        StringBuilder sb = new StringBuilder();
        for (Handoff handoff : handoffs()) {
            if (sb.length() > 0) {
                sb.append(" | ");
            }
            sb.append(handoff.from()).append("->").append(handoff.to())
                    .append("(").append(handoff.reason()).append(')');
        }
        return sb.toString();
    }
}
