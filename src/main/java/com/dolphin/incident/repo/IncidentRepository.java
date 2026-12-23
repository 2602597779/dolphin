package com.dolphin.incident.repo;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface IncidentRepository extends JpaRepository<IncidentEntity, String> {

    Optional<IncidentEntity> findFirstByDedupeKeyAndStatusNotOrderByStartedAtDesc(
            String dedupeKey, String status);

    List<IncidentEntity> findAllByOrderByStartedAtDesc(Pageable pageable);

    List<IncidentEntity> findByStatusOrderByStartedAtDesc(String status, Pageable pageable);

    long countByStatus(String status);
}
