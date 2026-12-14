package com.dolphin.identity.repo;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/** 运营人员仓储:按 API-Key 哈希查人。 */
public interface AppUserRepository extends JpaRepository<AppUserEntity, String> {

    Optional<AppUserEntity> findByApiKeyHash(String apiKeyHash);

    Optional<AppUserEntity> findByUsername(String username);
}
