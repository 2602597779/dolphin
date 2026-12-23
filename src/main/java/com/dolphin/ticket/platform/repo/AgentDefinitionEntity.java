package com.dolphin.ticket.platform.repo;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** Agent 定义台账(表 agent_definition)。 */
@Entity
@Table(name = "agent_definition")
public class AgentDefinitionEntity {

    @Id
    @Column(name = "name", length = 64)
    private String name;

    @Column(name = "version", nullable = false, length = 32)
    private String version;

    @Column(name = "stage", nullable = false, length = 32)
    private String stage;

    @Column(name = "description", length = 512)
    private String description;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    @Column(name = "owner", length = 64)
    private String owner;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected AgentDefinitionEntity() {
    }

    public String getName() {
        return name;
    }

    public String getVersion() {
        return version;
    }

    public String getStage() {
        return stage;
    }

    public String getDescription() {
        return description;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public String getOwner() {
        return owner;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setVersion(String version) {
        this.version = version;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public void setOwner(String owner) {
        this.owner = owner;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
