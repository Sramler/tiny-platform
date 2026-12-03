package com.tiny.platform.numbering.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Package-private transaction owner. Only fixed numbering rule operations expose public entrypoints. */
final class NumberingRuleTransaction {
    record Context(OperationRegistry registry,long actor,Long tenant,String kind,String verb,PolicyRelease release,PolicyModel.Scope scope,List<PolicyModel.Grant> grants,
                   Map<PolicyModel.Attribute,PolicyModel.Value> facts,Instant until) {
        String action(){return ((registry).requireExecutionPoints(switch(String.valueOf((kind)) + "|" + String.valueOf((verb))){case "audit|","audit|.","audit|action","audit|actorId","audit|audit","audit|code","audit|copy","audit|create","audit|currentVersion","audit|delete","audit|detailed-preview","audit|duplicatePolicy","audit|encodingMode","audit|entryPoint","audit|exists","audit|gapPolicy","audit|id","audit|identifier","audit|initialValue","audit|list","audit|lockVersion","audit|maxValue","audit|numbering-rule","audit|numbering-rule-audit","audit|numbering.","audit|ownerTenantId","audit|pattern","audit|preview","audit|proposed","audit|publish","audit|publishAt","audit|read","audit|reason","audit|requestedBy","audit|resetCycle","audit|retire","audit|rule","audit|ruleStatus","audit|sampleSequence","audit|save","audit|save-structured","audit|schedule","audit|scheduled-publish","audit|status","audit|step","audit|structured","audit|synchronizationPolicy","audit|timezone","audit|update","audit|update-structured","audit|version","audit|versionLock","audit|versions" -> Set.of("numbering.audit.list"); case "rule|retire" -> Set.of("numbering.rule.retire"); case "rule|publish" -> Set.of("numbering.rule.publish","numbering.rule.schedule","numbering.rule.scheduled-publish"); case "rule|read" -> Set.of("numbering.rule.list","numbering.rule.structured","numbering.rule.versions"); case "rule|delete" -> Set.of("numbering.rule.delete"); case "rule|preview" -> Set.of("numbering.rule.detailed-preview","numbering.rule.preview"); case "rule|update" -> Set.of("numbering.rule.update-structured"); case "rule|create" -> Set.of("numbering.rule.copy","numbering.rule.save","numbering.rule.save-structured"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());}
        String resource(){return ((kind).equals("audit")?"numbering-rule-audit":"numbering-rule");}
    }
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPort riskFacts;
    private final ZoneId zone;
    private final com.tiny.platform.identityaccess.application.port.DelegationAuthority delegation;
    private final NumberingPublicationResourceResolver publicationResources;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final JdbcTenantRoleGrantFence grants;
    private final JdbcPlatformRoleGrantFence platformGrants;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final Duration recentAge;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    NumberingRuleTransaction(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Duration recentAge,Consumer<PbacExecutionService.AuditRecord> audit,com.tiny.platform.identityaccess.application.port.DelegationAuthority delegation,com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPort riskFacts) {
        this.riskFacts=Objects.requireNonNull(riskFacts);
        jdbc=new org.springframework.jdbc.core.JdbcTemplate(source);this.zone=Objects.requireNonNull(zone);this.delegation=Objects.requireNonNull(delegation);publicationResources=new NumberingPublicationResourceResolver(source,zone,registry);
        this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);this.clock=Objects.requireNonNull(clock);
        this.recentAge=Objects.requireNonNull(recentAge);this.audit=Objects.requireNonNull(audit);
        if(recentAge.isZero()||recentAge.isNegative())throw new IllegalArgumentException("Positive authentication age required");
        grants=new JdbcTenantRoleGrantFence(source,zone,clock);platformGrants=new JdbcPlatformRoleGrantFence(source,zone,clock);transaction=new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    <T>T execute(String kind,String verb,Function<Context,T> operation) {
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Numbering rule operation must own its current transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth);Long tenant=TenantContext.getActiveTenantId();
        boolean platform="PLATFORM".equals(TenantContext.getActiveScopeType())&&tenant==null&&TenantContext.getActiveScopeId()==null&&ActiveTenantResponseSupport.resolveActiveTenantId(auth)==null;
        boolean scoped="TENANT".equals(TenantContext.getActiveScopeType())&&tenant!=null&&tenant>0&&tenant.equals(TenantContext.getActiveScopeId())&&tenant.equals(ActiveTenantResponseSupport.resolveActiveTenantId(auth));
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0||(!platform&&!scoped))throw new AccessDeniedException("Current exact numbering owner scope required");
        var scope=new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":tenant.toString());
        try{return transaction.execute(tx->{var release=releases.readActiveForExecution();release.compile(registry,Set.of());
            if(platform)return platformGrants.execute(actor,((registry).requireExecutionPoints(switch(String.valueOf((kind)) + "|" + String.valueOf((verb))){case "audit|","audit|.","audit|action","audit|actorId","audit|audit","audit|code","audit|copy","audit|create","audit|currentVersion","audit|delete","audit|detailed-preview","audit|duplicatePolicy","audit|encodingMode","audit|entryPoint","audit|exists","audit|gapPolicy","audit|id","audit|identifier","audit|initialValue","audit|list","audit|lockVersion","audit|maxValue","audit|numbering-rule","audit|numbering-rule-audit","audit|numbering.","audit|ownerTenantId","audit|pattern","audit|preview","audit|proposed","audit|publish","audit|publishAt","audit|read","audit|reason","audit|requestedBy","audit|resetCycle","audit|retire","audit|rule","audit|ruleStatus","audit|sampleSequence","audit|save","audit|save-structured","audit|schedule","audit|scheduled-publish","audit|status","audit|step","audit|structured","audit|synchronizationPolicy","audit|timezone","audit|update","audit|update-structured","audit|version","audit|versionLock","audit|versions" -> Set.of("numbering.audit.list"); case "rule|retire" -> Set.of("numbering.rule.retire"); case "rule|publish" -> Set.of("numbering.rule.publish","numbering.rule.schedule","numbering.rule.scheduled-publish"); case "rule|read" -> Set.of("numbering.rule.list","numbering.rule.structured","numbering.rule.versions"); case "rule|delete" -> Set.of("numbering.rule.delete"); case "rule|preview" -> Set.of("numbering.rule.detailed-preview","numbering.rule.preview"); case "rule|update" -> Set.of("numbering.rule.update-structured"); case "rule|create" -> Set.of("numbering.rule.copy","numbering.rule.save","numbering.rule.save-structured"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),authority->{
                var sources=authority.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"platform-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),((kind).equals("audit")?"numbering-rule-audit":"numbering-rule"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                return current(actor,null,kind,verb,auth,release,scope,sources,authority.validUntil(),operation);
            });
            return grants.execute(actor,tenant,((registry).requireExecutionPoints(switch(String.valueOf((kind)) + "|" + String.valueOf((verb))){case "audit|","audit|.","audit|action","audit|actorId","audit|audit","audit|code","audit|copy","audit|create","audit|currentVersion","audit|delete","audit|detailed-preview","audit|duplicatePolicy","audit|encodingMode","audit|entryPoint","audit|exists","audit|gapPolicy","audit|id","audit|identifier","audit|initialValue","audit|list","audit|lockVersion","audit|maxValue","audit|numbering-rule","audit|numbering-rule-audit","audit|numbering.","audit|ownerTenantId","audit|pattern","audit|preview","audit|proposed","audit|publish","audit|publishAt","audit|read","audit|reason","audit|requestedBy","audit|resetCycle","audit|retire","audit|rule","audit|ruleStatus","audit|sampleSequence","audit|save","audit|save-structured","audit|schedule","audit|scheduled-publish","audit|status","audit|step","audit|structured","audit|synchronizationPolicy","audit|timezone","audit|update","audit|update-structured","audit|version","audit|versionLock","audit|versions" -> Set.of("numbering.audit.list"); case "rule|retire" -> Set.of("numbering.rule.retire"); case "rule|publish" -> Set.of("numbering.rule.publish","numbering.rule.schedule","numbering.rule.scheduled-publish"); case "rule|read" -> Set.of("numbering.rule.list","numbering.rule.structured","numbering.rule.versions"); case "rule|delete" -> Set.of("numbering.rule.delete"); case "rule|preview" -> Set.of("numbering.rule.detailed-preview","numbering.rule.preview"); case "rule|update" -> Set.of("numbering.rule.update-structured"); case "rule|create" -> Set.of("numbering.rule.copy","numbering.rule.save","numbering.rule.save-structured"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),authority->{
                var sources=authority.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"tenant-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),((kind).equals("audit")?"numbering-rule-audit":"numbering-rule"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                return current(actor,tenant,kind,verb,auth,release,scope,sources,authority.validUntil(),operation);
            });});}catch(JdbcTenantRoleGrantFence.SourceRejected|JdbcPlatformRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current numbering source required",denied);}
    }
    private <T>T current(long actor,Long tenant,String kind,String verb,org.springframework.security.core.Authentication auth,PolicyRelease release,PolicyModel.Scope scope,List<PolicyModel.Grant> sources,Instant deadline,Function<Context,T> operation) {
        var proof=RecentAuthenticationFacts.evaluate(auth,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,clock.instant(),recentAge);
        Instant until=deadline;
        var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(actor)),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(proof.state().name()),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"entryPoint")),new PolicyModel.Text(auth==null?"SCHEDULED":"APPLICATION"));
        var policyRequest=new PolicyModel.Request(Long.toString(actor),scope,scope,((registry).requireExecutionPoints(switch(String.valueOf((kind)) + "|" + String.valueOf((verb))){case "audit|","audit|.","audit|action","audit|actorId","audit|audit","audit|code","audit|copy","audit|create","audit|currentVersion","audit|delete","audit|detailed-preview","audit|duplicatePolicy","audit|encodingMode","audit|entryPoint","audit|exists","audit|gapPolicy","audit|id","audit|identifier","audit|initialValue","audit|list","audit|lockVersion","audit|maxValue","audit|numbering-rule","audit|numbering-rule-audit","audit|numbering.","audit|ownerTenantId","audit|pattern","audit|preview","audit|proposed","audit|publish","audit|publishAt","audit|read","audit|reason","audit|requestedBy","audit|resetCycle","audit|retire","audit|rule","audit|ruleStatus","audit|sampleSequence","audit|save","audit|save-structured","audit|schedule","audit|scheduled-publish","audit|status","audit|step","audit|structured","audit|synchronizationPolicy","audit|timezone","audit|update","audit|update-structured","audit|version","audit|versionLock","audit|versions" -> Set.of("numbering.audit.list"); case "rule|retire" -> Set.of("numbering.rule.retire"); case "rule|publish" -> Set.of("numbering.rule.publish","numbering.rule.schedule","numbering.rule.scheduled-publish"); case "rule|read" -> Set.of("numbering.rule.list","numbering.rule.structured","numbering.rule.versions"); case "rule|delete" -> Set.of("numbering.rule.delete"); case "rule|preview" -> Set.of("numbering.rule.detailed-preview","numbering.rule.preview"); case "rule|update" -> Set.of("numbering.rule.update-structured"); case "rule|create" -> Set.of("numbering.rule.copy","numbering.rule.save","numbering.rule.save-structured"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),((kind).equals("audit")?"numbering-rule-audit":"numbering-rule"),true,facts,clock.instant());
        until=PolicyFactDependencies.constrainDeadline(policyRequest,sources,release.policies(),release.platformConstraints(),proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),proof.validUntil()):Map.of(),until);
        var context=new Context(registry,actor,tenant,kind,verb,release,scope,sources,facts,until);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh(context);}});
        var original=com.tiny.platform.numbering.core.NumberingInvocationContext.current();
        com.tiny.platform.numbering.core.NumberingInvocationContext.set(new com.tiny.platform.numbering.api.NumberingFacade.Invocation(auth==null?"PBAC_SCHEDULED":"PBAC_APPLICATION",Long.toString(actor),original.correlationId()));
        try{T result=operation.apply(context);fresh(context);return result;}finally{com.tiny.platform.numbering.core.NumberingInvocationContext.set(original);}
    }
    record ScheduledTarget(Context authority,String code,int version,long expectedLock) {}
    void capturePublication(long id,Context context){
        if(context.tenant()==null)throw new AccessDeniedException("Only exact tenant publications may delegate");
        var binding=publicationResources.binding(id,context.actor(),context.tenant());
        var original=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();
        var publishAt=jdbc.queryForObject("SELECT publish_at FROM numbering_rule_publication_schedule WHERE id=? FOR UPDATE",LocalDateTime.class,id).atZone(zone).toInstant();
        if(original==null||!publishAt.isBefore(original.authorityUntil()))throw new AccessDeniedException("Publication must fit the original interactive authority lifetime");
        UUID command=UUID.nameUUIDFromBytes(("numbering-publication:"+id+":"+binding.inputHash()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var captured=delegation.capture(List.of(binding),command,"numbering-publication-worker");
        var prior=jdbc.queryForList("SELECT delegation_id,input_hash FROM numbering_publication_authorization WHERE schedule_id=? FOR UPDATE",id);
        if(!prior.isEmpty()){
            if(prior.size()!=1||!captured.id().toString().equals(prior.getFirst().get("delegation_id"))||!binding.inputHash().equals(prior.getFirst().get("input_hash")))throw new AccessDeniedException("Publication cannot replace its original proof");
        }else jdbc.update("INSERT INTO numbering_publication_authorization(schedule_id,delegation_id,input_hash,created_at) VALUES(?,?,?,?)",id,captured.id().toString(),binding.inputHash(),LocalDateTime.ofInstant(clock.instant(),zone));
    }
    <T>T scheduledPublication(long id,String token,Function<ScheduledTarget,T> operation) {
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Scheduled publication must own its transaction");
        if(id<=0||token==null||!token.matches("[a-f0-9]{32}"))throw new AccessDeniedException("Current claim required");
        return transaction.execute(tx->{
            var rows=jdbc.queryForList("SELECT s.requested_by_user_id,s.tenant_id,s.rule_code,s.version_no,s.expected_lock_version,s.lease_until,a.delegation_id,a.input_hash FROM numbering_rule_publication_schedule s JOIN numbering_publication_authorization a ON a.schedule_id=s.id WHERE s.id=? AND s.status='RUNNING' AND s.lease_token=?",id,token);
            if(rows.size()!=1)throw new AccessDeniedException("Persistent original publication and current fenced claim required");var row=rows.getFirst();
            if(!(row.get("requested_by_user_id") instanceof Number actorValue) || actorValue.longValue()<=0
                    || !(row.get("tenant_id") instanceof String tenantText) || !tenantText.matches("[1-9][0-9]{0,18}"))
                throw new AccessDeniedException("Original publication actor and exact tenant required");
            final long tenant;
            try{tenant=Long.parseLong(tenantText);}catch(NumberFormatException invalid){throw new AccessDeniedException("Canonical publication tenant required");}
            long actor=actorValue.longValue();
            Object storedLease=row.get("lease_until");LocalDateTime leaseTime=storedLease instanceof java.sql.Timestamp stamp?stamp.toLocalDateTime():storedLease instanceof LocalDateTime local?local:null;if(leaseTime==null)throw new AccessDeniedException("Publication lease deadline required");Instant lease=leaseTime.atZone(zone).toInstant();if(!clock.instant().isBefore(lease))throw new AccessDeniedException("Publication lease expired");
            var binding=new com.tiny.platform.identityaccess.application.port.DelegationAuthority.Binding(actor,"TENANT",tenant,NumberingPublicationResourceResolver.ACTION(registry),"numbering-rule","publication:"+id,"0",row.get("input_hash").toString());
            var verified=delegation.revalidateAndReadFacts(UUID.fromString(row.get("delegation_id").toString()),List.of(binding),"numbering-publication-worker",com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.FINAL_COMMIT);
            // Source/identity locks precede the current job lock; the resolver has already locked the actual frozen definition.
            var held=jdbc.queryForList("SELECT s.requested_by_user_id,s.tenant_id,s.rule_code,s.version_no,s.expected_lock_version,s.lease_until,a.delegation_id,a.input_hash FROM numbering_rule_publication_schedule s JOIN numbering_publication_authorization a ON a.schedule_id=s.id WHERE s.id=? AND s.status='RUNNING' AND s.lease_token=? FOR UPDATE",id,token);
            if(held.size()!=1||!held.getFirst().equals(row))throw new AccessDeniedException("Publication claim changed before source fence");
            var facts=verified.facts();var evidence=verified.delegation().evidence();
            // The store has already validated Doc3. Project only its typed original sources; never decode or fabricate credential evidence here.
            var mapper=tools.jackson.databind.json.JsonMapper.builder().findAndAddModules().build();var document=mapper.readTree(evidence.sourceProof());
            var selected=new ArrayList<com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader.Proof>();int matches=0;
            for(var action:document.path("actions")){if(NumberingPublicationResourceResolver.ACTION(registry).equals(action.path("action").asText())){matches++;for(var proof:action.path("sources"))selected.add(mapper.treeToValue(proof,com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader.Proof.class));}}
            if(matches!=1||selected.isEmpty()||selected.stream().anyMatch(p->!NumberingPublicationResourceResolver.ACTION(registry).equals(p.action())))throw new AccessDeniedException("Original publication sources required");
            var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,Long.toString(tenant));
            var sources=selected.stream().map(p->new PolicyModel.Grant("original-publication:"+NumberingPublicationResourceResolver.sha(tools.jackson.databind.json.JsonMapper.builder().findAndAddModules().build().writeValueAsString(p)),"original-publication:"+p.assignmentId(),Long.toString(actor),scope,p.action(),"numbering-rule",GrantSourceConditions.decode(p.conditionDocument()),p.startsAt(),p.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(p.authorizationDocument()))).toList();
            var release=releases.readActiveForExecution();release.compile(registry,Set.of());
            Instant until=Collections.min(List.of(lease,facts.authorityUntil(),evidence.expiresAt(),clock.instant().plusSeconds(1)));
            var trusted=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(actor)),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(facts.totpState()),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"entryPoint")),new PolicyModel.Text("SCHEDULED"));
            var context=new Context(registry,actor,tenant,"rule","publish",release,scope,sources,trusted,until);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh(context);}});
            var snapshot=new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot(actor,tenant,"TENANT",tenant,evidence.tokenSecurityVersion(),evidence.tokenNotBefore(),facts.authenticationUntil(),facts.authorityUntil(),facts.originalFactors(),com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Kind.DELEGATION);
            var prior=com.tiny.platform.numbering.core.NumberingInvocationContext.current();
            try(var original=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.bind(snapshot);var risk=com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPip.bind(riskFacts)){
                com.tiny.platform.numbering.core.NumberingInvocationContext.set(new com.tiny.platform.numbering.api.NumberingFacade.Invocation("PBAC_SCHEDULED",Long.toString(actor),prior.correlationId()));
                T result=operation.apply(new ScheduledTarget(context,row.get("rule_code").toString(),((Number)row.get("version_no")).intValue(),((Number)row.get("expected_lock_version")).longValue()));fresh(context);return result;
            }finally{com.tiny.platform.numbering.core.NumberingInvocationContext.set(prior);}
        });
    }
    SqlPolicyQueryCompiler.Plan plan(Context context,SqlPolicyQueryCompiler.Bindings bindings) {
        if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(context.scope(),context.action(),context.resource(),context.grants(),context.release().policies()))
            throw new AccessDeniedException("Current numbering rule read policy required");
        return new SqlPolicyQueryCompiler().compile(request(context,context.facts()),context.grants(),context.release().policies(),context.release().platformConstraints(),bindings,context.until());
    }
    void queryAudit(Context context,String point,String target) {
        fresh(context);audit.accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation(("numbering."+(context.kind())+"."+(point)),target),
            Long.toString(context.actor()),context.scope(),new PolicyModel.Decision(PolicyModel.Outcome.ALLOW,"QUERY_FILTER_REQUIRED",Set.of(),Set.of(),Set.of()),context.release().epoch(),clock.instant()));fresh(context);
    }
    void authorize(Context context,String point,String target,Map<String,Object> before,Map<String,Object> after) {
        var facts=new HashMap<>(context.facts());facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),new PolicyModel.Text(target));
        facts(facts,"",before);facts(facts,"proposed",after);
        var snapshot=new PbacExecutionService.Snapshot(target,request(context,facts),context.grants(),context.release().compile(registry,Set.of()),context.release().epoch(),clock.instant(),context.until());
        new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(("numbering."+(context.kind())+"."+(point)),target),()->null);
    }
    private static void facts(Map<PolicyModel.Attribute,PolicyModel.Value> facts,String prefix,Map<String,Object> row) {
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(((prefix).isEmpty()?("exists"):(prefix)+Character.toUpperCase(("exists").charAt(0))+("exists").substring(1))))),new PolicyModel.Flag(row.containsKey("id")));
        row.forEach((key,value)->{
            var attribute=(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(((prefix).isEmpty()?(key):(prefix)+Character.toUpperCase((key).charAt(0))+(key).substring(1)))));var type=com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("numbering.audit.list").attributeSchema().attributes().get(attribute);
            if(type==null||value==null)return;
            PolicyModel.Value fact=switch(type){case TEXT->new PolicyModel.Text(value.toString());case FLAG->{if(!(value instanceof Boolean flag))throw new AccessDeniedException("Invalid numbering rule boolean fact");yield new PolicyModel.Flag(flag);}case INTEGER->{if(!(value instanceof Number number))throw new AccessDeniedException("Invalid numbering rule integer fact");yield new PolicyModel.IntegerValue(number.longValue());}default->throw new IllegalStateException("Unsupported numbering rule fact type");};
            facts.put(attribute,fact);
        });
    }
    private PolicyModel.Request request(Context context,Map<PolicyModel.Attribute,PolicyModel.Value> facts){return new PolicyModel.Request(Long.toString(context.actor()),context.scope(),context.scope(),context.action(),context.resource(),true,facts,clock.instant());}
    void fresh(Context context){if(!clock.instant().isBefore(context.until()))throw new AccessDeniedException("Numbering rule authorization expired");}

    public com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry operationRegistry(){return registry;}
}
