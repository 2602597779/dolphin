package com.dolphin.ticket.memory.repo;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface IncidentEpisodeRepository extends JpaRepository<IncidentEpisodeEntity, String> {

    List<IncidentEpisodeEntity> findTop50ByTenantIdOrderByCreatedAtDesc(String tenantId);

    List<IncidentEpisodeEntity> findTop50ByOrderByCreatedAtDesc();
}
