package com.tiny.platform.infrastructure.scheduling.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * CHAIN 边表实体（scheduling_chain_edge）
 */
@Entity
@Table(name = "scheduling_chain_edge")
public class SchedulingChainEdge implements Serializable {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "chain_version_id", nullable = false)
    private Long chainVersionId;

    @Column(name = "tenant_id")
    private Long tenantId;

    @Column(name = "from_node_code", nullable = false, length = 128)
    private String fromNodeCode;

    @Column(name = "to_node_code", nullable = false, length = 128)
    private String toNodeCode;

    @Column(name = "`condition`", columnDefinition = "JSON")
    private String condition;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }

    // Getters and Setters
    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getChainVersionId() {
        return chainVersionId;
    }

    public void setChainVersionId(Long chainVersionId) {
        this.chainVersionId = chainVersionId;
    }

    @JsonProperty("recordTenantId")
    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public String getFromNodeCode() {
        return fromNodeCode;
    }

    public void setFromNodeCode(String fromNodeCode) {
        this.fromNodeCode = fromNodeCode;
    }

    public String getToNodeCode() {
        return toNodeCode;
    }

    public void setToNodeCode(String toNodeCode) {
        this.toNodeCode = toNodeCode;
    }

    public String getCondition() {
        return condition;
    }

    public void setCondition(String condition) {
        this.condition = condition;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
