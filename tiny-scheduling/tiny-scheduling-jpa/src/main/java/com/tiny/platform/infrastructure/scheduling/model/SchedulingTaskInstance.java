package com.tiny.platform.infrastructure.scheduling.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 任务实例实体（scheduling_task_instance）
 */
@Entity
@Table(name = "scheduling_task_instance")
public class SchedulingTaskInstance implements Serializable {
    @Column(name="authorization_delegation_id",length=36)
    private String authorizationDelegationId;
    @Column(name="authorization_subject_id")
    private Long authorizationSubjectId;
    @Transient
    private volatile com.tiny.platform.infrastructure.scheduling.model.SchedulingExecutionLeaseReference executionLease;
    @jakarta.persistence.Transient
    private volatile Long physicalExecutionEpoch;
    public Long getPhysicalExecutionEpoch(){return physicalExecutionEpoch;}
    public void setPhysicalExecutionEpoch(Long value){physicalExecutionEpoch=value;}

    @com.fasterxml.jackson.annotation.JsonIgnore
    public String getAuthorizationDelegationId(){return authorizationDelegationId;}
    public void setAuthorizationDelegationId(String value){authorizationDelegationId=value;}
    @com.fasterxml.jackson.annotation.JsonIgnore
    public Long getAuthorizationSubjectId(){return authorizationSubjectId;}
    public void setAuthorizationSubjectId(Long value){authorizationSubjectId=value;}
    @com.fasterxml.jackson.annotation.JsonIgnore
    public SchedulingExecutionLeaseReference getExecutionLease(){return executionLease;}
    public void setExecutionLease(SchedulingExecutionLeaseReference value){executionLease=value;}
    @Column(name="node_type",nullable=false,length=16)
    private String nodeType="TASK";
    @Column(name="child_run_id")
    private Long childRunId;
    @Transient
    private Long childChainId;
    public Long getChildChainId() { return childChainId; }
    public void setChildChainId(Long value) { childChainId=value; }
    public String getNodeType() { return nodeType; }
    public void setNodeType(String value) { nodeType=value; }
    public Long getChildRunId() { return childRunId; }
    public void setChildRunId(Long value) { childRunId=value; }
    @Column(name="trigger_type",length=32)
    private String triggerType;
    public String getTriggerType() { return triggerType; }
    public void setTriggerType(String triggerType) { this.triggerType=triggerType; }

    @Column(name="command_revision",nullable=false,insertable=false,updatable=false)
    private Long commandRevision=0L;
    public String getCommandRevision(){return commandRevision==null?"0":commandRevision.toString();}
    @Column(name="dispatch_state",insertable=false,updatable=false)
    private String dispatchState="READY";
    @Column(name="dispatch_reason",insertable=false,updatable=false)
    private String dispatchReason;
    @Column(name="dispatch_revision",insertable=false,updatable=false)
    private Long dispatchRevision=0L;
    @Column(name="dispatch_attempts",insertable=false,updatable=false)
    private Integer dispatchAttempts=0;
    @Column(name="dispatch_next_at",insertable=false,updatable=false)
    private LocalDateTime dispatchNextAt;
    public String getDispatchState(){return dispatchState;}
    public String getDispatchReason(){return dispatchReason;}
    public String getDispatchRevision(){return dispatchRevision==null?"0":dispatchRevision.toString();}
    public Integer getDispatchAttempts(){return dispatchAttempts;}
    public LocalDateTime getDispatchNextAt(){return dispatchNextAt;}
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "execution_active", insertable = false, updatable = false)
    private boolean executionActive;
    public boolean isExecutionActive() { return executionActive; }
    @Column(name = "cover_requested", insertable = false, updatable = false)
    private boolean coverRequested;
    public boolean isCoverRequested() { return coverRequested; }

    @Column(name = "chain_run_id")
    private Long chainRunId;

    @Column(name = "chain_id")
    private Long chainId;

    @Column(name = "chain_version_id")
    private Long chainVersionId;

    @Column(name = "node_code", length = 128)
    private String nodeCode;

    @Column(name = "concurrency_key", length = 128)
    private String concurrencyKey;

    @Column(name = "task_id")
    private Long taskId;

    @Column(name = "tenant_id")
    private Long tenantId;

    @Column(name = "attempt_no")
    private Integer attemptNo = 1;

    @Column(length = 32)
    private String status = "PENDING"; // PENDING/RESERVED/RUNNING/SUCCESS/FAILED/SKIPPED/PAUSED/CANCELLED

    @Column(name = "scheduled_at")
    private LocalDateTime scheduledAt;

    @Column(name = "locked_by", length = 128)
    private String lockedBy;
    @Column(name = "routed_worker_id", length = 128)
    private String routedWorkerId;
    public String getRoutedWorkerId() { return routedWorkerId; }
    public void setRoutedWorkerId(String value) { routedWorkerId = value; }

    @Column(name = "lock_time")
    private LocalDateTime lockTime;

    @Column(name = "next_retry_at")
    private LocalDateTime nextRetryAt;

    @Column(columnDefinition = "JSON")
    private String params;

    @Column(name = "execution_snapshot", columnDefinition = "JSON")
    private String executionSnapshot;

    @com.fasterxml.jackson.annotation.JsonIgnore
    @Column(name = "origin_traceparent", length = 55, updatable = false)
    private String originTraceparent;

    public String getOriginTraceparent() {
        return originTraceparent;
    }

    public void setOriginTraceparent(String originTraceparent) {
        this.originTraceparent = originTraceparent;
    }

    @Column(columnDefinition = "JSON")
    private String result;

    /** 最近一次失败原因（如 TIMEOUT:...），仅失败/超时写入；与 result 分离，避免误伤正常返回值 */
    @Column(name = "error_message", length = 512)
    private String errorMessage;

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

    public Long getChainRunId() {
        return chainRunId;
    }

    public void setChainRunId(Long chainRunId) {
        this.chainRunId = chainRunId;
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

    public String getNodeCode() {
        return nodeCode;
    }

    public void setNodeCode(String nodeCode) {
        this.nodeCode = nodeCode;
    }

    public String getConcurrencyKey() {
        return concurrencyKey;
    }

    public void setConcurrencyKey(String concurrencyKey) {
        this.concurrencyKey = concurrencyKey;
    }

    public Long getTaskId() {
        return taskId;
    }

    public void setTaskId(Long taskId) {
        this.taskId = taskId;
    }

    @JsonProperty("recordTenantId")
    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public Integer getAttemptNo() {
        return attemptNo;
    }

    public void setAttemptNo(Integer attemptNo) {
        this.attemptNo = attemptNo;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public LocalDateTime getScheduledAt() {
        return scheduledAt;
    }

    public void setScheduledAt(LocalDateTime scheduledAt) {
        this.scheduledAt = scheduledAt;
    }

    public String getLockedBy() {
        return lockedBy;
    }

    public void setLockedBy(String lockedBy) {
        this.lockedBy = lockedBy;
    }

    public LocalDateTime getLockTime() {
        return lockTime;
    }

    public void setLockTime(LocalDateTime lockTime) {
        this.lockTime = lockTime;
    }

    public LocalDateTime getNextRetryAt() {
        return nextRetryAt;
    }

    public void setNextRetryAt(LocalDateTime nextRetryAt) {
        this.nextRetryAt = nextRetryAt;
    }

    public String getParams() {
        return params;
    }

    public void setParams(String params) {
        this.params = params;
    }

    public String getResult() {
        return result;
    }

    public void setResult(String result) {
        this.result = result;
    }

    public String getExecutionSnapshot() {
        return executionSnapshot;
    }

    public void setExecutionSnapshot(String executionSnapshot) {
        this.executionSnapshot = executionSnapshot;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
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
