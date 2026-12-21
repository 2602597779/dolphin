package com.dolphin.ticket.observability.repo;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** Agent step 仓库(表 agent_step)。 */
public interface AgentStepRepository extends JpaRepository<AgentStepEntity, Long> {

    List<AgentStepEntity> findByRunIdOrderByStepNoAsc(String runId);

    java.util.Optional<AgentStepEntity> findTopByRunIdOrderByStepNoDesc(String runId);

    List<AgentStepEntity> findByRunIdInOrderByStepNoAsc(List<String> runIds);
}
