package com.dolphin.ticket.observability.repo;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/** Agent run 仓库(表 agent_run)。 */
public interface AgentRunRepository extends JpaRepository<AgentRunEntity, Long> {

    Optional<AgentRunEntity> findByRunId(String runId);

    List<AgentRunEntity> findByTicketIdOrderByStartedAtAsc(String ticketId);

    List<AgentRunEntity> findByParentRunIdOrderByStartedAtAsc(String parentRunId);

    List<AgentRunEntity> findTop100ByOrderByStartedAtDesc();

    List<AgentRunEntity> findTop100ByStatusOrderByStartedAtDesc(String status);
}
