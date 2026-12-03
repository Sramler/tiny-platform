package com.tiny.platform.tenantmanagement.infrastructure.spring.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import com.tiny.platform.tenantmanagement.application.TenantBaselineSelection;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import tools.jackson.databind.ObjectMapper;

/** SQL authorization precedes count/pagination; each returned immutable native baseline receives final PDP. */
@Component
public final class JdbcTenantBaselineSelection implements TenantBaselineSelection {
    private static final String TABLE=" FROM (SELECT a.id,a.version,a.asset_key,a.tenant_id,CAST(a.id AS CHAR) stable_id,CAST(a.version AS CHAR) stable_version,SHA2(a.payload_json,256) raw_sha FROM workflow_governance_asset a WHERE a.scope_type='PLATFORM' AND a.tenant_id IS NULL AND a.asset_type='TEMPLATE' AND a.status='PUBLISHED' AND JSON_UNQUOTE(JSON_EXTRACT(a.payload_json,'$.templateKind'))='TENANT_BASELINE' AND JSON_EXTRACT(a.payload_json,'$.schemaVersion')=1 AND EXISTS(SELECT 1 FROM workflow_governance_asset_head h WHERE h.asset_type='TEMPLATE' AND BINARY h.asset_key=BINARY a.asset_key) FOR SHARE) b WHERE ";
    private static final SqlPolicyQueryCompiler.Bindings BINDINGS=new SqlPolicyQueryCompiler.Bindings("b.tenant_id",Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"baselineId")),"b.stable_id",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"baselineVersion")),"b.stable_version",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"baselineKey")),"b.asset_key",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"baselineSha256")),"b.raw_sha"),com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("tenant.baseline.list").attributeSchema());
    private final NamedParameterJdbcTemplate jdbc;private final JdbcPlatformRoleGrantFence fence;private final JdbcAuthorizationSourceProofReader proofs;
    private final JdbcPolicyReleaseStore releases;private final OperationRegistry registry;private final NativeTenantBaseline nativeBaselines;private final AuthorizationAuditService audit;private final ObjectMapper mapper;
    private final TransactionTemplate transaction;private final Clock clock=Clock.systemUTC();
    private record Context(long actor,PolicyModel.Scope scope,PolicyRelease release,PolicyBundle bundle){}
    public JdbcTenantBaselineSelection(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,NativeTenantBaseline nativeBaselines,AuthorizationAuditService audit,ObjectMapper mapper,@Value("${tiny.pbac.stored-time-zone}")String zone){
        jdbc=new NamedParameterJdbcTemplate(source);jdbc.getJdbcTemplate().setQueryTimeout(5);this.releases=releases;this.registry=registry;this.nativeBaselines=nativeBaselines;this.audit=audit;this.mapper=mapper;
        fence=new JdbcPlatformRoleGrantFence(source,ZoneId.of(zone),clock);proofs=new JdbcAuthorizationSourceProofReader(source,ZoneId.of(zone));transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    private Context context(){var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentActorResolver.resolveUserId(auth);
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0||!"PLATFORM".equals(TenantContext.getActiveScopeType())||TenantContext.getActiveTenantId()!=null||TenantContext.getActiveScopeId()!=null||CurrentActorResolver.resolveActiveTenantId(auth)!=null)throw new AccessDeniedException("Stable exact platform subject required");
        var release=releases.readActiveForExecution();return new Context(actor,new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),release,release.compile(registry,Set.of()));}
    private <T>T owned(java.util.function.Supplier<T> operation){if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Baseline selection owns its repeatable-read snapshot");return transaction.execute(tx->operation.get());}
    @Override public Page list(int page,int size){if(page<0||page>100000||size<1||size>100)throw new IllegalArgumentException("Bounded baseline page required");return owned(()->{var context=context();return fenced(context,((registry).requireExecutionPoints(Set.of("tenant.baseline.list")).action()),current->{
        var now=clock.instant();var grants=grants(context,((registry).requireExecutionPoints(Set.of("tenant.baseline.list")).action()),now);
        boolean policy=com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(context.scope(),((registry).requireExecutionPoints(Set.of("tenant.baseline.list")).action()),("tenant-baseline-publication"),grants,context.release().policies());
        if(grants.isEmpty()||!policy)throw new AccessDeniedException("Current baseline list source and policy required");
        var request=request(context,((registry).requireExecutionPoints(Set.of("tenant.baseline.list")).action()),Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(context.actor()))),now);
        var until=now.plusSeconds(5);if(current.validUntil().isBefore(until))until=current.validUntil();
        var plan=new SqlPolicyQueryCompiler().compile(request,grants,context.release().policies(),context.release().platformConstraints(),BINDINGS,until);
        var parameters=new HashMap<String,Object>(plan.parameters());long total=Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*)"+TABLE+plan.predicate(),parameters,Long.class));
        parameters.put("limit",size);parameters.put("offset",(long)page*size);
        var rows=jdbc.queryForList("SELECT b.stable_id,b.stable_version,b.asset_key,b.raw_sha"+TABLE+plan.predicate()+" ORDER BY b.id DESC LIMIT :limit OFFSET :offset",parameters);
        var summaries=new ArrayList<Summary>();for(var row:rows){var publication=publication(row);var snapshot=nativeBaselines.lock(publication.templateAssetId(),publication.templateVersion(),publication.templateSha256());decide(context,((registry).requireExecutionPoints(Set.of("tenant.baseline.list")).action()),("tenant.baseline.list"),publication,current.validUntil());summaries.add(new Summary(snapshot.id(),snapshot.version(),snapshot.key(),snapshot.sha256()));}
        audit.log("PBAC_QUERY",null,null,null,"PLATFORM",null,"tenant-baseline-selection",((registry).requireExecutionPoints(Set.of("tenant.baseline.list")).action()),mapper.writeValueAsString(Map.of("subjectId",Long.toString(context.actor()),"policyEpoch",context.release().epoch(),"page",page,"size",size,"total",total)),"ALLOW","AUTHORIZED_SQL_FILTER");
        return new Page(total,page,size,summaries);
    });});}
    @Override public Definition read(String id,String version){if(id==null||!id.matches("[1-9][0-9]{0,18}")||version==null||!version.matches("[1-9][0-9]{0,9}"))throw new IllegalArgumentException("Explicit native baseline identity/version required");return owned(()->{var context=context();return fenced(context,((registry).requireExecutionPoints(Set.of("tenant.baseline.read")).action()),current->{
        var rows=jdbc.queryForList("SELECT b.stable_id,b.stable_version,b.asset_key,b.raw_sha"+TABLE+"b.id=:id AND b.version=:version",Map.of("id",Long.parseLong(id),"version",Integer.parseInt(version)));if(rows.size()!=1)throw new AccessDeniedException("Chosen tenant baseline unavailable");
        var publication=publication(rows.getFirst());decide(context,((registry).requireExecutionPoints(Set.of("tenant.baseline.read")).action()),("tenant.baseline.read"),publication,current.validUntil());var snapshot=nativeBaselines.lock(id,version,publication.templateSha256());return new Definition(publication,snapshot.payload());
    });});}
    private Summary publication(Map<String,Object> row){return new Summary(row.get("stable_id").toString(),row.get("stable_version").toString(),row.get("asset_key").toString(),row.get("raw_sha").toString());}
    private <T>T fenced(Context context,String action,java.util.function.Function<JdbcPlatformRoleGrantFence.Sources,T> operation){try{return fence.execute(context.actor(),action,operation);}catch(JdbcPlatformRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current native baseline source required",denied);}}
    private List<PolicyModel.Grant> grants(Context context,String action,Instant now){return proofs.read(context.actor(),"PLATFORM",null,action,now).stream().map(proof->new PolicyModel.Grant("source:"+proof.assignmentId()+":"+proof.effectiveRoleId()+":"+proof.permissionId()+":"+proof.lineage(),"assignment:"+proof.assignmentId(),Long.toString(context.actor()),context.scope(),action,("tenant-baseline-publication"),GrantSourceConditions.decode(proof.conditionDocument()),proof.startsAt(),proof.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(proof.authorizationDocument()))).toList();}
    private PolicyModel.Request request(Context context,String action,Map<PolicyModel.Attribute,PolicyModel.Value> facts,Instant now){return new PolicyModel.Request(Long.toString(context.actor()),context.scope(),context.scope(),action,("tenant-baseline-publication"),true,facts,now);}
    private void decide(Context context,String action,String point,Summary publication,Instant validUntil){var now=clock.instant();var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(context.actor())),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"baselineId")),new PolicyModel.Text(publication.templateAssetId()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"baselineVersion")),new PolicyModel.Text(publication.templateVersion()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"baselineKey")),new PolicyModel.Text(publication.templateKey()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"baselineSha256")),new PolicyModel.Text(publication.templateSha256()));
        var snapshot=new PbacExecutionService.Snapshot(publication.templateAssetId(),request(context,action,facts,now),grants(context,action,now),context.bundle(),context.release().epoch(),now,validUntil);
        new PbacExecutionService(registry,ignored->snapshot,clock,record->audit.log("PBAC_DECISION",null,null,null,"PLATFORM",null,"tenant-baseline-selection",action,mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason()),Map.of()).execute(new PbacExecutionService.Invocation(point,publication.templateAssetId()),()->null);
    }
}
