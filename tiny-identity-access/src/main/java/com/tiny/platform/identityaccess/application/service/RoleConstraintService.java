package com.tiny.platform.identityaccess.application.service;

import java.util.List;

/**
 * RBAC3 角色约束统一校验入口。
 *
 * <p>职责与契约见授权模型文档：
 * <ul>
 *   <li>{@code docs/TINY_PLATFORM_AUTHORIZATION_MODEL.md} §5.9</li>
 *   <li>{@code docs/TINY_PLATFORM_AUTHORIZATION_PHASE2_RBAC3_TECHNICAL_DESIGN.md} 第 3 章</li>
 * </ul>
 *
 * <p>该接口负责在写入 {@code role_assignment} 之前，对即将授予的角色集合执行：
 * <ul>
 *   <li>role_hierarchy 展开（用于冲突检测）</li>
 *   <li>role_mutex 冲突检查</li>
 *   <li>role_prerequisite 先决条件检查</li>
 *   <li>role_cardinality 基数限制检查</li>
 * </ul>
 *
 * <p>PBAC 写链只调用当前强制校验入口，不提供灰度或旁路。</p>
 */
public interface RoleConstraintService {

    /** PBAC invariant for exact PLATFORM or TENANT scope: violations always reject. */
    void validateCurrentAssignments(String principalType,Long principalId,Long tenantId,String scopeType,Long scopeId,
        List<Long> roleIdsToGrant,java.time.LocalDateTime observedAt);
}
