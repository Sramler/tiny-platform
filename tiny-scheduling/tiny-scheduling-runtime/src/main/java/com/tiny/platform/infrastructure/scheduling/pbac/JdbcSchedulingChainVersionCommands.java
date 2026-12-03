package com.tiny.platform.infrastructure.scheduling.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.*;
import com.tiny.platform.infrastructure.scheduling.exception.SchedulingExceptions;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import tools.jackson.databind.*;

/** Native complete-graph writer. Policy/source, CAS, receipt and final decisions share one transaction. */
public final class JdbcSchedulingChainVersionCommands implements SchedulingChainVersionCommands {
    private java.util.function.Consumer<JdbcSchedulingChainCommands.ScheduleAuthorization> scheduleAuthorization=change->{if(change.enabled())throw new AccessDeniedException("Persistent published graph activation delegation required");};
    public void setScheduleAuthorization(java.util.function.Consumer<JdbcSchedulingChainCommands.ScheduleAuthorization> authorization){scheduleAuthorization=Objects.requireNonNull(authorization);}
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final JdbcPlatformRoleGrantFence platformSources;
    private final JdbcTenantRoleGrantFence tenantSources;
    private final com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness;private final Clock clock;
    private final ZoneId zone;
    private final ObjectMapper json;
    private final BiConsumer<Long,Long> publicationGuard;
    private final Consumer<List<PbacExecutionService.AuditRecord>> audit;
    private record Sources(List<PolicyModel.Grant> grants,Instant until) {}
    private record Stored(SchedulingChainVersionTransition.Current version,JdbcSchedulingChainGraphStore.Snapshot graph) {}
    private record ProofIds(Map<String,String> nodeIds,Map<String,String> edgeIds) {}
    private record Proof(SchedulingChainVersionTransition.Current before,SchedulingChainVersionTransition.Current after,
                         List<SchedulingChainVersionTransition.Current> archived,Set<String> actions,ProofIds identities,Result result) {}
    public JdbcSchedulingChainVersionCommands(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness,DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,Clock clock,ZoneId zone,ObjectMapper json,BiConsumer<Long,Long> publicationGuard,Consumer<List<PbacExecutionService.AuditRecord>> audit){
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
        this.releases=releases;this.registry=registry;this.freshness=Objects.requireNonNull(freshness);this.clock=clock;this.zone=zone;this.json=json;this.publicationGuard=publicationGuard;this.audit=audit;
        platformSources=new JdbcPlatformRoleGrantFence(source,zone,clock);tenantSources=new JdbcTenantRoleGrantFence(source,zone,clock);
    }
    @Override public Result execute(boolean platform,String verb,String chainId,String versionId,JsonNode input){
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Version command must own its transaction");
        canonicalId(chainId);if(verb.equals("create")?versionId!=null:versionId==null)throw new IllegalArgumentException("Exact command target required");if(versionId!=null)canonicalId(versionId);
        var command=SchedulingChainVersionCommand.parse(verb,input);var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth),tenant=TenantContext.getActiveTenantId();
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0)throw new AccessDeniedException("Current version command actor required");
        boolean exact=platform?"PLATFORM".equals(TenantContext.getActiveScopeType())&&tenant==null&&TenantContext.getActiveScopeId()==null&&ActiveTenantResponseSupport.resolveActiveTenantId(auth)==null:
            "TENANT".equals(TenantContext.getActiveScopeType())&&tenant!=null&&tenant>0&&tenant.equals(TenantContext.getActiveScopeId())&&tenant.equals(ActiveTenantResponseSupport.resolveActiveTenantId(auth));
        if(!exact)throw new AccessDeniedException("Exact version command scope required");
        var scope=new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":tenant.toString());String base=((registry).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((verb))){case "false|list" -> Set.of("tenant.scheduling.chain-version.list"); case "false|publish" -> Set.of("tenant.scheduling.chain-version.publish"); case "false|read" -> Set.of("tenant.scheduling.chain-version.read"); case "false|delete" -> Set.of("tenant.scheduling.chain-version.delete"); case "false|update" -> Set.of("tenant.scheduling.chain-version.update"); case "false|create" -> Set.of("tenant.scheduling.chain-version.create"); case "false|archive" -> Set.of("tenant.scheduling.chain-version.archive"); case "true|list" -> Set.of("platform.scheduling.chain-version.list"); case "true|publish" -> Set.of("platform.scheduling.chain-version.publish"); case "true|read" -> Set.of("platform.scheduling.chain-version.read"); case "true|delete" -> Set.of("platform.scheduling.chain-version.delete"); case "true|update" -> Set.of("platform.scheduling.chain-version.update"); case "true|create" -> Set.of("platform.scheduling.chain-version.create"); case "true|archive" -> Set.of("platform.scheduling.chain-version.archive"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());
        String digest=hash(json.writeValueAsString(List.of(base,chainId,Objects.toString(versionId,"new"),command)));
        try{return transaction.execute(tx->{var release=releases.readActiveForExecution();var bundle=release.compile(registry,Set.of());
            return sources(actor,tenant,platform,scope,Set.of(base),baseSource->{
                Instant observed=clock.instant();var evidence=RecentAuthenticationFacts.evaluate(auth,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,observed,freshness.sensitiveTotp());Instant limit=baseSource.until();var policyRequest=new PolicyModel.Request(actor.toString(),scope,scope,base,("scheduling-chain-version"),true,Map.of(),observed);limit=PolicyFactDependencies.constrainDeadline(policyRequest,baseSource.grants(),bundle,evidence.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),evidence.validUntil()):Map.of(),limit);final Instant deadline=limit;
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh(observed,deadline);}});
                Map<String,Object> root=root(tenant,chainId);long owner=platform?0:tenant;
                jdbc.update("INSERT INTO scheduling_chain_version_command(owner_key,actor_id,command_id,request_digest,action_code,chain_id,target_id) VALUES(?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE command_id=command_id",owner,actor,command.commandId().toString(),digest,base,chainId,versionId);
                var receipt=jdbc.queryForMap("SELECT request_digest,result_id,COALESCE(OCTET_LENGTH(proof_document),0) proof_bytes FROM scheduling_chain_version_command WHERE owner_key=? AND actor_id=? AND command_id=? FOR UPDATE",owner,actor,command.commandId().toString());
                if(!digest.equals(receipt.get("request_digest")))throw SchedulingExceptions.conflict("Command UUID is already bound to another payload");
                if(receipt.get("result_id")!=null){
                    if(((Number)receipt.get("proof_bytes")).longValue()>1048576)throw new AccessDeniedException("Receipt proof exceeds budget");
                    String document=jdbc.queryForObject("SELECT proof_document FROM scheduling_chain_version_command WHERE owner_key=? AND actor_id=? AND command_id=?",String.class,owner,actor,command.commandId().toString());var proof=json.readValue(document,Proof.class);
                    if(!chainId.equals(proof.after()==null?proof.before().chainId():proof.after().chainId())||!root.get("revision").toString().equals(proof.result().chainRevision()))throw SchedulingExceptions.conflict("Chain changed after command completion");
                    if(proof.after()!=null){var actual=version(tenant,chainId,proof.result().id());if(!actual.version().equals(proof.after()))throw SchedulingExceptions.conflict("Version changed after command completion");}
                    else if(!jdbc.queryForList("SELECT id FROM scheduling_chain_version WHERE id=? FOR UPDATE",proof.result().id()).isEmpty())throw SchedulingExceptions.conflict("Deleted version identity exists again");
                    for(var archived:proof.archived()){var actual=version(tenant,chainId,archived.id()).version();if(!actual.equals(archived(archived)))throw SchedulingExceptions.conflict("Previously archived version changed");}
                    return sources(actor,tenant,platform,scope,proof.actions(),currentSource->{var authority=authority(actor,scope,platform,evidence,bundle,currentSource,observed,deadline);var records=new ArrayList<PbacExecutionService.AuditRecord>();
                        authorize(verb,root,proof.before(),proof.after(),proof.archived(),proof.actions(),new JdbcSchedulingChainGraphStore.Snapshot(proof.before()==null?proof.after().graph():proof.before().graph(),proof.identities().nodeIds(),proof.identities().edgeIds()),authority,records);if(Set.of("publish","archive").contains(verb))scheduleAuthorization.accept(new JdbcSchedulingChainCommands.ScheduleAuthorization(Long.parseLong(chainId),tenant,actor,command.commandId(),truth(root.get("enabled"))&&(root.get("cron_expression")!=null||root.get("fixed_rate_seconds")!=null),consentUntil(root)));fresh(observed,authority.until());audit.accept(List.copyOf(records));return proof.result();});
                }
                var store=new JdbcSchedulingChainGraphStore(jdbc);Stored before=versionId==null?null:version(tenant,chainId,versionId);var active=active(tenant,chainId);
                var highest=jdbc.queryForList("SELECT version_no FROM scheduling_chain_version WHERE chain_id=? AND tenant_id <=> ? ORDER BY version_no DESC LIMIT 1 FOR UPDATE",Long.class,chainId,tenant);long max=highest.isEmpty()?0:highest.getFirst();
                boolean referenced=versionId!=null&&referenced(versionId);
                var plan=SchedulingChainVersionTransition.plan(registry,platform,verb,new SchedulingChainVersionTransition.Root(chainId,root.get("revision").toString(),truth(root.get("enabled")),root.get("cron_expression")!=null||root.get("fixed_rate_seconds")!=null),before==null?null:before.version(),active,max,referenced,command);
                var proposed=verb.equals("delete")?null:Set.of("create","update","publish").contains(verb)?command.graph():before.version().graph();
                var preliminary=proposed==null?null:new SchedulingChainVersionTransition.Current(Objects.toString(versionId,"new"),chainId,plan.revision(),plan.versionNo(),plan.status(),before==null?actor.toString():before.version().createdBy(),proposed);
                return sources(actor,tenant,platform,scope,plan.actions(),currentSource->{var authority=authority(actor,scope,platform,evidence,bundle,currentSource,observed,deadline);var records=new ArrayList<PbacExecutionService.AuditRecord>();
                    authorize(verb,root,before==null?null:before.version(),preliminary,plan.archive(),plan.actions(),before==null?null:before.graph(),authority,records);
                    var now=LocalDateTime.ofInstant(clock.instant(),zone);String resultId=versionId;
                    if(verb.equals("create")){
                        var key=new GeneratedKeyHolder();jdbc.update(connection->{var statement=connection.prepareStatement("INSERT INTO scheduling_chain_version(chain_id,tenant_id,version_no,status,definition,created_by,created_at,lock_version) VALUES(?,?,?,'DRAFT',?,?,?,0)",java.sql.Statement.RETURN_GENERATED_KEYS);statement.setObject(1,chainId);statement.setObject(2,tenant);statement.setObject(3,plan.versionNo());statement.setObject(4,store.storedDefinition(proposed));statement.setObject(5,actor.toString());statement.setObject(6,now);return statement;},key);resultId=Objects.requireNonNull(key.getKey()).toString();
                    }else if(verb.equals("delete")){
                        if(referenced(versionId))throw SchedulingExceptions.conflict("Draft became referenced");
                    }else{
                        if(verb.equals("publish"))for(var previous:plan.archive())if(jdbc.update("UPDATE scheduling_chain_version SET status='ARCHIVED',lock_version=lock_version+1 WHERE id=? AND chain_id=? AND tenant_id <=> ? AND status='ACTIVE' AND lock_version=?",previous.id(),chainId,tenant,previous.revision())!=1)throw SchedulingExceptions.conflict("Previous published version changed");
                        if(jdbc.update("UPDATE scheduling_chain_version SET status=?,definition=?,lock_version=?,published_body_revision=CASE WHEN ?='ACTIVE' AND published_body_revision IS NULL THEN ? ELSE published_body_revision END,activated_at=CASE WHEN ?='ACTIVE' THEN ? ELSE activated_at END WHERE id=? AND chain_id=? AND tenant_id <=> ? AND lock_version=?",plan.status(),store.storedDefinition(proposed),plan.revision(),plan.status(),plan.revision(),plan.status(),now,versionId,chainId,tenant,command.expectedRevision())!=1)throw SchedulingExceptions.conflict("Concurrent version command");
                    }
                    store.apply(resultId,tenant,before==null?null:before.graph(),proposed,plan.graph(),now);
                    if(verb.equals("delete")){
                        long allViews=jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_viewport WHERE chain_version_id=?",Long.class,versionId);long scopedViews=jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_viewport WHERE chain_version_id=? AND tenant_id <=> ?",Long.class,versionId,tenant);if(allViews!=scopedViews)throw new AccessDeniedException("Viewport relation scope mismatch");
                        jdbc.update("DELETE FROM scheduling_chain_viewport WHERE chain_version_id=? AND tenant_id <=> ?",versionId,tenant);
                        if(jdbc.update("DELETE FROM scheduling_chain_version WHERE id=? AND chain_id=? AND tenant_id <=> ? AND status='DRAFT' AND lock_version=?",versionId,chainId,tenant,command.expectedRevision())!=1)throw SchedulingExceptions.conflict("Concurrent draft deletion");}
                    else if(verb.equals("publish"))publicationGuard.accept(Long.valueOf(resultId),tenant);
                    if(jdbc.update("UPDATE scheduling_chain SET revision=?,updated_at=? WHERE id=? AND tenant_id <=> ? AND revision=?",plan.chainRevision(),now,chainId,tenant,command.expectedChainRevision())!=1)throw SchedulingExceptions.conflict("Concurrent root definition change");
                    if(Set.of("publish","archive").contains(verb))jdbc.update("INSERT INTO scheduling_chain_reconcile(chain_id,definition_revision,next_attempt_at) VALUES(?,?,?)",chainId,plan.chainRevision(),now);
                    var after=verb.equals("delete")?null:version(tenant,chainId,resultId).version();var finalRoot=root(tenant,chainId);
                    var identities=mergeIdentities(before==null?null:before.graph(),after==null?null:graphIdentities(after));
                    authorize(verb,finalRoot,before==null?null:before.version(),after,plan.archive(),plan.actions(),identities,authority,records);
                    if(Set.of("publish","archive").contains(verb))scheduleAuthorization.accept(new JdbcSchedulingChainCommands.ScheduleAuthorization(Long.parseLong(chainId),tenant,actor,command.commandId(),truth(finalRoot.get("enabled"))&&(finalRoot.get("cron_expression")!=null||finalRoot.get("fixed_rate_seconds")!=null),consentUntil(finalRoot)));
                    var result=new Result(resultId,plan.revision(),plan.chainRevision(),plan.status());var proof=new Proof(before==null?null:before.version(),after,plan.archive(),plan.actions(),new ProofIds(identities.nodeIds(),identities.edgeIds()),result);String document=json.writeValueAsString(proof);if(document.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>1048576)throw new AccessDeniedException("Receipt proof exceeds budget");
                    jdbc.update("UPDATE scheduling_chain_version_command SET result_id=?,result_revision=?,result_chain_revision=?,proof_document=?,policy_epoch=? WHERE owner_key=? AND actor_id=? AND command_id=?",resultId,plan.revision(),plan.chainRevision(),document,bundle.epoch(),owner,actor,command.commandId().toString());fresh(observed,authority.until());audit.accept(List.copyOf(records));return result;
                });
            });
        });}catch(JdbcPlatformRoleGrantFence.SourceRejected|JdbcTenantRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Every current command source is required",denied);}
    }
    private void authorize(String verb,Map<String,Object> root,SchedulingChainVersionTransition.Current before,SchedulingChainVersionTransition.Current after,List<SchedulingChainVersionTransition.Current> previous,Set<String> actions,JdbcSchedulingChainGraphStore.Snapshot identities,SchedulingChainGraphAuthorization.Authority authority,List<PbacExecutionService.AuditRecord> records){
        try {
        var pep=new SchedulingChainGraphAuthorization(registry,clock,records::add);String chainRevision=root.get("revision").toString();var old=policyVersion(before,chainRevision);var proposed=policyVersion(after,chainRevision);pep.version(authority,verb,old,proposed);
        if(verb.equals("publish")&&actions.contains(((registry).requireExecutionPoints(switch(String.valueOf((authority.platform())) + "|" + String.valueOf(("update"))){case "false|list" -> Set.of("tenant.scheduling.chain-version.list"); case "false|publish" -> Set.of("tenant.scheduling.chain-version.publish"); case "false|read" -> Set.of("tenant.scheduling.chain-version.read"); case "false|delete" -> Set.of("tenant.scheduling.chain-version.delete"); case "false|update" -> Set.of("tenant.scheduling.chain-version.update"); case "false|create" -> Set.of("tenant.scheduling.chain-version.create"); case "false|archive" -> Set.of("tenant.scheduling.chain-version.archive"); case "true|list" -> Set.of("platform.scheduling.chain-version.list"); case "true|publish" -> Set.of("platform.scheduling.chain-version.publish"); case "true|read" -> Set.of("platform.scheduling.chain-version.read"); case "true|delete" -> Set.of("platform.scheduling.chain-version.delete"); case "true|update" -> Set.of("platform.scheduling.chain-version.update"); case "true|create" -> Set.of("platform.scheduling.chain-version.create"); case "true|archive" -> Set.of("platform.scheduling.chain-version.archive"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action())))pep.version(authority,"update",old,proposed);
        for(var version:previous)pep.version(authority,"archive",policyVersion(version,chainRevision),policyVersion(archived(version),chainRevision));
        var changes=SchedulingChainGraphChanges.between(before==null?null:before.graph(),after==null?null:after.graph());
        pep.children(authority,proposed==null?old:proposed,identities,changes);
        if(after!=null&&!verb.equals("archive"))new SchedulingChainReferenceAuthorization(jdbc,registry,clock,records::add).authorize(authority,after.graph());
        if(actions.contains(((registry).requireExecutionPoints(switch(String.valueOf((authority.platform())) + "|" + String.valueOf(("activate"))){case "false|list" -> Set.of("tenant.scheduling.chain.list"); case "false|read" -> Set.of("tenant.scheduling.chain.read"); case "false|activate" -> Set.of("tenant.scheduling.chain.activate"); case "false|delete" -> Set.of("tenant.scheduling.chain.delete"); case "false|update" -> Set.of("tenant.scheduling.chain.update"); case "false|create" -> Set.of("tenant.scheduling.chain.create"); case "true|list" -> Set.of("platform.scheduling.chain.list"); case "true|read" -> Set.of("platform.scheduling.chain.read"); case "true|activate" -> Set.of("platform.scheduling.chain.activate"); case "true|delete" -> Set.of("platform.scheduling.chain.delete"); case "true|update" -> Set.of("platform.scheduling.chain.update"); case "true|create" -> Set.of("platform.scheduling.chain.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action())))new SchedulingChainActivationAuthorization(registry,clock,records::add).authorize(authority,root);
        }catch(RuntimeException denied){if(!records.isEmpty())audit.accept(List.copyOf(records));throw denied;}
    }
    private JdbcSchedulingChainGraphStore.Snapshot graphIdentities(SchedulingChainVersionTransition.Current version){
        var nodes=new LinkedHashMap<String,String>();var edges=new LinkedHashMap<String,String>();
        // Preserve the assigned IDs of newly created children for final decisions and durable replay.
        for(var row:jdbc.queryForList("SELECT id,node_code FROM scheduling_chain_node WHERE chain_version_id=? AND tenant_id <=> ? ORDER BY id",version.id(),TenantContext.getActiveTenantId()))nodes.put(row.get("node_code").toString(),row.get("id").toString());
        for(var row:jdbc.queryForList("SELECT id,from_node_code,to_node_code FROM scheduling_chain_edge WHERE chain_version_id=? AND tenant_id <=> ? ORDER BY id",version.id(),TenantContext.getActiveTenantId()))edges.put(row.get("from_node_code")+":"+row.get("to_node_code"),row.get("id").toString());
        return new JdbcSchedulingChainGraphStore.Snapshot(version.graph(),nodes,edges);
    }
    private static JdbcSchedulingChainGraphStore.Snapshot mergeIdentities(JdbcSchedulingChainGraphStore.Snapshot before,JdbcSchedulingChainGraphStore.Snapshot after){
        if(before==null)return after;if(after==null)return before;var nodes=new LinkedHashMap<>(before.nodeIds());nodes.putAll(after.nodeIds());var edges=new LinkedHashMap<>(before.edgeIds());edges.putAll(after.edgeIds());return new JdbcSchedulingChainGraphStore.Snapshot(before.graph(),nodes,edges);
    }
    private SchedulingChainGraphAuthorization.Version policyVersion(SchedulingChainVersionTransition.Current version,String rootRevision){return version==null?null:new SchedulingChainGraphAuthorization.Version(version.id(),version.chainId(),rootRevision,version.createdBy(),version.status(),version.versionNo(),version.graph());}
    private static SchedulingChainVersionTransition.Current archived(SchedulingChainVersionTransition.Current before){return new SchedulingChainVersionTransition.Current(before.id(),before.chainId(),Long.toString(Math.addExact(Long.parseLong(before.revision()),1)),before.versionNo(),"ARCHIVED",before.createdBy(),before.graph());}
    private Map<String,Object> root(Long tenant,String id){var sizes=jdbc.queryForList("SELECT COALESCE(OCTET_LENGTH(description),0)+COALESCE(OCTET_LENGTH(chain_params),0) bytes FROM scheduling_chain WHERE id=? AND tenant_id <=> ? FOR UPDATE",id,tenant);if(sizes.size()!=1||((Number)sizes.getFirst().get("bytes")).longValue()>65536)throw new AccessDeniedException("Current scoped root within body budget required");return jdbc.queryForMap("SELECT id,tenant_id,revision,code,name,description,enabled,cron_expression,cron_timezone,fixed_rate_seconds,execution_strategy,misfire_strategy,failure_schedule_strategy,chain_params,parameter_strategy,batch_date_offset,DATE_FORMAT(execution_authority_until,'%Y-%m-%dT%H:%i:%s.%fZ') AS execution_authority_until,created_by FROM scheduling_chain WHERE id=? AND tenant_id <=> ?",id,tenant);}
    private Stored version(Long tenant,String chain,String id){var rows=jdbc.queryForList("SELECT id,chain_id,lock_version,version_no,status,created_by,COALESCE(OCTET_LENGTH(definition),0) bytes FROM scheduling_chain_version WHERE id=? AND chain_id=? AND tenant_id <=> ? FOR UPDATE",id,chain,tenant);if(rows.size()!=1||((Number)rows.getFirst().get("bytes")).longValue()>262144)throw new AccessDeniedException("Current scoped version within body budget required");var row=rows.getFirst();String definition=jdbc.queryForObject("SELECT definition FROM scheduling_chain_version WHERE id=? AND chain_id=? AND tenant_id <=> ?",String.class,id,chain,tenant);var graph=new JdbcSchedulingChainGraphStore(jdbc).read(id,tenant,definition);return new Stored(new SchedulingChainVersionTransition.Current(id,chain,row.get("lock_version").toString(),row.get("version_no").toString(),row.get("status").toString(),Objects.toString(row.get("created_by"),null),graph.graph()),graph);}
    private List<SchedulingChainVersionTransition.Current> active(Long tenant,String chain){var ids=jdbc.queryForList("SELECT CAST(id AS CHAR) FROM scheduling_chain_version WHERE chain_id=? AND tenant_id <=> ? AND status='ACTIVE' ORDER BY id LIMIT 2 FOR UPDATE",String.class,chain,tenant);if(ids.size()>1)throw SchedulingExceptions.conflict("Published version is ambiguous");return ids.stream().map(id->version(tenant,chain,id).version()).toList();}
    private boolean referenced(String id){return !jdbc.queryForList("SELECT id FROM scheduling_chain_run WHERE chain_version_id=? LIMIT 1 FOR UPDATE",id).isEmpty()||!jdbc.queryForList("SELECT id FROM scheduling_chain_node WHERE child_version_id=? LIMIT 1 FOR UPDATE",id).isEmpty();}
    private <T>T sources(long actor,Long tenant,boolean platform,PolicyModel.Scope scope,Set<String> actions,Function<Sources,T> work){if(platform)return platformSources.executeActions(actor,actions,s->work.apply(new Sources(s.grants().stream().map(g->grant(actor,scope,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"platform-assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil())));return tenantSources.executeActions(actor,tenant,actions,s->work.apply(new Sources(s.grants().stream().map(g->grant(actor,scope,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"membership:"+g.membershipId()+":assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil())));}
    private PolicyModel.Grant grant(long actor,PolicyModel.Scope scope,long assignment,long role,long permission,String action,Instant start,Instant end,String source,String conditionDocument,String authorizationDocument){return new PolicyModel.Grant("assignment:"+assignment+":role:"+role+":permission:"+permission,source,Long.toString(actor),scope,action,registry.requireAction(action).resourceType(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(conditionDocument),start,end,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(authorizationDocument));}
    private SchedulingChainGraphAuthorization.Authority authority(long actor,PolicyModel.Scope scope,boolean platform,RecentAuthenticationFacts.Evidence evidence,PolicyBundle bundle,Sources sources,Instant observed,Instant outer){
        Instant until=sources.until().isBefore(outer)?sources.until():outer;
        var factDeadlines=evidence.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),evidence.validUntil()):Map.<PolicyModel.Attribute,Instant>of();
        for(var source:sources.grants()) {
            var request=new PolicyModel.Request(Long.toString(actor),scope,scope,source.action(),source.resourceType(),true,Map.of(),observed);
            until=PolicyFactDependencies.constrainDeadline(request,sources.grants(),bundle,factDeadlines,until);
        }
        final Instant policyUntil=until;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh(observed,policyUntil);}});
        return new SchedulingChainGraphAuthorization.Authority(actor,scope,platform,evidence.state().name(),bundle,sources.grants(),observed,until);
    }
    private void fresh(Instant observed,Instant until){if(clock.instant().isBefore(observed)||!clock.instant().isBefore(until))throw new AccessDeniedException("Version command authority expired");}
    private static boolean truth(Object value){return Boolean.TRUE.equals(value)||value instanceof Number number&&number.intValue()==1;}
    private static void canonicalId(String id){if(id==null||!id.matches("[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Canonical string ID required");Long.parseLong(id);}
    private static String hash(String value){try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
    private static java.time.Instant consentUntil(Map<String,Object> row){Object value=row.get("execution_authority_until");if(value==null)return null;if(value instanceof String text)return java.time.Instant.parse(text);return value instanceof java.time.LocalDateTime local?local.toInstant(java.time.ZoneOffset.UTC):((java.sql.Timestamp)value).toLocalDateTime().toInstant(java.time.ZoneOffset.UTC);}

}
