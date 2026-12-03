package com.tiny.platform.identityaccess.application.dto.role;

public record PlatformRoleOptionDto(
    @com.fasterxml.jackson.annotation.JsonFormat(shape=com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) Long roleId,
    String code,
    String name,
    String description,
    boolean enabled,
    boolean builtin,
    String riskLevel,
    String approvalMode,
    @com.fasterxml.jackson.annotation.JsonFormat(shape=com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) Long assignmentId,
    @com.fasterxml.jackson.annotation.JsonFormat(shape=com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) Long assignmentRevision,
    java.time.LocalDateTime assignmentStartTime,
    java.time.LocalDateTime assignmentEndTime,
    String assignmentStatus,
    String assignmentEffectiveStatus
) {
    public PlatformRoleOptionDto(Long roleId,String code,String name,String description,boolean enabled,boolean builtin,String riskLevel,String approvalMode){
        this(roleId,code,name,description,enabled,builtin,riskLevel,approvalMode,null,null,null,null,null,null);
    }
}
