package com.tiny.platform.numbering.pbac;

import com.tiny.platform.numbering.api.NumberingFacade.Invocation;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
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

/** Fixed application commands own the transaction and recheck actual results, including replays. */
public final class PbacNumberingAllocationCommands implements com.tiny.platform.numbering.api.AuthorizedNumberingFacade {
    public record Mutation(long tenant,long actor,String action,long epoch,Map<String,Object> before,Map<String,Object> after) {}
    private record Context(long actor,long tenant,String operation,PolicyRelease release,PolicyModel.Scope scope,List<PolicyModel.Grant> grants,Map<PolicyModel.Attribute,PolicyModel.Value> facts,Instant started,Instant until) {}
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final JdbcTenantRoleGrantFence sources;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final Clock clock;
    private final Duration recentAge;
    private final NumberingFacade domain;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final Consumer<Mutation> mutations;
    public PbacNumberingAllocationCommands(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,Clock clock,ZoneId zone,Duration recentAge,NumberingFacade domain,Consumer<PbacExecutionService.AuditRecord> audit,Consumer<Mutation> mutations){
        this.jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.sources=new JdbcTenantRoleGrantFence(source,zone,clock);this.releases=releases;this.registry=registry;this.clock=clock;this.recentAge=recentAge;this.domain=domain;this.audit=audit;this.mutations=mutations;
        if(recentAge.isNegative()||recentAge.isZero())throw new IllegalArgumentException("Positive authentication age required");
        transaction=new TransactionTemplate(manager);transaction.setTimeout(10);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }
    @Override public GeneratedNumber generateAndBind(GenerateNumberCommand command){Objects.requireNonNull(command);return execute("generate",context->{
        var proposed=creation(context,command.ruleCode(),command.requestId(),command.businessType(),command.businessId(),"BOUND");var before=byRequest(context,command.ruleCode(),command.requestId());authorize(context,before,proposed);
        var result=domain.generateAndBind(new GenerateNumberCommand(command.ruleCode(),command.requestId(),command.businessType(),command.businessId(),command.variables(),invocation(context)));
        finish(context,before,current(context,result.allocationId()));return result;
    });}
    @Override public GeneratedNumber registerManualAndBind(RegisterManualNumberCommand command){Objects.requireNonNull(command);return execute("manual",context->{
        var proposed=creation(context,command.ruleCode(),command.requestId(),command.businessType(),command.businessId(),"BOUND");put(proposed,"documentNumber",command.number(),128);put(proposed,"reason",command.reason(),500);proposed.put("sourceType","MANUAL");var before=byRequest(context,command.ruleCode(),command.requestId());authorize(context,before,proposed);
        var result=domain.registerManualAndBind(new RegisterManualNumberCommand(command.ruleCode(),command.requestId(),command.businessType(),command.businessId(),command.number(),command.reason(),invocation(context)));
        finish(context,before,current(context,result.allocationId()),command.reason());return result;
    });}
    @Override public GeneratedNumber reserve(ReserveNumberCommand command){Objects.requireNonNull(command);return execute("reserve",context->{
        var proposed=creation(context,command.ruleCode(),command.requestId(),command.businessType(),null,"RESERVED");var before=byRequest(context,command.ruleCode(),command.requestId());authorize(context,before,proposed);
        var result=domain.reserve(new ReserveNumberCommand(command.ruleCode(),command.requestId(),command.businessType(),command.variables(),command.expiresAt(),invocation(context)));
        finish(context,before,current(context,result.allocationId()));return result;
    });}
    @Override public GeneratedNumber bind(BindNumberCommand command){Objects.requireNonNull(command);return execute("bind",context->{
        var before=current(context,command.allocationId());var proposed=new HashMap<>(before);put(proposed,"businessType",command.businessType(),64);put(proposed,"businessId",command.businessId(),128);proposed.put("status","BOUND");authorize(context,before,proposed);
        var result=domain.bind(command);finish(context,before,current(context,result.allocationId()));return result;
    });}
    @Override public void release(ReleaseNumberCommand command){Objects.requireNonNull(command);execute("release",context->{transition(context,command.allocationId(),command.reason(),"RELEASED",()->domain.release(command));return null;});}
    @Override public void voidNumber(VoidNumberCommand command){Objects.requireNonNull(command);execute("void",context->{transition(context,command.allocationId(),command.reason(),"VOIDED",()->domain.voidNumber(command));return null;});}
    @Override public GeneratedNumber replace(ReplaceNumberCommand command){Objects.requireNonNull(command);return execute("replace",context->{
        var before=current(context,command.originalAllocationId());lockRule(context,command.ruleCode());var proposed=new HashMap<>(before);proposed.put("status","VOIDED");put(proposed,"reason",command.reason(),500);authorize(context,before,proposed);
        var replacement=new HashMap<String,Object>();replacement.put("ownerTenantId",Long.toString(context.tenant()));put(replacement,"ruleCode",command.ruleCode(),64);replacement.put("status","BOUND");for(String field:List.of("businessType","businessId"))if(before.get(field)!=null)replacement.put(field,before.get(field));authorize(context,Map.of(),replacement);
        var result=domain.replace(command);finish(context,before,current(context,command.originalAllocationId()),command.reason());finish(context,Map.of(),current(context,result.allocationId()),command.reason());return result;
    });}
    private void transition(Context context,long id,String reason,String status,Runnable mutation){var before=current(context,id);var proposed=new HashMap<>(before);proposed.put("status",status);put(proposed,"reason",reason,500);authorize(context,before,proposed);mutation.run();finish(context,before,current(context,id),reason);}
    private Map<String,Object> creation(Context context,String rule,String request,String type,String business,String status){lockRule(context,rule);var proposed=new HashMap<String,Object>();proposed.put("ownerTenantId",Long.toString(context.tenant()));put(proposed,"ruleCode",rule,64);put(proposed,"requestId",request,128);put(proposed,"businessType",type,64);if(business!=null)put(proposed,"businessId",business,128);proposed.put("status",status);return proposed;}
    private void lockRule(Context context,String code){put(new HashMap<>(),"ruleCode",code,64);var rows=jdbc.queryForList("SELECT r.id,v.gap_policy FROM document_number_rule r JOIN document_number_rule_version v ON v.id=r.current_version_id AND v.tenant_id=r.tenant_id WHERE r.tenant_id=? AND BINARY r.rule_code=BINARY ? AND r.status='ENABLED' AND v.status='PUBLISHED' FOR SHARE",Long.toString(context.tenant()),code);if(rows.size()!=1)throw new AccessDeniedException("Current published tenant rule required");if("REGULATED_LEDGER".equals(rows.getFirst().get("gap_policy")))throw new AccessDeniedException("Regulatory rules require a composite regulatory operation");}
    private static final String PROJECTION="SELECT id,tenant_id AS ownerTenantId,rule_code AS ruleCode,rule_version AS ruleVersion,business_type AS businessType,business_id AS businessId,document_number AS documentNumber,sequence_value AS sequenceValue,status,source_type AS sourceType,request_id AS requestId FROM document_number_allocation";
    private Map<String,Object> current(Context context,long id){if(id<=0)throw new IllegalArgumentException("Positive allocation required");var rows=jdbc.queryForList(PROJECTION+" WHERE tenant_id=? AND id=? FOR UPDATE",Long.toString(context.tenant()),id);if(rows.size()!=1)throw new AccessDeniedException("Current tenant allocation required");requireUnregulated(context,id);return rows.getFirst();}
    private Map<String,Object> byRequest(Context context,String rule,String request){var rows=jdbc.queryForList(PROJECTION+" WHERE tenant_id=? AND BINARY rule_code=BINARY ? AND BINARY request_id=BINARY ? LIMIT 2 FOR UPDATE",Long.toString(context.tenant()),rule,request);if(rows.size()>1)throw new AccessDeniedException("Ambiguous allocation request");if(!rows.isEmpty())requireUnregulated(context,((Number)rows.getFirst().get("id")).longValue());return rows.isEmpty()?Map.of():rows.getFirst();}
    private void requireUnregulated(Context context,long allocation){if(!jdbc.queryForList("SELECT id FROM numbering_regulatory_ledger WHERE tenant_id=? AND allocation_id=? LIMIT 1 FOR SHARE",Long.toString(context.tenant()),allocation).isEmpty())throw new AccessDeniedException("Regulatory allocations require their composite governance operation");}
    private void finish(Context context,Map<String,Object> before,Map<String,Object> after,String reason){var proposed=new HashMap<>(after);put(proposed,"reason",reason,500);finish(context,before,proposed);}
    private void finish(Context context,Map<String,Object> before,Map<String,Object> after){authorize(context,before,after);mutations.accept(new Mutation(context.tenant(),context.actor(),((registry).requireExecutionPoints(switch(String.valueOf((context.operation()))){case "bind" -> Set.of("numbering.allocation.bind"); case "manual" -> Set.of("numbering.allocation.manual"); case "release" -> Set.of("numbering.allocation.release"); case "void" -> Set.of("numbering.allocation.void"); case "reserve" -> Set.of("numbering.allocation.reserve"); case "generate" -> Set.of("numbering.allocation.generate"); case "replace" -> Set.of("numbering.allocation.replace"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),context.release().epoch(),Collections.unmodifiableMap(new HashMap<>(before)),Collections.unmodifiableMap(new HashMap<>(after))));fresh(context);}
    private void authorize(Context context,Map<String,Object> before,Map<String,Object> after){var facts=new HashMap<>(context.facts());facts(facts,"",before);facts(facts,"proposed",after);String target=Objects.toString(before.get("id"),Objects.toString(after.get("id"),"new"));
        var request=new PolicyModel.Request(Long.toString(context.actor()),context.scope(),context.scope(),((registry).requireExecutionPoints(switch(String.valueOf((context.operation()))){case "bind" -> Set.of("numbering.allocation.bind"); case "manual" -> Set.of("numbering.allocation.manual"); case "release" -> Set.of("numbering.allocation.release"); case "void" -> Set.of("numbering.allocation.void"); case "reserve" -> Set.of("numbering.allocation.reserve"); case "generate" -> Set.of("numbering.allocation.generate"); case "replace" -> Set.of("numbering.allocation.replace"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("numbering-allocation-command"),true,facts,clock.instant());
        var snapshot=new PbacExecutionService.Snapshot(target,request,context.grants(),context.release().compile(registry,Set.of()),context.release().epoch(),context.started(),context.until());
        new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(("numbering.allocation."+(context.operation())),target),()->null);
    }
    private static void facts(Map<PolicyModel.Attribute,PolicyModel.Value> facts,String prefix,Map<String,Object> row){facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(((prefix).isEmpty()?("exists"):(prefix)+Character.toUpperCase(("exists").charAt(0))+("exists").substring(1))))),new PolicyModel.Flag(row.containsKey("id")));row.forEach((key,value)->{var attribute=(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(((prefix).isEmpty()?(key):(prefix)+Character.toUpperCase((key).charAt(0))+(key).substring(1)))));var type=com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("numbering.allocation.generate").attributeSchema().attributes().get(attribute);if(type==null||value==null||value.toString().isBlank())return;facts.put(attribute,type==AttributeSchema.Type.INTEGER?new PolicyModel.IntegerValue(((Number)value).longValue()):new PolicyModel.Text(value.toString()));});}
    private <T>T execute(String operation,Function<Context,T> work){
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Allocation command must own its current transaction");
        var authentication=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(authentication),tenant=TenantContext.getActiveTenantId();
        if(authentication==null||!authentication.isAuthenticated()||authentication instanceof AnonymousAuthenticationToken||actor==null||actor<=0||tenant==null||tenant<=0||!"TENANT".equals(TenantContext.getActiveScopeType())||!tenant.equals(TenantContext.getActiveScopeId())||!tenant.equals(ActiveTenantResponseSupport.resolveActiveTenantId(authentication)))throw new AccessDeniedException("Current exact allocation tenant required");
        try{return transaction.execute(tx->{var release=releases.readActiveForExecution();release.compile(registry,Set.of());return sources.execute(actor,tenant,((registry).requireExecutionPoints(switch(String.valueOf((operation))){case "bind" -> Set.of("numbering.allocation.bind"); case "manual" -> Set.of("numbering.allocation.manual"); case "release" -> Set.of("numbering.allocation.release"); case "void" -> Set.of("numbering.allocation.void"); case "reserve" -> Set.of("numbering.allocation.reserve"); case "generate" -> Set.of("numbering.allocation.generate"); case "replace" -> Set.of("numbering.allocation.replace"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),authority->{
            Instant started=clock.instant();var proof=RecentAuthenticationFacts.evaluate(authentication,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,started,recentAge);Instant until=authority.validUntil();
            var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,tenant.toString());var grants=authority.grants().stream().map(grant->new PolicyModel.Grant("assignment:"+grant.assignmentId()+":role:"+grant.effectiveRoleId()+":permission:"+grant.permissionId(),"tenant-assignment:"+grant.assignmentId(),actor.toString(),scope,grant.action(),("numbering-allocation-command"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(grant.conditionDocument()),grant.startsAt(),grant.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(grant.authorizationDocument()))).toList();
            var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(proof.state().name()));var policyRequest=new PolicyModel.Request(actor.toString(),scope,scope,((registry).requireExecutionPoints(switch(String.valueOf((operation))){case "bind" -> Set.of("numbering.allocation.bind"); case "manual" -> Set.of("numbering.allocation.manual"); case "release" -> Set.of("numbering.allocation.release"); case "void" -> Set.of("numbering.allocation.void"); case "reserve" -> Set.of("numbering.allocation.reserve"); case "generate" -> Set.of("numbering.allocation.generate"); case "replace" -> Set.of("numbering.allocation.replace"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("numbering-allocation-command"),true,facts,started);
            until=PolicyFactDependencies.constrainDeadline(policyRequest,grants,release.policies(),release.platformConstraints(),proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),proof.validUntil()):Map.of(),until);
            var context=new Context(actor,tenant,operation,release,scope,grants,facts,started,until);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh(context);}});var original=com.tiny.platform.numbering.core.NumberingInvocationContext.current();com.tiny.platform.numbering.core.NumberingInvocationContext.set(invocation(context));try{T result=work.apply(context);fresh(context);return result;}finally{com.tiny.platform.numbering.core.NumberingInvocationContext.set(original);}
        });});}catch(JdbcTenantRoleGrantFence.SourceRejected rejected){throw new AccessDeniedException("Current allocation source required",rejected);}
    }
    private Invocation invocation(Context context){return new Invocation("PBAC_APPLICATION",Long.toString(context.actor()),null);}
    private void fresh(Context context){if(clock.instant().isBefore(context.started())||!clock.instant().isBefore(context.until()))throw new AccessDeniedException("Allocation authority expired");}
    private static void put(Map<String,Object> target,String key,String value,int max){if(value==null||value.isBlank()||value.length()>max||!value.equals(value.trim())||value.codePoints().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Canonical bounded "+key+" required");target.put(key,value);}
}
