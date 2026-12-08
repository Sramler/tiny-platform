package com.tiny.platform.infrastructure.auth.audit.service;

import com.tiny.platform.infrastructure.auth.audit.domain.AuthorizationAuditLog;
import com.tiny.platform.infrastructure.auth.audit.domain.RequirementAwareAuditDetail;
import com.tiny.platform.infrastructure.auth.audit.repository.AuthorizationAuditLogRepository;
import tools.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Set;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 授权审计服务。
 *
 * <p>提供授权变更事件的记录和查询能力。审计日志写入使用独立事务
 * （专用连接池的独立自动提交），确保即使业务事务回滚也能持久化审计记录。</p>
 *
 * <p>审计入口方法 {@link #log} 和便捷的 {@link #logAsync} 支持同步和异步两种写入模式。
 * 推荐在关键授权路径使用同步写入，在批量操作或非关键路径使用异步写入。</p>
 */
@Service
public class AuthorizationAuditService {

    private static final Logger logger = LoggerFactory.getLogger(AuthorizationAuditService.class);

    private final AuthorizationAuditLogRepository auditLogRepository;
    private final ObjectMapper objectMapper;
    private final DurableAuthorizationAuditWriter durableWriter;
    private com.tiny.platform.infrastructure.runtime.version.RuntimeVersionStore versionSignals;

    @org.springframework.beans.factory.annotation.Autowired
    public void setVersionSignals(com.tiny.platform.infrastructure.runtime.version.RuntimeVersionStore signals) { this.versionSignals=signals; }

    public AuthorizationAuditService(AuthorizationAuditLogRepository auditLogRepository,
                                     ObjectMapper objectMapper, DurableAuthorizationAuditWriter durableWriter) {
        this.auditLogRepository = auditLogRepository;
        this.objectMapper = objectMapper;
        this.durableWriter = java.util.Objects.requireNonNull(durableWriter);
    }

    /**
     * 同步记录授权审计事件（使用独立事务）。
     */
    public AuthorizationAuditLog log(String eventType, Long tenantId, Long targetUserId,
                                     Long roleId, String scopeType, Long scopeId,
                                     String module, String resourcePermission,
                                     String eventDetail, String result, String resultReason) {
        return durableWriter.append(prepare(eventType, tenantId, targetUserId, roleId, scopeType, scopeId, module,
            resourcePermission, eventDetail, result, resultReason));
    }

    public record DecisionEvidence(Long tenantId, String scopeType, String detail, String outcome, String reason) {}

    /** Persists all object decisions independently of the caller's transaction. */
    public void logDecisionBatch(String module, String action, java.util.List<DecisionEvidence> decisions) {
        durableWriter.appendAll(decisions.stream()
            .map(decision -> prepare("PBAC_DECISION", decision.tenantId(), null, null, decision.scopeType(),
                decision.tenantId(), module, action, decision.detail(), decision.outcome(), decision.reason()))
            .toList());
    }

    /** A verified actor lacked a current authority source; no object decision or execution point is claimed. */
    public AuthorizationAuditLog logSourcePreconditionRejection(long actorId,Long tenantId,String action,String detail) {
        return logSourcePreconditionRejection(actorId,tenantId,"leaf-carrier",action,detail);
    }

    /** Shared source-stage evidence, persisted independently of the rejected domain transaction. */
    public AuthorizationAuditLog logSourcePreconditionRejection(long actorId,Long tenantId,String module,String action,String detail) {
        if(actorId<=0)throw new IllegalArgumentException("Verified actor required");
        if(module==null||module.isBlank())throw new IllegalArgumentException("Source audit module required");
        var entry=prepare("PBAC_SOURCE_PRECONDITION",tenantId,null,null,tenantId==null?"PLATFORM":"TENANT",tenantId,
            module,action,detail,"NOT_APPLICABLE","SOURCE_PRECONDITION_REJECTED");
        entry.setActorUserId(actorId);
        return durableWriter.append(entry);
    }

    /** Business evidence must commit or roll back with the owning mutation; never REQUIRES_NEW. */
    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logPbacMutation(Long targetUserId, Long roleId, String action,
                                                String eventDetail, boolean replay) {
        AuthorizationAuditLog entry = persist("PBAC_MUTATION", null, targetUserId, roleId, "PLATFORM", null,
            "role-approval", action, eventDetail, replay ? "REPLAY" : "SUCCESS", null);
        auditLogRepository.flush();
        return entry;
    }

    /** Profile changes are platform-owned evidence, atomic with the target mutation. */
    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logTenantProfileMutation(String action,String detail) {
        var entry=persist("PBAC_MUTATION",null,null,null,"PLATFORM",null,"tenant-profile",action,detail,"SUCCESS",null);
        auditLogRepository.flush();return entry;
    }

    /** Platform governance of a tenant, committed with its state transition. */
    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logTenantLifecycleMutation(String action,String detail) {
        var entry=persist("PBAC_MUTATION",null,null,null,"PLATFORM",null,"tenant-lifecycle",action,detail,"SUCCESS",null);
        auditLogRepository.flush();return entry;
    }

    /** Explicit role binding evidence in the same tenant/platform transaction as its delta. */
    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logRolePermissionMutation(Long tenantId, Long roleId, String action,
                                                            String eventDetail, boolean replay) {
        AuthorizationAuditLog entry = persist("PBAC_MUTATION", tenantId, null, roleId,
            tenantId == null ? "PLATFORM" : "TENANT", tenantId, "role-permission", action,
            eventDetail, replay ? "REPLAY" : "SUCCESS", null);
        auditLogRepository.flush();
        return entry;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logRoleMemberMutation(Long tenantId,Long roleId,String action,String detail) {
        var entry=persist("PBAC_MUTATION",tenantId,null,roleId,"TENANT",tenantId,"role-member",action,detail,"SUCCESS",null);
        auditLogRepository.flush();return entry;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logUserRoleMutation(Long tenantId,Long userId,String action,String detail) {
        var entry=persist("PBAC_MUTATION",tenantId,userId,null,"TENANT",tenantId,"user-role",action,detail,"SUCCESS",null);
        auditLogRepository.flush();return entry;
    }

    /** Role lifecycle evidence must commit with the authorized mutation. */
    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logRoleDefinitionMutation(Long tenantId,Long roleId,String action,String detail) {
        var entry=persist("PBAC_MUTATION",tenantId,null,roleId,tenantId==null?"PLATFORM":"TENANT",tenantId,
            "managed-role",action,detail,"SUCCESS",null);
        auditLogRepository.flush();return entry;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logRoleConstraintMutation(Long tenantId,String action,String detail) {
        var entry=persist("PBAC_MUTATION",tenantId,null,null,tenantId==null?"PLATFORM":"TENANT",tenantId,
            "role-constraint",action,detail,"SUCCESS",null);
        auditLogRepository.flush();return entry;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logPermissionStatusMutation(Long tenantId,String action,String detail) {
        var entry=persist("PBAC_MUTATION",tenantId,null,null,tenantId==null?"PLATFORM":"TENANT",tenantId,
            "permission",action,detail,"SUCCESS",null);
        auditLogRepository.flush();return entry;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logAuthorizationAuditRetentionMutation(Long tenantId,String action,String detail) {
        var entry=persist("PBAC_MUTATION",tenantId,null,null,tenantId==null?"PLATFORM":"TENANT",tenantId,
            "authorization-audit-retention",action,detail,"SUCCESS",null);
        auditLogRepository.flush();return entry;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logIdempotentConsoleMutation(String action,String detail) {
        var entry=persist("PBAC_MUTATION",null,null,null,"PLATFORM",null,"idempotent-console",action,detail,"SUCCESS",null);
        auditLogRepository.flush();return entry;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logPlatformDictionaryMutation(String action,String detail) {
        var entry=persist("PBAC_MUTATION",null,null,null,"PLATFORM",null,"platform-dictionary",action,detail,"SUCCESS",null);
        auditLogRepository.flush();return entry;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logTenantDictionaryMutation(long tenantId,String action,String detail) {
        var entry=persist("PBAC_MUTATION",tenantId,null,null,"TENANT",tenantId,"tenant-dictionary",action,detail,"SUCCESS",null);
        auditLogRepository.flush();return entry;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logNumberingBusinessFlowMutation(long tenantId,long actorId,String action,String detail) {
        if(tenantId<=0||actorId<=0)throw new IllegalArgumentException("Stable business-flow tenant and actor required");
        var entry=prepare("PBAC_MUTATION",tenantId,null,null,"TENANT",tenantId,"numbering-business-flow",action,detail,"SUCCESS",null);
        entry.setActorUserId(actorId);auditLogRepository.save(entry);auditLogRepository.flush();return entry;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logChainRunControlMutation(Long tenantId,long actorId,String action,String detail,boolean replay) {
        if(actorId<=0||(tenantId!=null&&tenantId<=0))throw new IllegalArgumentException("Stable run control scope and actor required");
        var entry=prepare("PBAC_MUTATION",tenantId,null,null,tenantId==null?"PLATFORM":"TENANT",tenantId,"scheduling-run-control",action,detail,replay?"REPLAY":"SUCCESS",null);
        entry.setActorUserId(actorId);auditLogRepository.save(entry);auditLogRepository.flush();return entry;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logTenantMembershipMutation(long tenantId,long actorId,String action,String detail) {
        return logTenantMembershipMutation(tenantId, actorId, "TENANT", tenantId, action, detail);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logTenantMembershipMutation(long tenantId,long actorId,String actorScope,Long actorScopeId,String action,String detail) {
        if(tenantId<=0||actorId<=0||!Set.of("PLATFORM","TENANT").contains(actorScope)
                || ("TENANT".equals(actorScope) ? actorScopeId == null || actorScopeId <= 0 : actorScopeId != null))
            throw new IllegalArgumentException("Stable membership tenant, actor and scope required");
        var entry=prepare("PBAC_MUTATION",tenantId,null,null,actorScope,actorScopeId,
                "tenant-membership",action,detail,"SUCCESS",null);
        entry.setActorUserId(actorId);auditLogRepository.save(entry);auditLogRepository.flush();return entry;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logNumberingGovernanceMutation(long tenantId,long actorId,String action,String detail) {
        if(tenantId<=0||actorId<=0)throw new IllegalArgumentException("Stable governance tenant and actor required");
        var entry=prepare("PBAC_MUTATION",tenantId,null,null,"TENANT",tenantId,"numbering-governance",action,detail,"SUCCESS",null);
        entry.setActorUserId(actorId);auditLogRepository.save(entry);auditLogRepository.flush();return entry;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logNumberingRegulatoryMutation(long tenantId,long actorId,String action,String detail) {
        if(tenantId<=0||actorId<=0)throw new IllegalArgumentException("Stable regulatory tenant and actor required");
        var entry=prepare("PBAC_MUTATION",tenantId,null,null,"TENANT",tenantId,"numbering-regulatory",action,detail,"SUCCESS",null);
        entry.setActorUserId(actorId);auditLogRepository.save(entry);auditLogRepository.flush();return entry;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logNumberingAllocationMutation(long tenantId,long actorId,String action,String detail) {
        if(tenantId<=0||actorId<=0)throw new IllegalArgumentException("Stable allocation tenant and actor required");
        var entry=prepare("PBAC_MUTATION",tenantId,null,null,"TENANT",tenantId,"numbering-allocation",action,detail,"SUCCESS",null);
        entry.setActorUserId(actorId);auditLogRepository.save(entry);auditLogRepository.flush();return entry;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logNumberingRuleMutation(Long tenantId,long actorId,String action,String detail) {
        if(actorId<=0)throw new IllegalArgumentException("Stable numbering actor required");
        var entry=prepare("PBAC_MUTATION",tenantId,null,null,tenantId==null?"PLATFORM":"TENANT",tenantId,"numbering-rule",action,detail,"SUCCESS",null);
        entry.setActorUserId(actorId);auditLogRepository.save(entry);auditLogRepository.flush();return entry;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logMenuMutation(Long tenantId, long actorId, String action, String detail) {
        if (actorId <= 0) throw new IllegalArgumentException("Stable menu actor required");
        var entry = prepare("PBAC_MUTATION", tenantId, null, null,
            tenantId == null ? "PLATFORM" : "TENANT", tenantId, "menu", action, detail, "SUCCESS", null);
        entry.setActorUserId(actorId);
        auditLogRepository.save(entry);
        auditLogRepository.flush();
        return entry;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logCarrierMutation(Long tenantId,long actorId,String kind,String action,String detail) {
        if(actorId<=0||!java.util.Set.of("ui-action","api-endpoint").contains(kind))throw new IllegalArgumentException("Stable carrier actor and namespace required");
        var entry=prepare("PBAC_MUTATION",tenantId,null,null,tenantId==null?"PLATFORM":"TENANT",tenantId,kind,action,detail,"SUCCESS",null);
        entry.setActorUserId(actorId);auditLogRepository.save(entry);auditLogRepository.flush();return entry;
    }

    /** Native workflow business evidence is attributed to the durable original actor and joins its commit. */
    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logDelegatedWorkflowMutation(long actorId,String module,String action,String detail) {
        if(actorId<=0||!java.util.Set.of("workflow-asset","workflow-access","workflow-tenant","tenant-provision").contains(module))throw new IllegalArgumentException("Stable delegated workflow actor and native domain required");
        var entry=prepare("PBAC_MUTATION",null,null,null,"PLATFORM",null,module,action,detail,"SUCCESS",null);
        entry.setActorUserId(actorId);auditLogRepository.save(entry);auditLogRepository.flush();return entry;
    }

    /** Native identity evidence joins the owning mutation; original held actor survives intentional self invalidation. */
    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logNativeIdentityMutation(long actorId,String action,String detail){
        var original=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();
        String scope=com.tiny.platform.core.oauth.tenant.TenantContext.getActiveScopeType();
        Long tenant=com.tiny.platform.core.oauth.tenant.TenantContext.getActiveTenantId(),scopeId=com.tiny.platform.core.oauth.tenant.TenantContext.getActiveScopeId();
        if(actorId<=0||original==null||original.subjectId()!=actorId||!java.util.Objects.equals(scope,original.scopeType())
            ||!java.util.Objects.equals(tenant,original.tenantId())||!java.util.Objects.equals(scopeId,original.scopeId())
            ||!("TENANT".equals(scope)&&tenant!=null&&tenant>0&&tenant.equals(scopeId)||"PLATFORM".equals(scope)&&tenant==null&&scopeId==null)
            ||action==null||action.isBlank()||action.length()>128||detail==null||detail.length()>65536)
            throw new IllegalArgumentException("Original native identity actor, scope and bounded evidence required");
        var entry=prepare("PBAC_MUTATION",tenant,null,null,scope,scopeId,"native-identity",action,detail,"SUCCESS",null);
        entry.setActorUserId(actorId);auditLogRepository.save(entry);auditLogRepository.flush();return entry;
    }

    /** Scoped avatar evidence joins the owning mutation; original held actor survives intentional self invalidation. */
    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logNativeAvatarMutation(long actorId,String action,String detail){
        var original=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();
        String scope=com.tiny.platform.core.oauth.tenant.TenantContext.getActiveScopeType();
        Long tenant=com.tiny.platform.core.oauth.tenant.TenantContext.getActiveTenantId(),scopeId=com.tiny.platform.core.oauth.tenant.TenantContext.getActiveScopeId();
        if(actorId<=0||original==null||original.subjectId()!=actorId||!java.util.Objects.equals(scope,original.scopeType())
            ||!java.util.Objects.equals(tenant,original.tenantId())||!java.util.Objects.equals(scopeId,original.scopeId())
            ||!("TENANT".equals(scope)&&tenant!=null&&tenant>0&&tenant.equals(scopeId)||"PLATFORM".equals(scope)&&tenant==null&&scopeId==null)
            ||action==null||action.isBlank()||action.length()>128||detail==null||detail.length()>65536)
            throw new IllegalArgumentException("Original native avatar actor, scope and bounded evidence required");
        var entry=prepare("PBAC_MUTATION",tenant,null,null,scope,scopeId,"native-avatar",action,detail,"SUCCESS",null);
        entry.setActorUserId(actorId);auditLogRepository.save(entry);auditLogRepository.flush();return entry;
    }

    /** Administrative affiliation mutation evidence must join the owning tenant transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logOrganizationAffiliationMutation(long actorId,long tenantId,String detail) {
        if(actorId<=0||tenantId<=0)throw new IllegalArgumentException("Stable tenant affiliation actor required");
        var entry=prepare("PBAC_MUTATION",tenantId,null,null,"TENANT",tenantId,"organization-affiliation","workforce:affiliation:write",detail,"SUCCESS",null);
        entry.setActorUserId(actorId);auditLogRepository.save(entry);auditLogRepository.flush();return entry;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logOrganizationDefinitionMutation(long actorId,long tenantId,String action,String detail){
        if(actorId<=0||tenantId<=0||!java.util.Set.of("create","update","delete").contains(action))throw new IllegalArgumentException("Native organization mutation actor and action required");
        var entry=prepare("PBAC_MUTATION",tenantId,null,null,"TENANT",tenantId,"organization-definition","workforce:organization:"+action,detail,"SUCCESS",null);entry.setActorUserId(actorId);auditLogRepository.save(entry);auditLogRepository.flush();return entry;
    }

    private AuthorizationAuditLog persist(String eventType, Long tenantId, Long targetUserId,
                                          Long roleId, String scopeType, Long scopeId,
                                          String module, String resourcePermission,
                                          String eventDetail, String result, String resultReason) {
        if(versionSignals!=null && "PBAC_MUTATION".equals(eventType) && "SUCCESS".equals(result)) {
            versionSignals.bump(com.tiny.platform.infrastructure.runtime.version.RuntimeVersionKey.of(
                "AUTHORIZATION",tenantId,tenantId==null?"PLATFORM":"TENANT",tenantId),"PBAC_MUTATION",null);
        }
        return auditLogRepository.save(prepare(eventType, tenantId, targetUserId, roleId, scopeType,
            scopeId, module, resourcePermission, eventDetail, result, resultReason));
    }

    private AuthorizationAuditLog prepare(String eventType, Long tenantId, Long targetUserId,
                                          Long roleId, String scopeType, Long scopeId,
                                          String module, String resourcePermission,
                                          String eventDetail, String result, String resultReason) {
        AuthorizationAuditLog entry = new AuthorizationAuditLog();
        entry.setTenantId(tenantId);
        entry.setEventType(eventType);
        entry.setActorUserId(extractCurrentUserId());
        entry.setTargetUserId(targetUserId);
        entry.setScopeType(scopeType);
        entry.setScopeId(scopeId);
        entry.setRoleId(roleId);
        entry.setModule(module);
        entry.setResourcePermission(resourcePermission);
        entry.setEventDetail(eventDetail);
        entry.setResult(result != null ? result : "SUCCESS");
        entry.setResultReason(resultReason);
        entry.setIpAddress(extractIpAddress());

        return entry;
    }

    /**
     * 便捷方法：记录成功事件。
     */
    public AuthorizationAuditLog logSuccess(String eventType, Long tenantId, Long targetUserId,
                                            Long roleId, String scopeType, Long scopeId,
                                            String eventDetail) {
        return log(eventType, tenantId, targetUserId, roleId, scopeType, scopeId,
            null, null, eventDetail, "SUCCESS", null);
    }

    /**
     * 便捷方法：记录拒绝事件。
     */
    public AuthorizationAuditLog logDenied(String eventType, Long tenantId, Long targetUserId,
                                           Long roleId, String scopeType, Long scopeId,
                                           String eventDetail, String reason) {
        return log(eventType, tenantId, targetUserId, roleId, scopeType, scopeId,
            null, null, eventDetail, "DENIED", reason);
    }

    /**
     * 结构化 requirement-aware 授权审计写入。
     *
     * <p>关键授权路径必须传播审计失败并拒绝执行，不能将持久化失败视为审计成功。</p>
     */
    public AuthorizationAuditLog logRequirementAware(String eventType,
                                                      Long tenantId,
                                                      String module,
                                                      RequirementAwareAuditDetail detail) {
        String eventDetail;
        try {
            eventDetail = objectMapper.writeValueAsString(detail);
        } catch (Exception ex) {
            throw new RuntimeException("Failed to serialize requirement-aware audit detail", ex);
        }
        String result = "ALLOW".equalsIgnoreCase(detail.decision()) ? "SUCCESS" : "DENIED";
        String topLevelPermission = extractTopLevelPermission(detail);
        return log(
            eventType,
            tenantId,
            null,
            null,
            null,
            null,
            module,
            topLevelPermission,
            eventDetail,
            result,
            detail.reason()
        );
    }

    private String extractTopLevelPermission(RequirementAwareAuditDetail detail) {
        if (detail == null) {
            return null;
        }
        if (detail.matchedPermissionCodes() != null && !detail.matchedPermissionCodes().isEmpty()) {
            return detail.matchedPermissionCodes().getFirst();
        }
        if (detail.missingPermissionCodes() != null && !detail.missingPermissionCodes().isEmpty()) {
            return detail.missingPermissionCodes().getFirst();
        }
        if (detail.negatedPermissionCodes() != null && !detail.negatedPermissionCodes().isEmpty()) {
            return detail.negatedPermissionCodes().getFirst();
        }
        return null;
    }

    /**
     * 异步记录审计事件（适用于批量操作或非关键路径）。
     */
    @Async
    public void logAsync(String eventType, Long tenantId, Long targetUserId,
                         Long roleId, String scopeType, Long scopeId,
                         String module, String resourcePermission,
                         String eventDetail, String result, String resultReason) {
        try {
            log(eventType, tenantId, targetUserId, roleId, scopeType, scopeId,
                module, resourcePermission, eventDetail, result, resultReason);
        } catch (Exception e) {
            logger.warn("Failed to write async audit log: type={}, tenant={}, error={}",
                eventType, tenantId, e.getMessage());
        }
    }

    private Long extractCurrentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.isAuthenticated()
            ? com.tiny.platform.core.oauth.security.CurrentSubjectIdentity.resolveUserId(auth) : null;
    }

    private String extractIpAddress() {
        try {
            ServletRequestAttributes attrs =
                (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
            if (attrs != null) {
                HttpServletRequest request = attrs.getRequest();
                return com.tiny.platform.infrastructure.core.util.IpUtils.getClientIp(request);
            }
        } catch (Exception ignored) {
        }
        return null;
    }
    /** Receipt and engine mutation evidence are flushed in the same owning source-fenced transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logWorkflowCancellation(long actorId,String scopeType,Long scopeId,java.util.UUID commandId,String instanceId,String cause,String detail){
        var original=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();
        if(actorId<=0||original==null||original.subjectId()!=actorId||!java.util.Objects.equals(scopeType,original.scopeType())
            ||!java.util.Objects.equals(scopeId,original.scopeId())||!java.util.Objects.equals(scopeId,original.tenantId())
            ||!("PLATFORM".equals(scopeType)&&scopeId==null||"TENANT".equals(scopeType)&&scopeId!=null&&scopeId>0)
            ||commandId==null||instanceId==null||instanceId.isBlank()||instanceId.length()>64
            ||!java.util.Set.of("USER_CANCEL","APPROVAL_REJECT").contains(cause)||detail==null||detail.length()>65536)
            throw new IllegalArgumentException("Original cancellation actor/scope and bounded command evidence required");
        String action=cause.equals("USER_CANCEL")?"workflow:instance:delete":"workflow:task:complete";
        var entry=prepare("PBAC_MUTATION",scopeId,null,null,scopeType,scopeId,"workflow-cancellation",action,
            objectMapper.writeValueAsString(java.util.Map.of("commandId",commandId.toString(),"instanceId",instanceId,"cause",cause,"detail",detail)),"SUCCESS",null);
        entry.setActorUserId(actorId);auditLogRepository.save(entry);auditLogRepository.flush();return entry;
    }

    /** Export lifecycle evidence uses the persisted original actor/exact scope and joins the owning commit. */
    @Transactional(propagation = Propagation.MANDATORY)
    public AuthorizationAuditLog logNativeExportMutation(long actorId,String scopeType,Long scopeId,java.util.UUID jobId,String event,String detail){
        if(actorId<=0||jobId==null||!("PLATFORM".equals(scopeType)&&scopeId==null||"TENANT".equals(scopeType)&&scopeId!=null&&scopeId>0)
            ||!java.util.Set.of("SUBMITTED","CLAIMED","PUBLISHED","FAILED","EXPIRED","ROW_MANIFEST_VERIFIED","DOWNLOAD_AUTHORIZED","DOWNLOAD_DERIVED","DOWNLOAD_STARTED","DOWNLOAD_COMPLETED","DOWNLOAD_INTERRUPTED").contains(event)
            ||detail==null||detail.length()>65536)throw new IllegalArgumentException("Original export actor, exact scope and bounded lifecycle evidence required");
        Long tenant="TENANT".equals(scopeType)?scopeId:null;
        var entry=prepare("PBAC_MUTATION",tenant,null,null,scopeType,scopeId,"native-export",event,
            objectMapper.writeValueAsString(java.util.Map.of("jobId",jobId.toString(),"event",event,"detail",detail)),"SUCCESS",null);
        entry.setActorUserId(actorId);auditLogRepository.save(entry);auditLogRepository.flush();return entry;
    }
}
