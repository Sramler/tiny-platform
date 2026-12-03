package com.tiny.platform.infrastructure.scheduling.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * CHAIN 版本节点表实体（scheduling_chain_task）
 */
@Entity
@Table(name = "scheduling_chain_node")
public class SchedulingChainNode implements Serializable {
    @Column(name="node_type",nullable=false,length=16)
    private String nodeType="TASK";
    @Column(name="child_version_id")
    private Long childVersionId;
    @Column(name="control_config",columnDefinition="JSON")
    private String controlConfig;
    public String getNodeType() { return nodeType; }
    public void setNodeType(String value) { nodeType=value; }
    public Long getChildVersionId() { return childVersionId; }
    public void setChildVersionId(Long value) { childVersionId=value; }
    public String getControlConfig() { return controlConfig; }
    public void setControlConfig(String value) { controlConfig=value; }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "chain_version_id", nullable = false)
    private Long chainVersionId;

    @Column(name = "tenant_id")
    private Long tenantId;

    @Column(name = "node_code", nullable = false, length = 128)
    private String nodeCode;

    @Column(name = "task_id")
    private Long taskId;

    @Column(length = 128)
    private String name;

    @Column(name = "override_params", columnDefinition = "JSON")
    private String overrideParams;

    @Column(name = "timeout_sec")
    private Integer timeoutSec;

    @Column(name = "max_retry")
    private Integer maxRetry;

    @Column(name = "parallel_group", length = 64)
    private String parallelGroup;

    @Column(columnDefinition = "JSON")
    private String meta;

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

    public String getNodeCode() {
        return nodeCode;
    }

    public void setNodeCode(String nodeCode) {
        this.nodeCode = nodeCode;
    }

    public Long getTaskId() {
        return taskId;
    }

    public void setTaskId(Long taskId) {
        this.taskId = taskId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getOverrideParams() {
        return overrideParams;
    }

    public void setOverrideParams(String overrideParams) {
        this.overrideParams = overrideParams;
    }

    public Integer getTimeoutSec() {
        return timeoutSec;
    }

    public void setTimeoutSec(Integer timeoutSec) {
        this.timeoutSec = timeoutSec;
    }

    public Integer getMaxRetry() {
        return maxRetry;
    }

    public void setMaxRetry(Integer maxRetry) {
        this.maxRetry = maxRetry;
    }

    public String getParallelGroup() {
        return parallelGroup;
    }

    public void setParallelGroup(String parallelGroup) {
        this.parallelGroup = parallelGroup;
    }

    public String getMeta() {
        return meta;
    }

    public void setMeta(String meta) {
        this.meta = meta;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
