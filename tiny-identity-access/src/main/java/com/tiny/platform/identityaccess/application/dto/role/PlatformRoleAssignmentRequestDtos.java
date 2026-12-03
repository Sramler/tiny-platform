package com.tiny.platform.identityaccess.application.dto.role;

import java.time.LocalDateTime;

public final class PlatformRoleAssignmentRequestDtos {

    /** An immutable assignment identity and its durable source generation, never a role-wide delete. */
    public record AssignmentTarget(Long roleId, String assignmentId, String expectedRevision) {
        public AssignmentTarget {
            if(roleId==null || roleId<=0)throw new IllegalArgumentException("Positive role identity required");
            canonical(assignmentId); canonical(expectedRevision);
        }
        @com.fasterxml.jackson.annotation.JsonAnySetter public void unknown(String key,Object value){throw new IllegalArgumentException("Unsupported assignment target field: "+key);}
        public long id(){return canonical(assignmentId);}
        public long revision(){return canonical(expectedRevision);}
        private static long canonical(String value){
            if(value==null || !value.matches("[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Canonical assignment identity and generation required");
            try{return Long.parseLong(value);}catch(NumberFormatException invalid){throw new IllegalArgumentException("Assignment identity exceeds range");}
        }
    }


    public record PlatformRoleAssignmentRequestSubmitDto(
        Long targetUserId,
        Long roleId,
        String actionType,
        String reason,
        String activationReviewDigest,
        java.time.Instant requestedEndTime,
        @com.fasterxml.jackson.annotation.JsonFormat(shape=com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) Long targetAssignmentId,
        @com.fasterxml.jackson.annotation.JsonFormat(shape=com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) Long targetAssignmentRevision
    ) {
        public PlatformRoleAssignmentRequestSubmitDto(Long targetUserId,Long roleId,String actionType,String reason,String digest,java.time.Instant end){this(targetUserId,roleId,actionType,reason,digest,end,null,null);}
        public PlatformRoleAssignmentRequestSubmitDto(Long targetUserId,Long roleId,String actionType,String reason,String activationReviewDigest){this(targetUserId,roleId,actionType,reason,activationReviewDigest,null);}
        public PlatformRoleAssignmentRequestSubmitDto(Long targetUserId,Long roleId,String actionType,String reason){this(targetUserId,roleId,actionType,reason,null,null);}
    }

    public record PlatformRoleAssignmentRequestReviewDto(
        String comment,
        String activationReviewDigest
    ) {
        public PlatformRoleAssignmentRequestReviewDto(String comment){this(comment,null);}
    }

    public record PlatformRoleAssignmentRequestResponseDto(
        @com.fasterxml.jackson.annotation.JsonFormat(shape=com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) Long id,
        @com.fasterxml.jackson.annotation.JsonFormat(shape=com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) Long targetUserId,
        String targetUsername,
        String targetDisplayName,
        @com.fasterxml.jackson.annotation.JsonFormat(shape=com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) Long roleId,
        String roleCode,
        String roleName,
        String actionType,
        String status,
        Long requestedBy,
        LocalDateTime requestedAt,
        Long reviewedBy,
        LocalDateTime reviewedAt,
        String reason,
        String reviewComment,
        LocalDateTime appliedAt,
        String applyError,
        java.util.Set<String> allowedActions,
        java.time.Instant requestedEndTime,
        @com.fasterxml.jackson.annotation.JsonFormat(shape=com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) Long targetAssignmentId,
        @com.fasterxml.jackson.annotation.JsonFormat(shape=com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) Long targetAssignmentRevision
    ) {
        public PlatformRoleAssignmentRequestResponseDto(Long id,Long targetUserId,String targetUsername,Long roleId,String roleCode,String roleName,String actionType,String status,Long requestedBy,LocalDateTime requestedAt,Long reviewedBy,LocalDateTime reviewedAt,String reason,String reviewComment,LocalDateTime appliedAt,String applyError,java.util.Set<String> allowedActions,java.time.Instant requestedEndTime){this(id,targetUserId,targetUsername,roleId,roleCode,roleName,actionType,status,requestedBy,requestedAt,reviewedBy,reviewedAt,reason,reviewComment,appliedAt,applyError,allowedActions,requestedEndTime,null,null);}
        public PlatformRoleAssignmentRequestResponseDto(
            Long id, Long targetUserId, String targetUsername, Long roleId, String roleCode, String roleName,
            String actionType, String status, Long requestedBy, LocalDateTime requestedAt, Long reviewedBy,
            LocalDateTime reviewedAt, String reason, String reviewComment, LocalDateTime appliedAt, String applyError,
            java.util.Set<String> allowedActions, java.time.Instant requestedEndTime, Long targetAssignmentId,
            Long targetAssignmentRevision
        ) {
            this(id, targetUserId, targetUsername, null, roleId, roleCode, roleName, actionType, status, requestedBy,
                requestedAt, reviewedBy, reviewedAt, reason, reviewComment, appliedAt, applyError, allowedActions,
                requestedEndTime, targetAssignmentId, targetAssignmentRevision);
        }
        public PlatformRoleAssignmentRequestResponseDto { allowedActions = java.util.Set.copyOf(allowedActions); }
    }

    private PlatformRoleAssignmentRequestDtos() {
    }
}
