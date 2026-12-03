package com.tiny.platform.infrastructure.scheduling.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * CHAIN 运行实例实体（scheduling_chain_run）
 */
@Entity
@Table(name = "scheduling_chain_run")
public class SchedulingChainRun implements Serializable {
    @Column(name="authorization_parent_id",length=36)
    private String authorizationParentId;
    @Column(name="authorization_subject_id")
    private Long authorizationSubjectId;
    @com.fasterxml.jackson.annotation.JsonIgnore
    public String getAuthorizationParentId(){return authorizationParentId;}
    public void setAuthorizationParentId(String value){authorizationParentId=value;}
    @com.fasterxml.jackson.annotation.JsonIgnore
    public Long getAuthorizationSubjectId(){return authorizationSubjectId;}
    public void setAuthorizationSubjectId(Long value){authorizationSubjectId=value;}

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Version
    @Column(name="lock_version", nullable=false)
    private Long lockVersion = 0L;
    public String getRevision(){return lockVersion.toString();}
    @Column(name="failure_schedule_handled", nullable=false)
    private boolean failureScheduleHandled;
    public boolean isFailureScheduleHandled() { return failureScheduleHandled; }
    public void setFailureScheduleHandled(boolean value) { failureScheduleHandled=value; }
    @jakarta.persistence.Column(name="chain_params_snapshot", columnDefinition="JSON")
    private String chainParamsSnapshot = "{}";
    public String getChainParamsSnapshot() { return chainParamsSnapshot; }
    public void setChainParamsSnapshot(String value) { chainParamsSnapshot = value; }

    @jakarta.persistence.Column(name="failure_schedule_strategy_snapshot", columnDefinition="varchar(32)")
    private String failureScheduleStrategySnapshot = "CONTINUE";
    public String getFailureScheduleStrategySnapshot() { return failureScheduleStrategySnapshot; }
    public void setFailureScheduleStrategySnapshot(String value) { failureScheduleStrategySnapshot = value; }

    @jakarta.persistence.Column(name="batch_date", columnDefinition="date")
    private java.time.LocalDate batchDate;
    public java.time.LocalDate getBatchDate() { return batchDate; }
    public void setBatchDate(java.time.LocalDate value) { batchDate = value; }


    @Column(name = "chain_id", nullable = false)
    private Long chainId;

    @Column(name = "chain_version_id")
    private Long chainVersionId;

    @Column(name = "run_no", length = 128)
    private String runNo;

    @Column(name = "tenant_id")
    private Long tenantId;

    @Column(name = "trigger_type", length = 32)
    private String triggerType = "MANUAL";

    @Column(name = "triggered_by", length = 128)
    private String triggeredBy;

    @Column(length = 32)
    private String status = "SCHEDULED";

    @Column(name = "start_time")
    private LocalDateTime startTime;

    @Column(name = "end_time")
    private LocalDateTime endTime;

    @Column(columnDefinition = "JSON")
    private String metrics;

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

    public Long getChainId() {
        return chainId;
    }

    public void setChainId(Long chainId) {
        this.chainId = chainId;
    }

    public Long getChainVersionId() {
        return chainVersionId;
    }

    public void setChainVersionId(Long chainVersionId) {
        this.chainVersionId = chainVersionId;
    }

    public String getRunNo() {
        return runNo;
    }

    public void setRunNo(String runNo) {
        this.runNo = runNo;
    }

    @JsonProperty("recordTenantId")
    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public String getTriggerType() {
        return triggerType;
    }

    public void setTriggerType(String triggerType) {
        this.triggerType = triggerType;
    }

    public String getTriggeredBy() {
        return triggeredBy;
    }

    public void setTriggeredBy(String triggeredBy) {
        this.triggeredBy = triggeredBy;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public LocalDateTime getStartTime() {
        return startTime;
    }

    public void setStartTime(LocalDateTime startTime) {
        this.startTime = startTime;
    }

    public LocalDateTime getEndTime() {
        return endTime;
    }

    public void setEndTime(LocalDateTime endTime) {
        this.endTime = endTime;
    }

    public String getMetrics() {
        return metrics;
    }

    public void setMetrics(String metrics) {
        this.metrics = metrics;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
