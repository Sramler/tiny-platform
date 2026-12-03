package com.tiny.platform.numbering.pbac;

import com.tiny.platform.numbering.api.NumberingFacade.Invocation;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.*;
import com.tiny.platform.numbering.api.*;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Final boundary for opaque external identifiers and relationships; no referenced-entity authority is implied. */
public final class PbacNumberingBusinessFlowOperations implements com.tiny.platform.numbering.api.AuthorizedNumberingBusinessFlowFacade {
    public record Mutation(long tenant,long actor,String action,long epoch,Map<String,Object> before,Map<String,Object> after) {}
    private record Context(long actor,long tenant,String operation,PolicyRelease release,PolicyModel.Scope scope,List<PolicyModel.Grant> grants,Map<PolicyModel.Attribute,PolicyModel.Value> facts,Instant started,Instant until) {}
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final JdbcTenantRoleGrantFence sources;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final Clock clock;
    private final Duration recentAge;
    private final ZoneId zone;
    private final NumberingBusinessFlowFacade domain;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final Consumer<Mutation> mutations;
    public PbacNumberingBusinessFlowOperations(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,Clock clock,ZoneId zone,Duration recentAge,NumberingBusinessFlowFacade domain,Consumer<PbacExecutionService.AuditRecord> audit,Consumer<Mutation> mutations){
        this.jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.sources=new JdbcTenantRoleGrantFence(source,zone,clock);this.releases=releases;this.registry=registry;this.clock=clock;this.recentAge=recentAge;this.zone=zone;this.domain=domain;this.audit=audit;this.mutations=mutations;
        if(recentAge.isNegative()||recentAge.isZero())throw new IllegalArgumentException("Positive authentication age required");
        transaction=new TransactionTemplate(manager);transaction.setTimeout(10);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }


    private static final String EXTERNAL="numbering_external_identifier",RELATION="numbering_business_relation";
    private static final Map<String,String> COMMON=Map.of("id","id","ownerTenantId","tenant_id","createdByUserId","created_by_user_id");
    private static final Map<String,String> EXTERNAL_FIELDS=Map.of("aggregateType","aggregate_type","aggregateId","aggregate_id","externalSystem","external_system","externalType","external_type","externalNumber","external_number");
    private static final Map<String,String> RELATION_FIELDS=Map.of("relationType","relation_type","sourceType","source_type","sourceId","source_id","targetType","target_type","targetId","target_id");
    @Override public ExternalNumberMapping registerExternalNumber(RegisterExternalNumberCommand input){
        Objects.requireNonNull(input);var command=new RegisterExternalNumberCommand(input.aggregateType(),input.aggregateId(),input.externalSystem(),input.externalType(),input.externalNumber(),metadata(input.metadata()),input.requestId());
        return execute("external:register",context->{
            var proposed=base(context,"EXTERNAL");put(proposed,"aggregateType",command.aggregateType(),64);put(proposed,"aggregateId",command.aggregateId(),128);put(proposed,"externalSystem",command.externalSystem(),64);put(proposed,"externalType",command.externalType(),64);put(proposed,"externalNumber",command.externalNumber(),256);put(new HashMap<>(),"requestId",command.requestId(),128);
            String hash=fingerprint(context,List.of(command.aggregateType(),command.aggregateId(),command.externalSystem(),command.externalType(),command.externalNumber(),command.requestId()),command.metadata());
            var before=receipt(context,EXTERNAL,command.requestId(),hash);authorize(context,before,proposed);
            var result=domain.registerExternalNumber(command);
            if(before.isEmpty())stamp(context,EXTERNAL,result.id(),hash);
            finish(context,before,row(context,EXTERNAL,result.id()));return result;
        });
    }
    @Override public BusinessNumberRelation link(LinkBusinessNumberCommand input){
        Objects.requireNonNull(input);var command=new LinkBusinessNumberCommand(input.relationType(),input.sourceType(),input.sourceId(),input.targetType(),input.targetId(),metadata(input.metadata()),input.requestId());
        return execute("relation:link",context->{
            if(command.relationType()==null)throw new IllegalArgumentException("Relation type required");
            var proposed=base(context,"RELATION");proposed.put("relationType",command.relationType().name());put(proposed,"sourceType",command.sourceType(),64);put(proposed,"sourceId",command.sourceId(),128);put(proposed,"targetType",command.targetType(),64);put(proposed,"targetId",command.targetId(),128);put(new HashMap<>(),"requestId",command.requestId(),128);
            String hash=fingerprint(context,List.of(command.relationType().name(),command.sourceType(),command.sourceId(),command.targetType(),command.targetId(),command.requestId()),command.metadata());
            var before=receipt(context,RELATION,command.requestId(),hash);authorize(context,before,proposed);
            var result=domain.link(command);if(before.isEmpty())stamp(context,RELATION,result.id(),hash);
            finish(context,before,row(context,RELATION,result.id()));return result;
        });
    }
    private static Map<String,String> metadata(Map<String,String> input){
        if(input==null)return Map.of();if(input.size()>100)throw new IllegalArgumentException("Metadata budget exceeded");
        var copy=Map.copyOf(input);copy.forEach((key,value)->{if(key.isBlank()||key.length()>128||value.length()>4096)throw new IllegalArgumentException("Bounded metadata required");});return copy;
    }
    private static Map<String,Object> base(Context context,String kind){var row=new HashMap<String,Object>();row.put("ownerTenantId",Long.toString(context.tenant()));row.put("createdByUserId",Long.toString(context.actor()));row.put("recordKind",kind);return row;}
    private Map<String,Object> receipt(Context context,String table,String request,String fingerprint){
        // Deliberately use the unique index's collation; a case-variant must not steal an existing receipt.
        var rows=jdbc.queryForList("SELECT id,request_id,request_fingerprint FROM "+table+" WHERE tenant_id=? AND request_id=? FOR UPDATE",Long.toString(context.tenant()),request);
        if(rows.size()>1)throw new AccessDeniedException("Ambiguous flow receipt");if(rows.isEmpty())return Map.of();var existing=rows.getFirst();
        if(!request.equals(existing.get("request_id"))||!fingerprint.equals(existing.get("request_fingerprint")))throw new AccessDeniedException("Current complete flow receipt required");
        return row(context,table,existing.get("id").toString());
    }
    private void stamp(Context context,String table,String id,String hash){
        if(jdbc.update("UPDATE "+table+" SET created_by_user_id=?,request_fingerprint=? WHERE tenant_id=? AND id=? AND created_by_user_id IS NULL AND request_fingerprint IS NULL",context.actor(),hash,Long.toString(context.tenant()),id)!=1)throw new AccessDeniedException("New flow receipt required");
    }
    private static Map<String,String> fields(String table){var fields=new LinkedHashMap<>(COMMON);fields.putAll(table.equals(EXTERNAL)?EXTERNAL_FIELDS:RELATION_FIELDS);return fields;}
    private static String select(String table){return "SELECT "+fields(table).entrySet().stream().map(field->"r."+field.getValue()+" AS "+field.getKey()).collect(java.util.stream.Collectors.joining(","))+",r.metadata_json AS metadataJson,r.request_id AS requestId,r.created_at AS createdAt FROM "+table+" r";}
    private Map<String,Object> row(Context context,String table,String id){var rows=jdbc.queryForList(select(table)+" WHERE r.tenant_id=? AND r.id=? FOR UPDATE",Long.toString(context.tenant()),id);if(rows.size()!=1)throw new AccessDeniedException("Current flow resource required");var row=rows.getFirst();row.put("recordKind",table.equals(EXTERNAL)?"EXTERNAL":"RELATION");return row;}
    private void finish(Context context,Map<String,Object> before,Map<String,Object> after){authorize(context,before,after);mutations.accept(new Mutation(context.tenant(),context.actor(),((registry).requireExecutionPoints(switch(String.valueOf((context.operation()))){case "external:register" -> Set.of("numbering.flow.external.register"); case "relation:list" -> Set.of("numbering.flow.relation.list"); case "external:list" -> Set.of("numbering.flow.external.list"); case "relation:link" -> Set.of("numbering.flow.relation.link"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),context.release().epoch(),Collections.unmodifiableMap(new HashMap<>(before)),Collections.unmodifiableMap(new HashMap<>(after))));fresh(context);}
    @Override public List<ExternalNumberMapping> externalNumbers(String type,String id){return query("external:list",EXTERNAL,type,id).stream().map(row->new ExternalNumberMapping(text(row,"id"),text(row,"aggregateType"),text(row,"aggregateId"),text(row,"externalSystem"),text(row,"externalType"),text(row,"externalNumber"),text(row,"metadataJson"),text(row,"requestId"),timestamp(row.get("createdAt")))).toList();}
    @Override public List<BusinessNumberRelation> relations(String type,String id){return query("relation:list",RELATION,type,id).stream().map(row->new BusinessNumberRelation(text(row,"id"),BusinessNumberRelationType.valueOf(text(row,"relationType")),text(row,"sourceType"),text(row,"sourceId"),text(row,"targetType"),text(row,"targetId"),text(row,"metadataJson"),text(row,"requestId"),timestamp(row.get("createdAt")))).toList();}
    private List<Map<String,Object>> query(String operation,String table,String type,String id){
        put(new HashMap<>(),"referenceType",type,64);put(new HashMap<>(),"referenceId",id,128);
        return execute(operation,context->{
            String action=((registry).requireExecutionPoints(switch(String.valueOf((operation))){case "external:register" -> Set.of("numbering.flow.external.register"); case "relation:list" -> Set.of("numbering.flow.relation.list"); case "external:list" -> Set.of("numbering.flow.external.list"); case "relation:link" -> Set.of("numbering.flow.relation.link"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());
            if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(context.scope(),action,("numbering-business-flow"),context.grants(),context.release().policies()))throw new AccessDeniedException("Current business flow query policy required");
            if(jdbc.queryForList("SELECT id FROM "+table+" WHERE tenant_id=? ORDER BY id LIMIT 10001 FOR SHARE",Long.toString(context.tenant())).size()>10000)throw new AccessDeniedException("Flow fact budget exceeded");
            var bindings=new LinkedHashMap<PolicyModel.Attribute,String>();
            for(String prefix:List.of("","proposed")){
                fields(table).forEach((field,column)->bindings.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(((prefix).isEmpty()?(field):(prefix)+Character.toUpperCase((field).charAt(0))+(field).substring(1))))),"r."+column));
                bindings.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(((prefix).isEmpty()?("exists"):(prefix)+Character.toUpperCase(("exists").charAt(0))+("exists").substring(1))))),"c.present");bindings.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(((prefix).isEmpty()?("recordKind"):(prefix)+Character.toUpperCase(("recordKind").charAt(0))+("recordKind").substring(1))))),"c.kind");
            }
            var request=new PolicyModel.Request(Long.toString(context.actor()),context.scope(),context.scope(),action,("numbering-business-flow"),true,context.facts(),clock.instant());
            var plan=new SqlPolicyQueryCompiler().compile(request,context.grants(),context.release().policies(),context.release().platformConstraints(),new SqlPolicyQueryCompiler.Bindings("r.tenant_id",bindings,com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("numbering.flow.external.register").attributeSchema()),context.until());
            var parameters=new HashMap<String,Object>(plan.parameters());parameters.put("owner",Long.toString(context.tenant()));parameters.put("type",type);parameters.put("id",id);
            String reference=table.equals(EXTERNAL)?"BINARY r.aggregate_type=BINARY :type AND BINARY r.aggregate_id=BINARY :id":"((BINARY r.source_type=BINARY :type AND BINARY r.source_id=BINARY :id) OR (BINARY r.target_type=BINARY :type AND BINARY r.target_id=BINARY :id))";
            String kind=table.equals(EXTERNAL)?"EXTERNAL":"RELATION";
            String sql=select(table)+" JOIN (SELECT 1 AS present,'"+kind+"' AS kind) c ON TRUE WHERE r.tenant_id=:owner AND ("+reference+") AND ("+plan.predicate()+") ORDER BY r.created_at,r.id LIMIT 201";
            var named=new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc);
            // Bound transfer before materializing potentially large historical JSON values.
            Long bytes=named.queryForObject("SELECT COALESCE(SUM(2*OCTET_LENGTH(CAST(metadataJson AS CHAR))+4096),0) FROM ("+sql+") bounded",parameters,Long.class);
            if(bytes==null||bytes>1024*1024)throw new AccessDeniedException("Flow response budget exceeded");
            var rows=named.queryForList(sql,parameters);
            if(rows.size()>200)throw new AccessDeniedException("Flow response budget exceeded");
            for(var row:rows){row.put("recordKind",kind);authorize(context,row,row);}
            audit.accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation(("numbering.flow."+(operation).replace(':','.')),"query"),Long.toString(context.actor()),context.scope(),new PolicyModel.Decision(PolicyModel.Outcome.ALLOW,"QUERY_FILTER_REQUIRED",Set.of(),Set.of(),Set.of()),context.release().epoch(),clock.instant()));return List.copyOf(rows);
        });
    }
    private static String text(Map<String,Object> row,String key){return row.get(key).toString();}
    private Instant timestamp(Object value){return (value instanceof java.sql.Timestamp time?time.toLocalDateTime():(LocalDateTime)value).atZone(zone).toInstant();}
    private String fingerprint(Context context,List<String> values,Map<String,String> metadata){var out=new StringBuilder();token(out,context.operation());token(out,Long.toString(context.tenant()));token(out,Long.toString(context.actor()));for(String value:values)token(out,value);new TreeMap<>(metadata).forEach((key,value)->{token(out,key);token(out,value);});try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(out.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
    private static void token(StringBuilder out,String value){out.append(value.length()).append(':').append(value);}

    private void authorize(Context context,Map<String,Object> before,Map<String,Object> after){var facts=new HashMap<>(context.facts());facts(facts,"",before);facts(facts,"proposed",after);String target=Objects.toString(before.get("id"),Objects.toString(after.get("id"),"new"));
        var request=new PolicyModel.Request(Long.toString(context.actor()),context.scope(),context.scope(),((registry).requireExecutionPoints(switch(String.valueOf((context.operation()))){case "external:register" -> Set.of("numbering.flow.external.register"); case "relation:list" -> Set.of("numbering.flow.relation.list"); case "external:list" -> Set.of("numbering.flow.external.list"); case "relation:link" -> Set.of("numbering.flow.relation.link"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("numbering-business-flow"),true,facts,clock.instant());
        var snapshot=new PbacExecutionService.Snapshot(target,request,context.grants(),context.release().compile(registry,Set.of()),context.release().epoch(),context.started(),context.until());
        new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(("numbering.flow."+(context.operation()).replace(':','.')),target),()->null);
    }
    private static void facts(Map<PolicyModel.Attribute,PolicyModel.Value> facts,String prefix,Map<String,Object> row){facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(((prefix).isEmpty()?("exists"):(prefix)+Character.toUpperCase(("exists").charAt(0))+("exists").substring(1))))),new PolicyModel.Flag(row.containsKey("id")));row.forEach((key,value)->{var attribute=(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(((prefix).isEmpty()?(key):(prefix)+Character.toUpperCase((key).charAt(0))+(key).substring(1)))));var type=com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("numbering.flow.external.register").attributeSchema().attributes().get(attribute);if(type==null||value==null||value.toString().isBlank())return;facts.put(attribute,type==AttributeSchema.Type.INTEGER?new PolicyModel.IntegerValue(((Number)value).longValue()):new PolicyModel.Text(value.toString()));});}
    private <T>T execute(String operation,Function<Context,T> work){
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Business flow operation must own its current transaction");
        var authentication=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(authentication),tenant=TenantContext.getActiveTenantId();
        if(authentication==null||!authentication.isAuthenticated()||authentication instanceof AnonymousAuthenticationToken||actor==null||actor<=0||tenant==null||tenant<=0||!"TENANT".equals(TenantContext.getActiveScopeType())||!tenant.equals(TenantContext.getActiveScopeId())||!tenant.equals(ActiveTenantResponseSupport.resolveActiveTenantId(authentication)))throw new AccessDeniedException("Current exact business flow tenant required");
        try{return transaction.execute(tx->{var release=releases.readActiveForExecution();release.compile(registry,Set.of());return sources.execute(actor,tenant,((registry).requireExecutionPoints(switch(String.valueOf((operation))){case "external:register" -> Set.of("numbering.flow.external.register"); case "relation:list" -> Set.of("numbering.flow.relation.list"); case "external:list" -> Set.of("numbering.flow.external.list"); case "relation:link" -> Set.of("numbering.flow.relation.link"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),authority->{
            Instant started=clock.instant();var proof=RecentAuthenticationFacts.evaluate(authentication,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,started,recentAge);Instant until=authority.validUntil();
            var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,tenant.toString());var grants=authority.grants().stream().map(grant->new PolicyModel.Grant("assignment:"+grant.assignmentId()+":role:"+grant.effectiveRoleId()+":permission:"+grant.permissionId(),"tenant-assignment:"+grant.assignmentId(),actor.toString(),scope,grant.action(),("numbering-business-flow"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(grant.conditionDocument()),grant.startsAt(),grant.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(grant.authorizationDocument()))).toList();
            var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(proof.state().name()));var policyRequest=new PolicyModel.Request(actor.toString(),scope,scope,((registry).requireExecutionPoints(switch(String.valueOf((operation))){case "external:register" -> Set.of("numbering.flow.external.register"); case "relation:list" -> Set.of("numbering.flow.relation.list"); case "external:list" -> Set.of("numbering.flow.external.list"); case "relation:link" -> Set.of("numbering.flow.relation.link"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("numbering-business-flow"),true,facts,started);
            until=PolicyFactDependencies.constrainDeadline(policyRequest,grants,release.policies(),release.platformConstraints(),proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),proof.validUntil()):Map.of(),until);
            var context=new Context(actor,tenant,operation,release,scope,grants,facts,started,until);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh(context);}});var original=com.tiny.platform.numbering.core.NumberingInvocationContext.current();com.tiny.platform.numbering.core.NumberingInvocationContext.set(invocation(context));try{T result=work.apply(context);fresh(context);return result;}finally{com.tiny.platform.numbering.core.NumberingInvocationContext.set(original);}
        });});}catch(JdbcTenantRoleGrantFence.SourceRejected rejected){throw new AccessDeniedException("Current business flow source required",rejected);}
    }
    private Invocation invocation(Context context){return new Invocation("PBAC_APPLICATION",Long.toString(context.actor()),null);}
    private void fresh(Context context){if(clock.instant().isBefore(context.started())||!clock.instant().isBefore(context.until()))throw new AccessDeniedException("Business flow authority expired");}
    private static void put(Map<String,Object> target,String key,String value,int max){if(value==null||value.isBlank()||value.length()>max||!value.equals(value.trim())||value.codePoints().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Canonical bounded "+key+" required");target.put(key,value);}
}
