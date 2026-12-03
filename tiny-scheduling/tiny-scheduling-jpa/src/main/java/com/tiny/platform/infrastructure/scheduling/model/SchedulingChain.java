package com.tiny.platform.infrastructure.scheduling.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * CHAIN 主表实体（scheduling_chain）
 */
@Entity
@Table(name = "scheduling_chain")
public class SchedulingChain implements Serializable {
    @Column(name = "fixed_rate_seconds")
    private Integer fixedRateSeconds;
    public Integer getFixedRateSeconds() { return fixedRateSeconds; }
    public void setFixedRateSeconds(Integer value) { fixedRateSeconds = value; }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @jakarta.persistence.Column(name="execution_strategy", columnDefinition="varchar(32)")
    private String executionStrategy = "NEW";
    public String getExecutionStrategy() { return executionStrategy; }
    public void setExecutionStrategy(String value) { executionStrategy = value; }

    @jakarta.persistence.Column(name="misfire_strategy", columnDefinition="varchar(32)")
    private String misfireStrategy = "DO_NOTHING";
    public String getMisfireStrategy() { return misfireStrategy; }
    public void setMisfireStrategy(String value) { misfireStrategy = value; }

    @jakarta.persistence.Column(name="failure_schedule_strategy", columnDefinition="varchar(32)")
    private String failureScheduleStrategy = "CONTINUE";
    public String getFailureScheduleStrategy() { return failureScheduleStrategy; }
    public void setFailureScheduleStrategy(String value) { failureScheduleStrategy = value; }

    @jakarta.persistence.Column(name="chain_params", columnDefinition="JSON")
    private String chainParams = "{}";
    public String getChainParams() { return chainParams; }
    public void setChainParams(String value) { chainParams = value; }

    @jakarta.persistence.Column(name="parameter_strategy", columnDefinition="varchar(32)")
    private String parameterStrategy = "MERGE";
    public String getParameterStrategy() { return parameterStrategy; }
    public void setParameterStrategy(String value) { parameterStrategy = value; }

    @jakarta.persistence.Column(name="batch_date_offset", columnDefinition="int")
    private Integer batchDateOffset = 0;
    public Integer getBatchDateOffset() { return batchDateOffset; }
    public void setBatchDateOffset(Integer value) { batchDateOffset = value; }


    @Column(name = "tenant_id")
    private Long tenantId;

    @Column(length = 128)
    private String code;

    @Column(nullable = false, length = 128)
    private String name;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(nullable = false)
    private Boolean enabled = true;

    /** Cron 表达式，用于定时触发 CHAIN；持久化后支持重启从 DB 恢复至 Quartz */
    @Column(name = "cron_expression", length = 120)
    private String cronExpression;

    /** Cron 时区（如 Asia/Shanghai），为空则使用系统默认时区 */
    @Column(name = "cron_timezone", length = 64)
    private String cronTimezone;


    @Column(name = "created_by", length = 128)
    private String createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Transient
    private Long currentVersionId;
    @Transient
    private Integer currentVersionNo;
    @Transient
    private Integer draftVersionNo;

    public Integer getCurrentVersionNo() { return currentVersionNo; }
    public void setCurrentVersionNo(Integer value) { currentVersionNo = value; }
    public Integer getDraftVersionNo() { return draftVersionNo; }
    public void setDraftVersionNo(Integer value) { draftVersionNo = value; }
    public String getPublicationStatus() { return currentVersionId == null ? "UNPUBLISHED" : "PUBLISHED"; }

    @Transient
    private Boolean hasRunningRun;

    @Transient
    private Boolean hasRetryableRun;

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

    public Boolean getEnabled() {
        return enabled;
    }

    public void setEnabled(Boolean enabled) {
        this.enabled = enabled;
    }

    public String getCronExpression() {
        return cronExpression;
    }

    public void setCronExpression(String cronExpression) {
        this.cronExpression = cronExpression;
    }

    public String getCronTimezone() {
        return cronTimezone;
    }

    public void setCronTimezone(String cronTimezone) {
        this.cronTimezone = cronTimezone;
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

    public Long getCurrentVersionId() {
        return currentVersionId;
    }

    public void setCurrentVersionId(Long currentVersionId) {
        this.currentVersionId = currentVersionId;
    }

    public Boolean getHasRunningRun() {
        return hasRunningRun;
    }

    public void setHasRunningRun(Boolean hasRunningRun) {
        this.hasRunningRun = hasRunningRun;
    }

    public Boolean getHasRetryableRun() {
        return hasRetryableRun;
    }

    public void setHasRetryableRun(Boolean hasRetryableRun) {
        this.hasRetryableRun = hasRetryableRun;
    }
}
