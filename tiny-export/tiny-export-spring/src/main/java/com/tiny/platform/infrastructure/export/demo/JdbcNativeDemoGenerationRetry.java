package com.tiny.platform.infrastructure.export.demo;
import com.tiny.platform.infrastructure.export.core.NativeDemoGenerationRetry;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import javax.sql.DataSource;
import java.util.*;
import java.time.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
/** Independent current retry authority AND original user/workload delegation, in one owned transaction. */
final class JdbcNativeDemoGenerationRetry implements NativeDemoGenerationRetry {
 private final JdbcTemplate jdbc;private final NativeDemoUsageAuthority authority;private final JdbcNativeDemoGenerationStore store;private final NativeDemoGenerationResolver resolver;private final DelegationAuthority delegations;private final Clock clock;
 JdbcNativeDemoGenerationRetry(DataSource source,NativeDemoUsageAuthority authority,JdbcNativeDemoGenerationStore store,NativeDemoGenerationResolver resolver,DelegationAuthority delegations,Clock clock){jdbc=new JdbcTemplate(source);this.authority=authority;this.store=store;this.resolver=resolver;this.delegations=delegations;this.clock=clock;}
 public Receipt retry(UUID id,Command command){
  Objects.requireNonNull(id);Objects.requireNonNull(command);
  JdbcNativeDemoGenerationStore.State hint;try{hint=store.routingHint(id);}catch(IllegalArgumentException absent){throw denied();}
  return authority.execute(Set.of("retry"),current->{
   requireOwner(hint,current.actor,current.platformScope?"PLATFORM":"TENANT",current.tenant,clock.instant());
   // Source locks precede the exact generation lock, matching Worker.claim. The original proof is never replaced.
   JdbcNativeDemoGenerationStore.State held;
   try {
    held=authority.heldDelegated(delegations,hint.delegation(),resolver.parent(hint),NativeDemoGenerationResolver.WORKLOAD,DelegationAuthority.Stage.CLAIM,Set.of("generate","create"),original->{
    var state=store.lock(id);requireOwner(state,current.actor,current.platformScope?"PLATFORM":"TENANT",current.tenant,clock.instant());
    if(!Objects.equals(state.delegation(),hint.delegation())||!state.inputHash().equals(hint.inputHash())||state.revision()!=Long.parseLong(command.expectedGenerationRevision()))throw denied();
    original.guard(state.authorityUntil());return state;
    });
   } catch (DelegationAuthority.OriginalDelegationExpired | DelegationAuthority.OriginalDelegationUnavailable rejected) {
    if (NativeDemoDispatchDiagnostics.denialReason(rejected, hint.delegation().toString()) == null) throw rejected;
    throw new AccessDeniedException("Original finite pending generation retry required", rejected);
   }
   var diagnostics=jdbc.queryForList("SELECT dispatch_state,dispatch_revision FROM native_demo_usage_generation WHERE id=? FOR UPDATE",id.toString());
   if(diagnostics.size()!=1||!"BLOCKED".equals(diagnostics.getFirst().get("dispatch_state"))||((Number)diagnostics.getFirst().get("dispatch_revision")).longValue()!=Long.parseLong(command.expectedDispatchRevision()))throw denied();
   var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();
   put(facts,"id",id.toString());put(facts,"tenantId",held.scope().equals("PLATFORM")?"PLATFORM":held.scopeId().toString());put(facts,"revision",Long.toString(held.revision()));put(facts,"dispatchRevision",command.expectedDispatchRevision());put(facts,"status",held.status());put(facts,"inputHash",held.inputHash());put(facts,"productCode",held.plan().definition(0).values().get("productCode").toString());facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"selectedCount"),new PolicyModel.IntegerValue(held.plan().expectedRows()));
   current.decide("retry",id.toString(),facts);
   long next=persistRetryHeld(jdbc,held,current.actor,command);
   current.guard(held.authorityUntil());return new Receipt(command.commandId(),id,Long.toString(held.revision()),Long.toString(next),"READY");
  });
 }
 static long persistRetryHeld(JdbcTemplate jdbc,JdbcNativeDemoGenerationStore.State held,long actor,Command command){
   long prior=Long.parseLong(command.expectedDispatchRevision()),next=Math.addExact(prior,1);
   if(jdbc.update("UPDATE native_demo_usage_generation SET dispatch_state='READY',dispatch_revision=dispatch_revision+1,dispatch_reason=NULL,dispatch_next_at=NULL WHERE id=? AND revision=? AND dispatch_revision=? AND dispatch_state='BLOCKED' AND status='PENDING' AND lease_owner IS NULL AND lease_token=0 AND delegation_id=? AND input_hash=?",held.id().toString(),held.revision(),prior,held.delegation().toString(),held.inputHash())!=1)throw denied();
   try{jdbc.update("INSERT INTO native_demo_generation_retry_receipt(command_id,generation_id,actor_id,scope_type,scope_id,generation_revision,before_dispatch_revision,after_dispatch_revision,delegation_id,input_hash) VALUES(?,?,?,?,?,?,?,?,?,?)",command.commandId().toString(),held.id().toString(),actor,held.scope(),held.scopeId(),held.revision(),prior,next,held.delegation().toString(),held.inputHash());}catch(org.springframework.dao.DuplicateKeyException duplicate){throw new NativeDemoGenerationRetry.Conflict();}
   return next;
 }
 static void requireOwner(JdbcNativeDemoGenerationStore.State state,long actor,String scope,Long scopeId,Instant now){if(state.actor()!=actor||!state.scope().equals(scope)||!Objects.equals(state.scopeId(),scopeId)||!"PENDING".equals(state.status())||state.owner()!=null||state.epoch()!=0||state.delegation()==null||state.authorityUntil()==null||!now.isBefore(state.authorityUntil()))throw denied();}
 private static void put(Map<PolicyModel.Attribute,PolicyModel.Value> facts,String key,String value){facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,key),new PolicyModel.Text(value));}
 private static AccessDeniedException denied(){return new AccessDeniedException("Original finite pending generation retry required");}
}
