package com.dolphin.ticket.platform.repo;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ToolDefinitionRepository extends JpaRepository<ToolDefinitionEntity, String> {

    List<ToolDefinitionEntity> findAllByOrderByNameAsc();
}
