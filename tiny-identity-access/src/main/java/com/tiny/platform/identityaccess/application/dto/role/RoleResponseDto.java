
package com.tiny.platform.identityaccess.application.dto.role;


import java.time.LocalDateTime;

public class RoleResponseDto {
    private Long id;
    private Long recordTenantId;
    private String name;
    private String code; // 角色标识
    private String description; // 描述
    private boolean builtin; // 是否内置
    private boolean enabled; // 是否启用
    private String riskLevel; // LOW/NORMAL/HIGH/CRITICAL
    private String approvalMode; // NONE/ONE_STEP
    private java.util.List<Long> permissionIds;
    private LocalDateTime createdAt; // 创建时间
    private LocalDateTime updatedAt; // 更新时间
    
    public RoleResponseDto() {}
    
    public RoleResponseDto(Long id, String name, String code, String description, boolean builtin, boolean enabled, LocalDateTime createdAt, LocalDateTime updatedAt) {
        this.id = id;
        this.name = name;
        this.code = code;
        this.description = description;
        this.builtin = builtin;
        this.enabled = enabled;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }
    
    // getter和setter方法
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getRecordTenantId() { return recordTenantId; }
    public void setRecordTenantId(Long recordTenantId) { this.recordTenantId = recordTenantId; }
    
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    
    public boolean isBuiltin() { return builtin; }
    public void setBuiltin(boolean builtin) { this.builtin = builtin; }
    
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public String getRiskLevel() { return riskLevel; }
    public void setRiskLevel(String riskLevel) { this.riskLevel = riskLevel; }

    public String getApprovalMode() { return approvalMode; }
    public void setApprovalMode(String approvalMode) { this.approvalMode = approvalMode; }

    public java.util.List<Long> getPermissionIds() { return permissionIds; }
    public void setPermissionIds(java.util.List<Long> permissionIds) { this.permissionIds = permissionIds; }
    
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
