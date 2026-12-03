package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;

import com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Exact paths retain independent source predicates and monotonic tombstones across regrant. */
public final class JdbcAuthorizationSourceProofReader implements AuthorizationSourceProofReader {
    private final JdbcTemplate jdbc;
    private final JdbcTenantRoleGrantReader tenant;
    private final JdbcPlatformRoleGrantReader platform;
    private record Valid(long assignment,long role,long permission,long membership,Instant starts,Instant ends,String action,String authorizationDocument) {}
    private record Source(String kind,long id) {}
    private record Path(long assignment,long role,long permission,String roles,String edges,long binding,String action) {}
    public JdbcAuthorizationSourceProofReader(DataSource source, ZoneId zone) {
        Objects.requireNonNull(source); jdbc=new JdbcTemplate(source); jdbc.setQueryTimeout(5);
        tenant=new JdbcTenantRoleGrantReader(source,zone); platform=new JdbcPlatformRoleGrantReader(source,zone);
    }
    @Override public List<Proof> read(long subject,String scope,Long scopeId,String action,Instant now){return readBatch(subject,scope,scopeId,java.util.Set.of(action),now).get(action);}
    @Override public Map<String,List<Proof>> readBatch(long subject,String scope,Long scopeId,java.util.Set<String> actions,Instant now){
        if(actions==null||actions.isEmpty()||actions.size()>512||actions.stream().anyMatch(action->action==null||action.isBlank()))throw new IllegalArgumentException("Explicit bounded exact actions required");
        Objects.requireNonNull(now);var actionList=actions.stream().sorted().toList();
        var result=new LinkedHashMap<String,List<Proof>>();for(String action:actionList)result.put(action,new ArrayList<>());
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Current source-fenced transaction required");
        List<Valid> valid;
        long owner;
        if ("TENANT".equals(scope) && scopeId != null && scopeId>0) {
            owner=scopeId;
            var collected=new ArrayList<Valid>();for(int offset=0;offset<actionList.size();offset+=256){var group=java.util.Set.copyOf(actionList.subList(offset,Math.min(offset+256,actionList.size())));for(var grant:tenant.readActions(subject,scopeId,group,now))collected.add(new Valid(grant.assignmentId(),grant.effectiveRoleId(),grant.permissionId(),grant.membershipId(),grant.startsAt(),grant.endsAt(),grant.action(),grant.authorizationDocument()));}valid=List.copyOf(collected);
        } else if ("PLATFORM".equals(scope) && scopeId==null) {
            owner=0;
            var collected=new ArrayList<Valid>();for(int offset=0;offset<actionList.size();offset+=256){var group=java.util.Set.copyOf(actionList.subList(offset,Math.min(offset+256,actionList.size())));for(var grant:platform.readActions(subject,group,now))collected.add(new Valid(grant.assignmentId(),grant.effectiveRoleId(),grant.permissionId(),0,grant.startsAt(),grant.endsAt(),grant.action(),grant.authorizationDocument()));}valid=List.copyOf(collected);
        } else throw new IllegalArgumentException("Exact trusted scope required");
        if(valid.isEmpty())return Map.copyOf(result);
        var byGrant=new LinkedHashMap<String,Valid>();
        var assignments=new LinkedHashSet<Long>();
        for(var grant:valid) {byGrant.put(key(grant.assignment(),grant.role(),grant.permission()),grant);assignments.add(grant.assignment());}
        String placeholders=String.join(",", java.util.Collections.nCopies(assignments.size(),"?"));
        var arguments=new ArrayList<Object>(assignments); arguments.add(owner); arguments.add(owner); arguments.add(scope); arguments.add(owner); arguments.addAll(actionList);
        var paths=jdbc.query("""
            WITH RECURSIVE paths AS (
              SELECT ra.id assignment_id, ra.role_id role_id, CAST(CONCAT(',',ra.role_id,',') AS CHAR(4096)) roles,
                     CAST('' AS CHAR(4096)) edges, 0 depth
              FROM role_assignment ra WHERE ra.id IN (%s)
              UNION ALL
              SELECT p.assignment_id,h.parent_role_id, CONCAT(p.roles,h.parent_role_id,','), CONCAT(p.edges,h.id,','),p.depth+1
              FROM paths p JOIN role_hierarchy h ON h.child_role_id=p.role_id
              JOIN role r ON r.id=h.parent_role_id
              WHERE COALESCE(h.tenant_id,0)=? AND COALESCE(r.tenant_id,0)=? AND BINARY r.role_level=BINARY ? AND r.enabled=TRUE
                AND p.depth<32 AND LOCATE(CONCAT(',',h.parent_role_id,','),p.roles)=0
            ) SELECT p.assignment_id,p.role_id,rp.permission_id,p.roles,p.edges,rp.id,permission.permission_code
              FROM paths p JOIN role_permission rp ON rp.role_id=p.role_id AND rp.normalized_tenant_id=?
              JOIN permission permission ON permission.id=rp.permission_id AND CAST(permission.permission_code AS BINARY) IN (%s)
              JOIN pbac_grant_condition c ON c.role_permission_id=rp.id
              ORDER BY p.assignment_id,p.role_id,rp.permission_id,p.roles,p.edges LIMIT 10001
            """.formatted(placeholders,String.join(",",java.util.Collections.nCopies(actionList.size(),"CAST(? AS BINARY)"))),(rs,n)->new Path(rs.getLong(1),rs.getLong(2),rs.getLong(3),rs.getString(4),rs.getString(5),rs.getLong(6),rs.getString(7)),arguments.toArray());
        if(paths.size()>10000) throw new IllegalStateException("Delegation source path budget exceeded");
        var usable=paths.stream().filter(p->byGrant.containsKey(key(p.assignment(),p.role(),p.permission()))&&byGrant.get(key(p.assignment(),p.role(),p.permission())).action().equals(p.action())).toList();
        var sourceLists=new ArrayList<List<Source>>(); var allSources=new LinkedHashSet<Source>(); var bindingIds=new LinkedHashSet<Long>();
        for(var path:usable) {
            var grant=byGrant.get(key(path.assignment(),path.role(),path.permission()));
            var sources=new ArrayList<Source>(); sources.add(new Source("USER",subject));
            if(owner>0) {sources.add(new Source("TENANT",owner));sources.add(new Source("MEMBERSHIP",grant.membership()));}
            sources.add(new Source("ASSIGNMENT",grant.assignment()));
            for(var id:path.roles().split(",")) if(!id.isEmpty()) sources.add(new Source("ROLE",Long.parseLong(id)));
            for(var id:path.edges().split(",")) if(!id.isEmpty()) sources.add(new Source("HIERARCHY",Long.parseLong(id)));
            sources.add(new Source("ROLE_PERMISSION",path.binding()));sources.add(new Source("PERMISSION",grant.permission()));sources.add(new Source("CONDITION",path.binding()));
            sourceLists.add(sources);allSources.addAll(sources);bindingIds.add(path.binding());
            if(allSources.size()>32768) throw new IllegalStateException("Delegation source generation budget exceeded");
        }
        // Current condition rows are locked before their trigger-owned generation rows; no RR snapshot fallback.
        var conditions=readConditions(new ArrayList<>(bindingIds));
        var revisions=readRevisions(new ArrayList<>(allSources));
        for(int i=0;i<usable.size();i++) {
            var path=usable.get(i);var grant=byGrant.get(key(path.assignment(),path.role(),path.permission()));
            var lineage=sourceLists.get(i).stream().map(source->new Revision(source.kind(),Long.toString(source.id()),Objects.requireNonNull(revisions.get(source),"Original source generation missing"))).toList();
            result.get(grant.action()).add(new Proof(grant.assignment(),grant.role(),grant.permission(),grant.action(),lineage,Objects.requireNonNull(conditions.get(path.binding()),"Current native source condition missing"),grant.starts(),grant.ends(),grant.authorizationDocument()));
        }
        var immutable=new LinkedHashMap<String,List<Proof>>();result.forEach((action,proofs)->immutable.put(action,List.copyOf(proofs)));return Map.copyOf(immutable);
    }
    private Map<Long,String> readConditions(List<Long> ids) {
        var result=new LinkedHashMap<Long,String>();
        for(int start=0;start<ids.size();start+=128) {
            var batch=ids.subList(start,Math.min(ids.size(),start+128));
            var placeholders=String.join(",",java.util.Collections.nCopies(batch.size(),"?"));
            jdbc.query("SELECT role_permission_id,condition_document FROM pbac_grant_condition WHERE role_permission_id IN ("+placeholders+") ORDER BY role_permission_id FOR SHARE",
                rs->{while(rs.next()) result.put(rs.getLong(1),rs.getString(2));return result;},batch.toArray());
        }
        return result;
    }
    private Map<Source,Long> readRevisions(List<Source> sources) {
        sources.sort(java.util.Comparator.comparing(Source::kind).thenComparingLong(Source::id));
        var result=new LinkedHashMap<Source,Long>();
        for(int start=0;start<sources.size();start+=128) {
            var batch=sources.subList(start,Math.min(sources.size(),start+128));
            var arguments=new ArrayList<Object>();for(var source:batch) {arguments.add(source.kind());arguments.add(source.id());}
            String pairs=String.join(",",java.util.Collections.nCopies(batch.size(),"(?,?)"));
            jdbc.query("SELECT source_kind,source_id,generation FROM pbac_authorization_source_revision WHERE (source_kind,source_id) IN ("+pairs+") ORDER BY source_kind,source_id FOR SHARE",
                rs->{while(rs.next()) result.put(new Source(rs.getString(1),rs.getLong(2)),rs.getLong(3));return result;},arguments.toArray());
        }
        return result;
    }
    private static String key(long assignment,long role,long permission) {return assignment+":"+role+":"+permission;}
}
