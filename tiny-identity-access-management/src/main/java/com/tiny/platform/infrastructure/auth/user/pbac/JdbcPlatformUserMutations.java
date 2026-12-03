package com.tiny.platform.infrastructure.auth.user.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Owns final profile mutation, current source locks and durable mutation audit. */
public final class JdbcPlatformUserMutations {
    public record Mutation(long target,String action,long epoch,Map<String,Object> before,Map<String,Object> after) {}
    private final JdbcTemplate jdbc;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final JdbcPlatformRoleGrantFence sources;
    private final Clock clock;
    private final ZoneId zone;
    private final Duration recentAge;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final Consumer<Mutation> mutations;
    private final TransactionTemplate transaction;
    public JdbcPlatformUserMutations(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Duration recentAge,Consumer<PbacExecutionService.AuditRecord> audit,Consumer<Mutation> mutations) {
        this.recentAge=Objects.requireNonNull(recentAge);if(recentAge.isNegative() || recentAge.isZero())throw new IllegalArgumentException("Positive recent authentication age required");
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);
        this.clock=Objects.requireNonNull(clock);this.zone=Objects.requireNonNull(zone);this.audit=Objects.requireNonNull(audit);this.mutations=Objects.requireNonNull(mutations);
        sources=new JdbcPlatformRoleGrantFence(source,zone,clock);transaction=new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    public void create(long target,String displayName,String status) { execute(target,displayName,normalizeStatus(status),true); }
    public void changeStatus(long target,String status) { execute(target,null,normalizeStatus(status),false); }
    private void execute(long target,String displayName,String proposed,boolean create) {
        if(target<=0)throw new IllegalArgumentException("Positive platform user required");
        if(displayName!=null && displayName.length()>64)throw new IllegalArgumentException("Display name exceeds budget");
        String display=displayName==null?null:displayName.trim();
        if(display!=null && display.isEmpty())display=null;
        final String requestedDisplay=display;
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Profile mutation must own its transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentActorResolver.resolveUserId(auth);
        if(auth==null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken || actor==null || actor<=0
                || !"PLATFORM".equals(TenantContext.getActiveScopeType()) || TenantContext.getActiveScopeId()!=null || TenantContext.getActiveTenantId()!=null
                || CurrentActorResolver.resolveActiveTenantId(auth)!=null)throw new AccessDeniedException("Authenticated platform scope required");
        String action=create?((registry).requireExecutionPoints(Set.of("platform-user.profile.create")).action()):((registry).requireExecutionPoints(Set.of("platform-user.profile.status")).action());
        String point=create?"platform-user.profile.create":"platform-user.profile.status";
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        try { transaction.executeWithoutResult(tx->{
            var release=releases.readActiveForExecution();var bundle=release.compile(registry,Set.of());
            sources.execute(actor,action,current->{
                var identities=jdbc.queryForList("SELECT CAST(enabled AS SIGNED) enabled,CAST(account_non_expired AS SIGNED) account_non_expired,CAST(account_non_locked AS SIGNED) account_non_locked,CAST(credentials_non_expired AS SIGNED) credentials_non_expired FROM `user` WHERE id=? FOR UPDATE",target);
                if(identities.size()!=1)throw new AccessDeniedException("Target identity unavailable");
                boolean enabled=true;for(Object value:identities.getFirst().values()) {
                    if(!(value instanceof Number n) || (n.longValue()!=0 && n.longValue()!=1))throw new AccessDeniedException("Invalid identity security fact");
                    enabled &= n.longValue()==1;
                }
                var rows=jdbc.queryForList("SELECT user_id,status,display_name FROM platform_user_profile WHERE user_id=? FOR UPDATE",target);
                if(rows.size()>1)throw new IllegalStateException("Ambiguous platform profile");
                var before=rows.isEmpty()?Map.<String,Object>of():rows.getFirst();
                String previous=rows.isEmpty()?"ABSENT":String.valueOf(before.get("status"));
                if(!Set.of("ABSENT","ACTIVE","DISABLED").contains(previous))throw new AccessDeniedException("Invalid profile status");
                String effectiveDisplay=create?requestedDisplay:(String)before.get("display_name");
                var now=clock.instant();
                var recency=com.tiny.platform.core.oauth.security.RecentAuthenticationFacts.evaluate(auth,com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,now,recentAge);
                var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of(
                    (new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")),new PolicyModel.Text(Long.toString(target)),
                    (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"platformStatus")),new PolicyModel.Text(previous),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedStatus")),new PolicyModel.Text(proposed),
                    (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedDisplayNameSha256")),new PolicyModel.Text(digest(effectiveDisplay)),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"identityEnabled")),new PolicyModel.Flag(enabled),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(recency.state().name()));
                var request=new PolicyModel.Request(actor.toString(),scope,scope,action,("platform-user"),true,facts,now);
                var grants=current.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"platform-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),("platform-user"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                Instant expires=com.tiny.platform.accesscontrol.application.pbac.PolicyFactDependencies.constrainDeadline(request,grants,bundle,recency.state()==com.tiny.platform.core.oauth.security.RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),recency.validUntil()):Map.of(),current.validUntil());
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){if(!clock.instant().isBefore(expires))throw new AccessDeniedException("Profile authorization expired before commit");}});
                var snapshot=new PbacExecutionService.Snapshot(Long.toString(target),request,grants,bundle,release.epoch(),now,expires);
                new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(point,Long.toString(target)),()->{
                    if(create && !rows.isEmpty())throw com.tiny.platform.infrastructure.core.exception.exception.BusinessException.alreadyExists("平台用户档案已存在");
                    if(!create && rows.isEmpty())throw com.tiny.platform.infrastructure.core.exception.exception.BusinessException.notFound("平台用户档案不存在");
                    var local=LocalDateTime.ofInstant(now,zone);
                    if(create){
                        // Scope display data is required by native reads and credential admission.
                        // It supplies no credential, role or SELF entitlement. Existing data is retained.
                        var scopeProfiles=jdbc.queryForList("SELECT user_id FROM user_scope_profile WHERE user_id=? AND BINARY scope_key=BINARY 'PLATFORM' FOR UPDATE",Long.class,target);
                        if(scopeProfiles.size()>1)throw new IllegalStateException("Ambiguous platform scope profile");
                        jdbc.update("INSERT INTO platform_user_profile (user_id,status,display_name,created_at,updated_at) VALUES (?,?,?,?,?)",target,proposed,effectiveDisplay,local,local);
                        if(scopeProfiles.isEmpty())jdbc.update("INSERT INTO user_scope_profile(user_id,scope_type,tenant_id,display_name,revision,created_at,updated_at) VALUES(?,'PLATFORM',NULL,?,1,?,?)",target,effectiveDisplay,local,local);
                    }
                    else jdbc.update("UPDATE platform_user_profile SET status=?,revision=revision+1,updated_at=? WHERE user_id=?",proposed,local,target);
                    mutations.accept(new Mutation(target,action,release.epoch(),before,jdbc.queryForMap("SELECT user_id,status,display_name FROM platform_user_profile WHERE user_id=?",target)));
                    return null;
                });return null;
            });
        }); } catch(JdbcPlatformRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current profile mutation authority required",denied);}
    }
    /** Removes only platform membership. Roles must first be revoked through their governed workflow. */
    public void batchDelete(com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserBatchDeleteCommand command) {
        var targets=validateDeleteCommand(command);
        com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPip.requireBound();
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Profile removal must own its transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentActorResolver.resolveUserId(auth);
        if(auth==null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken || actor==null || actor<=0
                || !"PLATFORM".equals(TenantContext.getActiveScopeType()) || TenantContext.getActiveScopeId()!=null || TenantContext.getActiveTenantId()!=null
                || CurrentActorResolver.resolveActiveTenantId(auth)!=null)throw new AccessDeniedException("Authenticated platform scope required");
        if(targets.stream().anyMatch(t->t.userId().equals(actor)))throw new AccessDeniedException("Cannot remove own platform qualification");
        String payload=digest(targets.stream().map(t->t.userId()+":"+t.expectedRevision()).collect(java.util.stream.Collectors.joining("|")));
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        try { transaction.executeWithoutResult(tx->{
            var release=releases.readActiveForExecution();var bundle=release.compile(registry,Set.of());
            sources.execute(actor,((registry).requireExecutionPoints(Set.of("platform-user.profile.delete")).action()),current->{
                var now=clock.instant();
                var recency=com.tiny.platform.core.oauth.security.RecentAuthenticationFacts.evaluate(auth,com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,now,recentAge);
                var receipts=jdbc.queryForList("SELECT subject_id,payload_sha256 FROM pbac_platform_user_delete_receipt WHERE command_id=? FOR UPDATE",command.commandId().toString());
                boolean replay=!receipts.isEmpty();
                if(replay && (!receipts.getFirst().get("subject_id").toString().equals(actor.toString()) || !receipts.getFirst().get("payload_sha256").equals(payload)))throw conflict();
                var grants=current.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"platform-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),("platform-user"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                Instant expires=com.tiny.platform.accesscontrol.application.pbac.PolicyFactDependencies.constrainDeadline(new PolicyModel.Request(actor.toString(),scope,scope,((registry).requireExecutionPoints(Set.of("platform-user.profile.delete")).action()),("platform-user"),true,Map.of(),now),grants,bundle,recency.state()==com.tiny.platform.core.oauth.security.RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),recency.validUntil()):Map.of(),current.validUntil());
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){if(!clock.instant().isBefore(expires))throw new AccessDeniedException("Profile removal authorization expired before commit");}});
                // Sorted identity/profile locks serialize role proposals and changes for every target.
                for(var target:targets){
                    var identities=jdbc.queryForList("SELECT CAST(builtin AS SIGNED) builtin,CAST(enabled AS SIGNED) enabled FROM `user` WHERE id=? FOR UPDATE",target.userId());
                    if(identities.size()!=1)throw new AccessDeniedException("Target identity unavailable");
                    var identity=identities.getFirst();
                    if(!(identity.get("builtin") instanceof Number builtin) || builtin.longValue()!=0)throw new AccessDeniedException("Built-in user cannot be removed");
                    var rows=jdbc.queryForList("SELECT user_id,status,display_name,revision FROM platform_user_profile WHERE user_id=? FOR UPDATE",target.userId());
                    if(rows.size()!=1)throw com.tiny.platform.infrastructure.core.exception.exception.BusinessException.notFound("平台资格不存在");
                    var before=rows.getFirst();String previous=String.valueOf(before.get("status"));
                    if(!Set.of("ACTIVE","DISABLED","REMOVED").contains(previous))throw new AccessDeniedException("Invalid platform qualification status");
                    var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()),
                        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")),new PolicyModel.Text(target.userId().toString()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"platformStatus")),new PolicyModel.Text(previous),
                        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedStatus")),new PolicyModel.Text("REMOVED"),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedDisplayNameSha256")),new PolicyModel.Text(digest((String)before.get("display_name"))),
                        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"identityEnabled")),new PolicyModel.Flag(identity.get("enabled") instanceof Number enabled && enabled.longValue()==1),
                        (new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(recency.state().name()));
                    var request=new PolicyModel.Request(actor.toString(),scope,scope,((registry).requireExecutionPoints(Set.of("platform-user.profile.delete")).action()),("platform-user"),true,facts,now);
                    var snapshot=new PbacExecutionService.Snapshot(target.userId().toString(),request,grants,bundle,release.epoch(),now,expires);
                    new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation("platform-user.profile.delete",target.userId().toString()),()->{
                        long expected=Long.parseLong(target.expectedRevision());long actual=((Number)before.get("revision")).longValue();
                        if(replay ? (!"REMOVED".equals(previous) || actual!=expected+1) : ("REMOVED".equals(previous) || actual!=expected))throw conflict();
                        var local=LocalDateTime.ofInstant(now,zone);
                        if(!jdbc.queryForList("SELECT id FROM role_assignment WHERE principal_id=? AND tenant_id IS NULL AND scope_id IS NULL AND BINARY principal_type=BINARY 'USER' AND BINARY scope_type=BINARY 'PLATFORM' AND BINARY status=BINARY 'ACTIVE' AND (end_time IS NULL OR end_time>?) ORDER BY id LIMIT 1 FOR UPDATE",Long.class,target.userId(),local).isEmpty())
                            throw com.tiny.platform.infrastructure.core.exception.exception.BusinessException.conflict("请先通过正式授权流程撤销平台角色，再移除平台资格");
                        if(!jdbc.queryForList("SELECT id FROM platform_role_assignment_request WHERE target_user_id=? AND BINARY status=BINARY 'PENDING' ORDER BY id LIMIT 1 FOR UPDATE",Long.class,target.userId()).isEmpty())
                            throw com.tiny.platform.infrastructure.core.exception.exception.BusinessException.conflict("存在待审批角色申请，请先完成或撤回申请");
                        if(replay)return null;
                        if(jdbc.update("UPDATE platform_user_profile SET status='REMOVED',revision=revision+1,updated_at=? WHERE user_id=? AND revision=?",local,target.userId(),expected)!=1)throw conflict();
                        mutations.accept(new Mutation(target.userId(),((registry).requireExecutionPoints(Set.of("platform-user.profile.delete")).action()),release.epoch(),before,jdbc.queryForMap("SELECT user_id,status,display_name,revision FROM platform_user_profile WHERE user_id=?",target.userId())));
                        return null;
                    });
                }
                if(!replay)jdbc.update("INSERT INTO pbac_platform_user_delete_receipt(command_id,subject_id,payload_sha256) VALUES(?,?,?)",command.commandId().toString(),actor,payload);
                return null;
            });
        }); } catch(JdbcPlatformRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current platform removal authority required",denied);}
          catch(org.springframework.dao.DuplicateKeyException duplicate){throw conflict();}
    }
    static java.util.List<com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserDeleteTarget> validateDeleteCommand(com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserBatchDeleteCommand command){
        if(command==null || command.commandId()==null || command.targets()==null || command.targets().isEmpty() || command.targets().size()>100)
            throw com.tiny.platform.infrastructure.core.exception.exception.BusinessException.validationError("批量删除须提供命令标识及 1 至 100 个目标");
        var ids=new HashSet<Long>();
        for(var target:command.targets()){
            if(target==null || target.userId()==null || target.userId()<=0 || !ids.add(target.userId()) || target.expectedRevision()==null || !target.expectedRevision().matches("[1-9][0-9]{0,18}"))
                throw com.tiny.platform.infrastructure.core.exception.exception.BusinessException.validationError("目标用户和修订号必须有效且不可重复");
            try{if(Long.parseLong(target.expectedRevision())==Long.MAX_VALUE)throw new NumberFormatException();}catch(NumberFormatException invalid){throw com.tiny.platform.infrastructure.core.exception.exception.BusinessException.validationError("无效的平台资格修订号");}
        }
        return command.targets().stream().sorted(Comparator.comparing(com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserDeleteTarget::userId)).toList();
    }
    private static com.tiny.platform.infrastructure.core.exception.exception.BusinessException conflict(){return com.tiny.platform.infrastructure.core.exception.exception.BusinessException.conflict("平台资格或命令已变化，请重新读取后重试");}
    private static String normalizeStatus(String value){if(!Set.of("ACTIVE","DISABLED").contains(value==null?"":value))throw new IllegalArgumentException("Exact ACTIVE or DISABLED status required");return value;}
    private static String digest(String value){try{return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest((value==null?"null":"text:"+value).getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
}
