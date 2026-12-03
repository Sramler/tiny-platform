package com.tiny.platform.infrastructure.auth.role.service;

import com.tiny.platform.accesscontrol.application.pbac.RoleAssignmentEffects;
import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected;
import com.tiny.platform.identityaccess.application.dto.role.PlatformRoleOptionDto;
import com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestSubmitDto;
import com.tiny.platform.identityaccess.application.service.PlatformRoleLookupService;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import com.tiny.platform.infrastructure.core.exception.code.ErrorCode;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import java.util.ArrayList;
import java.util.List;

/** Presentation candidates only. Every proposal is checked by the same final application PEP as submission. */
@Service
public class PlatformRoleApplicationCandidates {
    private static final int MAX_REVOKE_ROLES_TO_CHECK = 500;
    private final PlatformRoleLookupService catalog;
    private final PlatformRoleAssignmentRequestService requests;
    private final RoleAssignmentSyncService sources;
    private java.time.Clock clock = java.time.Clock.systemDefaultZone();
    @org.springframework.beans.factory.annotation.Value("${tiny.pbac.stored-time-zone}")
    void configureStoredTimeZone(String zone) {
        clock = java.time.Clock.system(java.time.ZoneId.of(zone));
    }
    @org.springframework.beans.factory.annotation.Autowired
    public PlatformRoleApplicationCandidates(PlatformRoleLookupService catalog, PlatformRoleAssignmentRequestService requests,RoleAssignmentSyncService sources) {
        this.catalog=catalog; this.requests=requests;this.sources=java.util.Objects.requireNonNull(sources);
    }
    private static boolean candidateFailure(BusinessException invalid){return invalid.getErrorCode()==ErrorCode.VALIDATION_ERROR || invalid.getErrorCode()==ErrorCode.NOT_FOUND || invalid.getErrorCode()==ErrorCode.RESOURCE_CONFLICT;}
    public List<PlatformRoleOptionDto> find(Long target, String action, String keyword, int limit) {
        if(target==null || target<=0 || !("GRANT".equals(action) || "REVOKE".equals(action)))
            throw BusinessException.validationError("请选择目标用户及授予或撤销操作");
        if (limit < 1 || limit > 500) throw new IllegalArgumentException("Role option limit must be 1..500");
        if ("REVOKE".equals(action)) return revokeOptions(target, keyword, limit);
        var result=new ArrayList<PlatformRoleOptionDto>();
        // Catalog authorization is not suppressed. Per-candidate transactions release all locks before the next check.
        for(var role:catalog.findOptions(keyword,limit)) {
            if(!"ONE_STEP".equals(role.approvalMode())) continue;
            try {
                requests.precheck(new PlatformRoleAssignmentRequestSubmitDto(target,role.roleId(),action,null));
                result.add(role);
            } catch(RoleAssignmentEffects.ReviewRequired review) {
                // Listing never acknowledges a report. Confirmable partial roles remain candidates;
                // explicit precheck/submission still requires the user's current review digest.
                if(review.canConfirm()) result.add(role);
            } catch(AccessDeniedException | AuthorizationRejected denied) {
                // Current PBAC, managed-source or authentication constraints exclude this candidate.
            } catch(BusinessException invalid) {
                if(invalid.getErrorCode()!=ErrorCode.VALIDATION_ERROR && invalid.getErrorCode()!=ErrorCode.NOT_FOUND && invalid.getErrorCode()!=ErrorCode.RESOURCE_CONFLICT) throw invalid;
            }
        }
        return List.copyOf(result);
    }

    private List<PlatformRoleOptionDto> revokeOptions(long target, String keyword, int limit) {
        var result = new ArrayList<PlatformRoleOptionDto>();
        var observedAt = java.time.LocalDateTime.now(clock);
        long afterRoleId = 0;
        int checked = 0;
        while (checked < MAX_REVOKE_ROLES_TO_CHECK) {
            int pageSize = Math.min(Math.min(limit, 32), MAX_REVOKE_ROLES_TO_CHECK - checked);
            var page = catalog.findAssignedOptions(target, keyword, afterRoleId, pageSize);
            for (var role : page) {
                afterRoleId = role.roleId();
                var roleSources = sourcesForRevocation(target, afterRoleId);
                for (var source : roleSources) {
                    try {
                        requests.precheck(new PlatformRoleAssignmentRequestSubmitDto(target, role.roleId(), "REVOKE",
                                null, null, null, source.getAssignmentId(), source.getRevision()));
                        result.add(new PlatformRoleOptionDto(role.roleId(), role.code(), role.name(), role.description(),
                                role.enabled(), role.builtin(), role.riskLevel(), role.approvalMode(),
                                source.getAssignmentId(), source.getRevision(), source.getStartTime(), source.getEndTime(),
                                source.getStatus(), effectiveStatus(source.getStatus(), source.getStartTime(), source.getEndTime(), observedAt)));
                        if (result.size() == limit) return List.copyOf(result);
                    } catch (AccessDeniedException | AuthorizationRejected denied) { /* This exact source is denied. */ }
                    catch (BusinessException invalid) { if (!candidateFailure(invalid)) throw invalid; }
                }
            }
            if (page.size() < pageSize) return List.copyOf(result);
            checked += page.size();
        }
        if (!catalog.findAssignedOptions(target, keyword, afterRoleId, 1).isEmpty()) {
            throw BusinessException.conflict("撤销来源候选过多，请按角色编码或名称缩小查询范围");
        }
        return List.copyOf(result);
    }

    private static String effectiveStatus(String status, java.time.LocalDateTime start, java.time.LocalDateTime end,
                                          java.time.LocalDateTime observedAt) {
        if (!"ACTIVE".equals(status)) return status;
        if (end != null && !end.isAfter(observedAt)) return "EXPIRED";
        if (start != null && start.isAfter(observedAt)) return "SCHEDULED";
        return status;
    }

    private List<com.tiny.platform.infrastructure.auth.role.repository.RoleAssignmentRepository.AssignmentSource>
            sourcesForRevocation(long target, long roleId) {
        try {
            return sources.platformSources(target, roleId);
        } catch (AccessDeniedException denied) {
            // Managed roles require their own lifecycle.
            return List.of();
        } catch (BusinessException invalid) {
            if (!candidateFailure(invalid)) throw invalid;
            return List.of();
        }
    }
}
