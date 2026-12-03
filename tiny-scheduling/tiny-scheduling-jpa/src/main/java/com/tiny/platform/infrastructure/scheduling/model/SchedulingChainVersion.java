package com.tiny.platform.infrastructure.scheduling.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * CHAIN 版本表实体（scheduling_chain_version）
 */
@Entity
@Table(name = "scheduling_chain_version")
public class SchedulingChainVersion implements Serializable {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Version
    @Column(name = "lock_version", nullable = false)
    private Long lockVersion = 0L;

    @Transient
    private String projectedDefinition;

    @Transient
    private String viewport;

    public Long getLockVersion() { return lockVersion; }
    public void setLockVersion(Long value) { lockVersion = value; }
    public String getViewport() { return viewport; }
    public void setViewport(String value) { viewport = value; }
    @com.fasterxml.jackson.annotation.JsonIgnore
    public String getStoredDefinition() { return definition; }
    public void setProjectedDefinition(String value) { projectedDefinition = value; }
    public void setStoredDefinition(String value) { definition = value; }

    @Column(name = "chain_id", nullable = false)
    private Long chainId;

    @Column(name = "tenant_id")
    private Long tenantId;

    @Column(name = "version_no", nullable = false)
    private Integer versionNo = 1;

    @Column(length = 32)
    private String status = "DRAFT";

    @Column(columnDefinition = "JSON")
    private String definition;

    @Column(name = "created_by", length = 128)
    private String createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "activated_at")
    private LocalDateTime activatedAt;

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

    public Long getChainId() {
        return chainId;
    }

    public void setChainId(Long chainId) {
        this.chainId = chainId;
    }

    @JsonProperty("recordTenantId")
    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public Integer getVersionNo() {
        return versionNo;
    }

    public void setVersionNo(Integer versionNo) {
        this.versionNo = versionNo;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getDefinition() {
        return projectedDefinition == null ? definition : projectedDefinition;
    }

    public void setDefinition(String definition) {
        this.definition = definition;
        this.projectedDefinition = null;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(String createdBy) {
        this.createdBy = createdBy;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getActivatedAt() {
        return activatedAt;
    }

    public void setActivatedAt(LocalDateTime activatedAt) {
        this.activatedAt = activatedAt;
    }
}
