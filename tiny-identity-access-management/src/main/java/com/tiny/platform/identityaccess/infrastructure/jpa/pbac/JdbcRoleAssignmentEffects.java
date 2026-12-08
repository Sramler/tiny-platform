package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;

import com.tiny.platform.accesscontrol.application.pbac.RoleAssignmentEffects;
import com.tiny.platform.accesscontrol.application.pbac.RoleAssignmentEffects.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Locks prospective source evidence and reports restrictions without manufacturing any source. */
public final class JdbcRoleAssignmentEffects {
    private JdbcRoleAssignmentEffects() {}
    public static Report assess(JdbcTemplate jdbc,OperationRegistry registry,PolicyRelease release,long target,Scope scope,List<Long> roles) {
        return assessBatch(jdbc,registry,release,scope,Map.of(target,roles));
    }
    public static Report assess(JdbcTemplate jdbc,OperationRegistry registry,PolicyRelease release,long target,Scope scope,List<Long> roles,java.time.Instant requestedEndTime) {
        return assessBatch(jdbc,registry,release,scope,Map.of(target,roles),requestedEndTime);
    }
    public static Report assessBatch(JdbcTemplate jdbc,OperationRegistry registry,PolicyRelease release,Scope scope,Map<Long,List<Long>> additions) {
        return assessBatch(jdbc,registry,release,scope,additions,null);
    }
    public static Report assessPlatformCandidate(JdbcTemplate jdbc,OperationRegistry registry,PolicyRelease release,
            long target,Scope scope,long role,java.time.Instant requestedEndTime,WorkflowCandidate candidate) {
        if (scope.kind() != ScopeKind.PLATFORM || candidate.roleId() != role) {
            throw new IllegalArgumentException("Exact platform candidate role required");
        }
        return assessBatch(jdbc,registry,release,scope,Map.of(target,List.of(role)),requestedEndTime,List.of(candidate));
    }

    private static Report assessBatch(JdbcTemplate jdbc,OperationRegistry registry,PolicyRelease release,Scope scope,
            Map<Long,List<Long>> additions,java.time.Instant requestedEndTime) {
        return assessBatch(jdbc,registry,release,scope,additions,requestedEndTime,List.of());
    }

    private static Report assessBatch(JdbcTemplate jdbc,OperationRegistry registry,PolicyRelease release,Scope scope,
            Map<Long,List<Long>> additions,java.time.Instant requestedEndTime,List<WorkflowCandidate> workflowCandidates) {
        if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Assignment effect review requires caller transaction");
        if(additions.isEmpty())throw new IllegalArgumentException("Explicit assignment targets required");
        var head=bounded(jdbc,"SELECT epoch FROM pbac_policy_head WHERE id=1 FOR SHARE");
        if(head.size()!=1 || number(head.getFirst(),"epoch")!=release.epoch())throw new IllegalStateException("Assignment review policy version changed");
        long owner=scope.kind()==ScopeKind.PLATFORM?0:Long.parseLong(scope.id());
        var evidence=new Evidence();evidence.add(scope);evidence.add(release.epoch());
        evidence.add("requestedEndTime");evidence.add(requestedEndTime==null?"UNBOUNDED":requestedEndTime.toString());
        if (!workflowCandidates.isEmpty()) evidence.add(workflowCandidates);
        evidence.add(HexFormat.of().formatHex(new PolicyReleaseCodec().encode(release)));
        var closures=new TreeMap<Long,Set<Long>>();
        var allRequested=new TreeSet<Long>();additions.values().forEach(allRequested::addAll);
        if(additions.size()>50 || allRequested.size()>50)throw new IllegalArgumentException("Assignment review target budget exceeded");
        var roleCache=new TreeMap<Long,Map<String,Object>>();var edgeCache=new TreeMap<Long,List<Map<String,Object>>>();
        for(Long root:allRequested) {
            var result=new TreeSet<Long>();
            collect(jdbc,scope,owner,root,true,new LinkedHashSet<>(),result,roleCache,edgeCache,evidence);
            closures.put(root,result);
        }
        boolean everyRequestedRolePossible=true;
        var entries=new ArrayList<Entry>();var requested=new TreeSet<Long>();
        for(var addition:new TreeMap<>(additions).entrySet()) {
            long target=addition.getKey();if(target<=0)throw new IllegalArgumentException("Positive target required");
            evidence.add(target);var selected=new TreeSet<>(addition.getValue());requested.addAll(selected);evidence.add(selected.toString());
            var targetRows=bounded(jdbc,"SELECT id,enabled,deleted_at,account_non_expired,account_non_locked,credentials_non_expired FROM `user` WHERE id=? FOR SHARE",target);
            if(targetRows.size()!=1)throw new IllegalStateException("Target user unavailable");
            var user=targetRows.getFirst();
            if(!enabled(user) || user.get("deleted_at")!=null || !truth(user.get("account_non_expired")) || !truth(user.get("account_non_locked")) || !truth(user.get("credentials_non_expired")))throw new IllegalStateException("Inactive target user");
            evidence.add(targetRows);
            if(scope.kind()==ScopeKind.PLATFORM) {
                var profile=bounded(jdbc,"SELECT * FROM platform_user_profile WHERE user_id=? FOR SHARE",target);
                if(profile.size()!=1 || !"ACTIVE".equals(profile.getFirst().get("status")))throw new IllegalStateException("Inactive target platform profile");
                evidence.add(profile);
            } else {
                var membership=bounded(jdbc,"SELECT *, (joined_at<=CURRENT_TIMESTAMP(6) AND (left_at IS NULL OR left_at>CURRENT_TIMESTAMP(6))) review_current FROM tenant_user WHERE tenant_id=? AND user_id=? FOR SHARE",owner,target);
                if(membership.size()!=1 || !"ACTIVE".equals(membership.getFirst().get("status")) || !truth(membership.getFirst().get("review_current")))throw new IllegalStateException("Inactive target tenant membership");
                evidence.add(membership);
                var tenant=bounded(jdbc,"SELECT id,enabled,lifecycle_status,deleted_at,expires_at,(expires_at IS NULL OR expires_at>CURRENT_TIMESTAMP(6)) review_current FROM tenant WHERE id=? FOR SHARE",owner);
                if(tenant.size()!=1 || !enabled(tenant.getFirst()) || !"ACTIVE".equals(tenant.getFirst().get("lifecycle_status")) || tenant.getFirst().get("deleted_at")!=null || !truth(tenant.getFirst().get("review_current")))throw new IllegalStateException("Inactive target tenant");
                evidence.add(tenant);
            }
            var closure=new TreeSet<Long>();for(Long root:selected)closure.addAll(closures.get(root));
            for(Long roleId:closure) {
                var bindings=bounded(jdbc,"SELECT rp.*,p.permission_code,p.enabled permission_enabled FROM role_permission rp JOIN permission p ON p.id=rp.permission_id AND p.normalized_tenant_id=rp.normalized_tenant_id WHERE rp.role_id=? AND rp.normalized_tenant_id=? ORDER BY rp.id LIMIT 10001 FOR SHARE",roleId,owner);
                if(entries.size()+bindings.size()>10000)throw new IllegalStateException("Assignment effect entry budget exceeded");
                evidence.add(bindings);
                var ids=bindings.stream().map(r->number(r,"id")).toList();
                for(long id:ids) {
                    evidence.add(bounded(jdbc,"SELECT * FROM pbac_grant_condition WHERE role_permission_id=? FOR SHARE",id));
                    evidence.add(bounded(jdbc,"SELECT * FROM pbac_authorization_source_revision WHERE source_id=? AND source_kind IN ('ROLE_PERMISSION','CONDITION') ORDER BY source_kind FOR SHARE",id));
                    evidence.add(bounded(jdbc,"SELECT * FROM pbac_source_authorization WHERE role_permission_id=? FOR SHARE",id));
                    evidence.add(bounded(jdbc,"SELECT r.* FROM pbac_source_authorization_receipt r JOIN pbac_source_authorization a ON a.receipt_id=r.receipt_id WHERE a.role_permission_id=? FOR SHARE",id));
                }
                var verified=NativeGrantConditions.read(jdbc,ids);
                for(var binding:bindings) {
                    long id=number(binding,"id");String action=(String)binding.get("permission_code");
                    String resource;try{resource=registry.requireAction(action).resourceType();}catch(IllegalArgumentException unknown){resource="unregistered";}
                    var condition=verified.get(id);Status status;
                    if(!truth(binding.get("permission_enabled")))status=Status.DENIED;
                    else if(condition==null)status=Status.UNACTIVATED;
                    else if(resource.equals("unregistered"))status=Status.UNREGISTERED;
                    else {
                        try {
                            var authorization=GrantSourceConditions.authorization(condition.authorizationDocument());
                            var source=GrantSourceConditions.decode(condition.conditionDocument());
                            var operation=registry.requireAction(action);
                            if(authorization==null || !authorization.scope().equals(scope) || !authorization.action().equals(action) || !authorization.resourceType().equals(resource)) {
                                status=Status.INVALID_SOURCE;
                            } else {
                                operation.attributeSchema().validate(source);
                                for(var restriction:authorization.allowPolicies())operation.attributeSchema().validate(restriction.condition());
                                status=RoleAssignmentEffects.classify(target,source,authorization,release.policies(),release.platformConstraints());
                            }
                        } catch(IllegalArgumentException | tools.jackson.core.JacksonException invalid) {
                            status=Status.INVALID_SOURCE;
                        }

                    }
                    entries.add(new Entry(target,roleId,id,action,resource,status));
                }
            }
            for(Long selectedRole:selected) {
                var inherited=closures.get(selectedRole);
                if (workflowCandidates.stream().noneMatch(candidate -> candidate.roleId() == selectedRole)
                        && entries.stream().noneMatch(e->e.targetUserId()==target && inherited.contains(e.roleId())
                            && (e.status()==Status.AVAILABLE || e.status()==Status.CONDITIONAL))) everyRequestedRolePossible=false;
            }
            if(selected.isEmpty())everyRequestedRolePossible=false;
        }
        boolean possible=everyRequestedRolePossible && (!workflowCandidates.isEmpty() || entries.stream().anyMatch(e->e.status()==Status.AVAILABLE || e.status()==Status.CONDITIONAL));
        return new Report(sha(canonical(evidence)),additions.size()==1?additions.keySet().iterator().next():0,scope,new ArrayList<>(requested),release.epoch(),entries,possible,requestedEndTime,workflowCandidates);
    }
    private static void collect(JdbcTemplate jdbc,Scope scope,long owner,long role,boolean root,Set<Long> path,Set<Long> result,
                                Map<Long,Map<String,Object>> roles,Map<Long,List<Map<String,Object>>> edges,List<Object> evidence) {
        if(role<=0 || path.size()>=32 || path.contains(role))throw new IllegalStateException("Invalid/cyclic/deep role inheritance");
        if(!roles.containsKey(role)) {
            if(roles.size()>=10000)throw new IllegalStateException("Role review budget exceeded");
            var rows=bounded(jdbc,"SELECT * FROM role WHERE id=? AND COALESCE(tenant_id,0)=? FOR SHARE",role,owner);
            if(rows.size()!=1)throw new IllegalStateException("Role scope unavailable");roles.put(role,rows.getFirst());evidence.add(rows);
            evidence.add(bounded(jdbc,"SELECT * FROM pbac_authorization_source_revision WHERE source_kind='ROLE' AND source_id=? FOR SHARE",role));
        }
        var row=roles.get(role);
        if(!scope.kind().name().equals(row.get("role_level")))throw new IllegalStateException("Role scope mismatch");
        if(!enabled(row)){if(root)throw new IllegalStateException("Disabled requested role");return;}
        // Inspect all paths before the visited shortcut so cycles cannot be silently truncated.
        if(!result.add(role))return;
        path.add(role);
        if(!edges.containsKey(role)) {
            var rows=bounded(jdbc,"SELECT * FROM role_hierarchy WHERE child_role_id=? AND normalized_tenant_id=? ORDER BY id LIMIT 10001 FOR SHARE",role,owner);
            edges.put(role,rows);evidence.add(rows);
            for(var edge:rows)evidence.add(bounded(jdbc,"SELECT * FROM pbac_authorization_source_revision WHERE source_kind='HIERARCHY' AND source_id=? FOR SHARE",number(edge,"id")));
        }
        for(var edge:edges.get(role))collect(jdbc,scope,owner,number(edge,"parent_role_id"),false,path,result,roles,edges,evidence);
        path.remove(role);
    }
    private static List<Map<String,Object>> bounded(JdbcTemplate jdbc,String sql,Object... args) {
        var rows=jdbc.queryForList(sql,args);if(rows.size()>10000)throw new IllegalStateException("Assignment effect review budget exceeded");return rows;
    }
    private static long number(Map<String,Object> row,String key){return ((Number)row.get(key)).longValue();}
    private static boolean enabled(Map<String,Object> row){return truth(row.get("enabled"));}
    private static boolean truth(Object value){return Boolean.TRUE.equals(value) || value instanceof Number n && n.intValue()==1;}
    private static final class Evidence extends ArrayList<Object> {
        private int nodes;
        @Override public boolean add(Object value){int cost=cost(value);if(nodes+cost>100000)throw new IllegalStateException("Assignment effect evidence budget exceeded");nodes+=cost;return super.add(value);}
        private static int cost(Object value){
            if(value instanceof Map<?,?> map){int count=1;for(var item:map.entrySet()){count+=1+cost(item.getValue());if(count>100000)throw new IllegalStateException("Assignment effect evidence budget exceeded");}return count;}
            if(value instanceof Collection<?> collection){int count=1;for(Object item:collection){count+=cost(item);if(count>100000)throw new IllegalStateException("Assignment effect evidence budget exceeded");}return count;}
            if(value instanceof String text)return 1+text.length()/128;
            return 1;
        }
    }
    private static String canonical(Object value) {
        if(value==null)return "null;";
        if(value instanceof Map<?,?> map){var sorted=new TreeMap<String,Object>();map.forEach((k,v)->sorted.put(k.toString(),v));var out=new StringBuilder("map{");sorted.forEach((k,v)->out.append(canonical(k)).append(canonical(v)));return out.append('}').toString();}
        if(value instanceof Collection<?> values){var out=new StringBuilder("list[");values.forEach(v->out.append(canonical(v)));return out.append(']').toString();}
        String text=value instanceof byte[] bytes?HexFormat.of().formatHex(bytes):value.toString();
        return value.getClass().getName()+":"+text.length()+":"+text+";";
    }
    private static String sha(String value) {
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}
        catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
}
