package com.tiny.platform.tenantmanagement.infrastructure.spring.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.tenantmanagement.application.TenantProfileCommands;
import com.tiny.platform.tenantmanagement.application.dto.TenantResponseDto;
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

/** Current profile, usage, authority and policy facts share the command's commit boundary. */
public final class JdbcTenantProfileCommands implements TenantProfileCommands {
    private final JdbcTemplate jdbc;
    private final JdbcPlatformRoleGrantFence sources;
    private final JdbcPolicyReleaseStore policies;
    private final OperationRegistry registry;
    private final com.tiny.platform.tenantmanagement.infrastructure.spring.service.TenantRetainedStorageUsage retainedStorage;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final ZoneId zone;
    private final Duration recentAge;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final Consumer<Mutation> mutations;
    public record Mutation(long targetTenantId,long epoch,Map<String,Object> before,Map<String,Object> after) {}
    public JdbcTenantProfileCommands(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore policies,
            OperationRegistry registry,Clock clock,ZoneId zone,Duration recentAge,
            Consumer<PbacExecutionService.AuditRecord> audit,Consumer<Mutation> mutations,com.tiny.platform.tenantmanagement.infrastructure.spring.service.TenantRetainedStorageUsage retainedStorage) {
        this.retainedStorage=Objects.requireNonNull(retainedStorage);
        this.clock=Objects.requireNonNull(clock);this.zone=Objects.requireNonNull(zone);this.recentAge=Objects.requireNonNull(recentAge);
        if(recentAge.isNegative()||recentAge.isZero())throw new IllegalArgumentException("Positive authentication age required");
        this.policies=Objects.requireNonNull(policies);this.registry=Objects.requireNonNull(registry);this.audit=Objects.requireNonNull(audit);this.mutations=Objects.requireNonNull(mutations);
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);sources=new JdbcPlatformRoleGrantFence(source,zone,clock);
        transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    @Override public TenantResponseDto readForEdit(Long tenant) { return execute(tenant,null); }
    @Override public void update(Long tenant,Update command) {
        if(command==null)throw new IllegalArgumentException("Explicit delta required");
        execute(tenant,command);
    }
    private TenantResponseDto execute(Long tenant,Update command) {
        if(tenant==null||tenant<=0)throw new IllegalArgumentException("Positive target required");
        boolean editing=command!=null;
        String point=editing?"platform-tenant.profile.update":"platform-tenant.profile.edit-read";
        String action=registry.requireExecutionPoints(Set.of(point)).action();
        var delta=editing?TenantProfileValues.normalize(command.fields()):Map.<String,Object>of();
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Tenant profile command must own its transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth);
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0||CurrentActorResolver.resolveActiveTenantId(auth)!=null||!"PLATFORM".equals(TenantContext.getActiveScopeType())||TenantContext.getActiveTenantId()!=null||TenantContext.getActiveScopeId()!=null)throw new AccessDeniedException("Exact platform profile scope required");
        try {return transaction.execute(tx->{
            var release=policies.readActiveForExecution();var compiled=release.compile(registry,Set.of());
            return sources.execute(actor,action,authority->{
                Instant now=clock.instant();var recency=RecentAuthenticationFacts.evaluate(auth,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,now,recentAge);
                
                
                var rows=jdbc.queryForList("SELECT profile_revision,code,name,domain,enabled,lifecycle_status,plan_code,expires_at,max_users,max_storage_gb,contact_name,contact_email,contact_phone,remark,deleted_at FROM tenant WHERE id=? FOR UPDATE",tenant);
                if(rows.size()!=1||rows.getFirst().get("deleted_at")!=null||!Set.of("ACTIVE","FROZEN").contains(String.valueOf(rows.getFirst().get("lifecycle_status"))))throw new AccessDeniedException("Editable current tenant required");
                var row=rows.getFirst();if(editing&&((Number)row.get("profile_revision")).longValue()!=Long.parseLong(command.expectedRevision()))throw new IllegalArgumentException("Tenant profile revision changed");var before=new LinkedHashMap<String,Object>();
                TenantProfileValues.COLUMNS.forEach((name,column)->before.put(name,canonical(row.get(column))));
                before.put("enabled",flag(before.get("enabled")));
                var after=new LinkedHashMap<>(before);after.putAll(delta);
                long[] usage=lockUsage(tenant);
                var facts=new LinkedHashMap<PolicyModel.Attribute,PolicyModel.Value>();
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tenantId")),new PolicyModel.Text(tenant.toString()));
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"lifecycleStatus")),new PolicyModel.Text(String.valueOf(row.get("lifecycle_status"))));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),new PolicyModel.Text(recency.state().name()));
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"usedUsers")),new PolicyModel.IntegerValue(usage[0]));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"usedStorageBytes")),new PolicyModel.IntegerValue(usage[1]));
                addFacts(facts,"before",before);
                // Until a command is submitted there are no after/changed facts to authorize.
                if(editing){
                    addFacts(facts,"after",after);
                    com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("platform-tenant.profile.update").attributeSchema().fields(PolicyModel.Namespace.RESOURCE,"before").keySet().forEach(name->facts.put(((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(("changed")+Character.toUpperCase((name).charAt(0))+(name).substring(1))))),new PolicyModel.Flag(!Objects.equals(before.get(name),after.get(name)))));
                }
                var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
                var request=new PolicyModel.Request(actor.toString(),scope,scope,action,("tenant-profile"),true,facts,now);
                var grants=authority.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"platform-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),("tenant-profile"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                Instant until=com.tiny.platform.accesscontrol.application.pbac.PolicyFactDependencies.constrainDeadline(request,grants,compiled,recency.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),recency.validUntil()):Map.of(),authority.validUntil());
                Runnable fresh=()->{if(clock.instant().isBefore(now)||!clock.instant().isBefore(until))throw new AccessDeniedException("Tenant profile proof expired");};
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh.run();}});
                var snapshot=new PbacExecutionService.Snapshot(tenant.toString(),request,grants,compiled,release.epoch(),now,until);
                return new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(point,tenant.toString()),()->{
                    if(!editing){fresh.run();return editView(tenant,row,before);}
                    if(after.get("maxUsers") instanceof Number max&&max.longValue()<usage[0])throw new IllegalArgumentException("User quota below current usage");
                    if(after.get("maxStorageGb") instanceof Number max&&Math.multiplyExact(max.longValue(),1073741824L)<usage[1])throw new IllegalArgumentException("Storage quota below current usage");
                    var assignments=new ArrayList<String>();var values=new ArrayList<Object>();
                    delta.forEach((name,value)->{assignments.add(TenantProfileValues.COLUMNS.get(name)+"=?");values.add(value);});
                    assignments.add("profile_revision=profile_revision+1");assignments.add("updated_at=?");values.add(LocalDateTime.ofInstant(now,zone));values.add(tenant);
                    fresh.run();if(jdbc.update("UPDATE tenant SET "+String.join(",",assignments)+" WHERE id=? AND deleted_at IS NULL",values.toArray())!=1)throw new AccessDeniedException("Tenant changed concurrently");
                    mutations.accept(new Mutation(tenant,release.epoch(),immutable(before),immutable(after)));fresh.run();return null;
                });
            });
        });}catch(JdbcPlatformRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current profile source required",denied);}
    }
    private static TenantResponseDto editView(long tenant,Map<String,Object> row,Map<String,Object> values) {
        var view=new TenantResponseDto();view.setId(tenant);view.setProfileRevision(((Number)row.get("profile_revision")).longValue());
        view.setCode((String)values.get("code"));view.setName((String)values.get("name"));view.setDomain((String)values.get("domain"));
        view.setEnabled(flag(values.get("enabled")));view.setLifecycleStatus(String.valueOf(row.get("lifecycle_status")));
        view.setPlanCode((String)values.get("planCode"));view.setExpiresAt(Objects.toString(values.get("expiresAt"),null));
        view.setMaxUsers(values.get("maxUsers")==null?null:((Number)values.get("maxUsers")).intValue());
        view.setMaxStorageGb(values.get("maxStorageGb")==null?null:((Number)values.get("maxStorageGb")).intValue());
        view.setContactName((String)values.get("contactName"));view.setContactEmail((String)values.get("contactEmail"));
        view.setContactPhone((String)values.get("contactPhone"));view.setRemark((String)values.get("remark"));return view;
    }
    private long[] lockUsage(long tenant) {
        // Caller holds the tenant capacity anchor; lock only members contributing to current usage.
        long users=Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM tenant_user FORCE INDEX (idx_tenant_user_tenant_status) WHERE tenant_id=? AND status='ACTIVE' AND BINARY status=BINARY 'ACTIVE' FOR SHARE",Long.class,tenant)),bytes=0;
        bytes=Math.addExact(bytes,retainedStorage.retainedBytes(tenant));
        return new long[]{users,bytes};
    }
    private static long nonnegative(Object value){if(value==null)return 0;if(!(value instanceof Number number)||number.longValue()<0)throw new AccessDeniedException("Invalid usage fact");return number.longValue();}
    private static boolean flag(Object value){if(value instanceof Boolean result)return result;if(value instanceof Number number&&(number.longValue()==0||number.longValue()==1))return number.longValue()==1;throw new AccessDeniedException("Invalid boolean fact");}
    private static Object canonical(Object value){if(value instanceof java.sql.Timestamp timestamp)return timestamp.toLocalDateTime();return value;}
    private static Map<String,Object> immutable(Map<String,Object> value){return Collections.unmodifiableMap(new LinkedHashMap<>(value));}
    private void addFacts(Map<PolicyModel.Attribute,PolicyModel.Value> facts,String side,Map<String,Object> values){
        com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("platform-tenant.profile.update").attributeSchema().fields(PolicyModel.Namespace.RESOURCE,"before").forEach((name,type)->{
            Object value=values.get(name);boolean present=value!=null&&!(value instanceof String text&&text.isBlank());
            facts.put(((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,((side)+Character.toUpperCase((name+"Present").charAt(0))+(name+"Present").substring(1))))),new PolicyModel.Flag(present));if(!present)return;
            PolicyModel.Value fact=switch(type){
                case TEXT->new PolicyModel.Text(String.valueOf(value));
                case FLAG->new PolicyModel.Flag(flag(value));
                case INTEGER->new PolicyModel.IntegerValue(value instanceof LocalDateTime time?time.atZone(zone).toInstant().toEpochMilli():((Number)value).longValue());
            };facts.put(((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,((side)+Character.toUpperCase((name).charAt(0))+(name).substring(1))))),fact);
        });
    }
}
