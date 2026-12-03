package com.tiny.platform.infrastructure.auth.role.domain;

import com.tiny.platform.accesscontrol.domain.model.RoleCodeView;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;

import java.io.Serializable;
import java.time.LocalDateTime;

@Entity
@Table(name = "role",
    uniqueConstraints = {
        @UniqueConstraint(name = "uk_role_tenant_code", columnNames = {"tenant_id", "code"}),
        @UniqueConstraint(name = "uk_role_tenant_name", columnNames = {"tenant_id", "name"})
    }
)
public class Role implements Serializable, RoleCodeView {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = true)
    private Long tenantId;

    @Column(name = "role_level", nullable = false, length = 16)
    private String roleLevel = "TENANT"; // 模板层级：PLATFORM/TENANT，见 Phase1 技术设计 §4.4

    @Column(nullable = false, length = 50)
    private String code; // 权限标识：例如 ROLE_TENANT_ADMIN / ROLE_PLATFORM_ADMIN

    @Column(nullable = false, length = 50)
    private String name; // 展示名称：管理员

    @Column(nullable = false)
    private boolean enabled;

    @Column(nullable = false)
    private boolean builtin;

    @Column(length = 100)
    private String description;

    /**
     * 风险等级：LOW/NORMAL/HIGH/CRITICAL（平台角色治理；不引入 role_usage）
     */
    @Column(name = "risk_level", nullable = false, length = 16)
    private String riskLevel = "NORMAL";

    /**
     * 赋权审批模式：NONE=可直写；ONE_STEP=须走审批申请
     */
    @Column(name = "approval_mode", nullable = false, length = 16)
    private String approvalMode = "NONE";

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    public void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    public void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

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

    public String getRoleLevel() {
        return roleLevel;
    }

    public void setRoleLevel(String roleLevel) {
        this.roleLevel = roleLevel;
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

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isBuiltin() {
        return builtin;
    }

    public void setBuiltin(boolean builtin) {
        this.builtin = builtin;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getRiskLevel() {
        return riskLevel;
    }

    public void setRiskLevel(String riskLevel) {
        this.riskLevel = riskLevel;
    }

    public String getApprovalMode() {
        return approvalMode;
    }

    public void setApprovalMode(String approvalMode) {
        this.approvalMode = approvalMode;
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
