package com.tiny.platform.infrastructure.scheduling.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 任务定义实体（scheduling_task）
 */
@Entity
@Table(
        name = "scheduling_task",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_scheduling_task_tenant_code", columnNames = {"tenant_id", "code"})
        }
)
public class SchedulingTask implements Serializable {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "schedule_type", length = 32, nullable = false)
    private String scheduleType = "CRON";
    @Column(name = "auto_schedule_enabled", nullable = false)
    private Boolean autoScheduleEnabled = false;
    public Boolean getAutoScheduleEnabled() { return autoScheduleEnabled; }
    public void setAutoScheduleEnabled(Boolean value) { autoScheduleEnabled = value; }
    public String getScheduleType() { return scheduleType; }
    public void setScheduleType(String value) { scheduleType = value; }
    @Column(name = "schedule_config", length = 128, nullable = false)
    private String scheduleConfig = "";
    public String getScheduleConfig() { return scheduleConfig; }
    public void setScheduleConfig(String value) { scheduleConfig = value; }
    @Column(name = "schedule_timezone", length = 64, nullable = false)
    private String scheduleTimezone = "Asia/Shanghai";
    public String getScheduleTimezone() { return scheduleTimezone; }
    public void setScheduleTimezone(String value) { scheduleTimezone = value; }
    @Column(name = "misfire_strategy", length = 32, nullable = false)
    private String misfireStrategy = "DO_NOTHING";
    public String getMisfireStrategy() { return misfireStrategy; }
    public void setMisfireStrategy(String value) { misfireStrategy = value; }
    @Column(name = "next_trigger_at")
    private LocalDateTime nextTriggerAt;
    public LocalDateTime getNextTriggerAt() { return nextTriggerAt; }
    public void setNextTriggerAt(LocalDateTime value) { nextTriggerAt = value; }

    @Column(name = "tenant_id")
    private Long tenantId;

    @Column(name = "type_id")
    private Long typeId;

    @Column(length = 255)
    private String executor;
    @Column(name = "block_strategy", length = 16, nullable = false)
    private String blockStrategy = "WAIT";
    @Column(name = "route_strategy", length = 32, nullable = false)
    private String routeStrategy = "FIRST";
    public String getRouteStrategy() { return routeStrategy; }
    public void setRouteStrategy(String value) { routeStrategy = value; }
    public String getBlockStrategy() { return blockStrategy; }
    public void setBlockStrategy(String value) { blockStrategy = value; }

    @Column(name = "param_schema", columnDefinition = "JSON")
    private String paramSchema;

    public String getExecutor() { return executor; }
    public void setExecutor(String executor) { this.executor = executor; }
    public String getParamSchema() { return paramSchema; }
    public void setParamSchema(String paramSchema) { this.paramSchema = paramSchema; }

    @Column(length = 128)
    private String code;

    @Column(nullable = false, length = 128)
    private String name;

    @Column(columnDefinition = "TEXT")
    private String description;

    /** 业务负责人，仅用于展示与联系；不参与数据权限判定。 */
    @Column(length = 128)
    private String owner;

    public String getOwner() { return owner; }
    public void setOwner(String owner) { this.owner = owner; }

    @Column(columnDefinition = "JSON")
    private String params;

    @Column(name = "timeout_sec")
    private Integer timeoutSec;

    @Column(name = "max_retry")
    private Integer maxRetry = 0;

    @Column(name = "retry_policy", columnDefinition = "JSON")
    private String retryPolicy;

    @Column(name = "concurrency_policy", length = 32)
    private String concurrencyPolicy = "PARALLEL";

    @Column(nullable = false)
    private Boolean enabled = true;

    @Column(name = "created_by", length = 128)
    private String createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    // Getters and Setters
    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    @JsonProperty("recordTenantId")
    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public Long getTypeId() {
        return typeId;
    }

    public void setTypeId(Long typeId) {
        this.typeId = typeId;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getParams() {
        return params;
    }

    public void setParams(String params) {
        this.params = params;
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

    public String getRetryPolicy() {
        return retryPolicy;
    }

    public void setRetryPolicy(String retryPolicy) {
        this.retryPolicy = retryPolicy;
    }

    public String getConcurrencyPolicy() {
        return concurrencyPolicy;
    }

    public void setConcurrencyPolicy(String concurrencyPolicy) {
        this.concurrencyPolicy = concurrencyPolicy;
    }

    public Boolean getEnabled() {
        return enabled;
    }

    public void setEnabled(Boolean enabled) {
        this.enabled = enabled;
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

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
