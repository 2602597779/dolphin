package com.dolphin.ticket.platform.repo;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AgentDefinitionRepository extends JpaRepository<AgentDefinitionEntity, String> {

    List<AgentDefinitionEntity> findAllByOrderByNameAsc();
}
