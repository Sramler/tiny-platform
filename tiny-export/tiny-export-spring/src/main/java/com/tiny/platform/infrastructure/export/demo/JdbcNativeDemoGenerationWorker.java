package com.tiny.platform.infrastructure.export.demo;

import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;

/** A physical worker never creates request authority; each bounded batch carries original durable sources. */
final class JdbcNativeDemoGenerationWorker {
    private final JdbcNativeDemoGenerationStore store;private final NativeDemoGenerationResolver resolver;
    private final NativeDemoUsageAuthority authority;private final JdbcNativeDemoUsageRows rows;private final DelegationAuthority delegations;
    private final JdbcNativeDemoGenerationPublication publication;private final TransactionTemplate tx;private final Consumer<JdbcNativeDemoUsageRows.Mutation> audit;
    JdbcNativeDemoGenerationWorker(JdbcNativeDemoGenerationStore store,NativeDemoGenerationResolver resolver,NativeDemoUsageAuthority authority,JdbcNativeDemoUsageRows rows,DelegationAuthority delegations,PlatformTransactionManager manager,Consumer<JdbcNativeDemoUsageRows.Mutation> audit,JdbcNativeDemoGenerationPublication publication){this.store=Objects.requireNonNull(store);this.resolver=Objects.requireNonNull(resolver);this.authority=Objects.requireNonNull(authority);this.rows=Objects.requireNonNull(rows);this.delegations=Objects.requireNonNull(delegations);this.audit=Objects.requireNonNull(audit);this.publication=Objects.requireNonNull(publication);tx=new TransactionTemplate(Objects.requireNonNull(manager));tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);tx.setTimeout(20);}
    JdbcNativeDemoGenerationStore.State claim(UUID id,UUID physicalOwner){var state=store.routingHint(id);return tx.execute(status->{return authority.heldDelegated(delegations,Objects.requireNonNull(state.delegation()),resolver.parent(state),NativeDemoGenerationResolver.WORKLOAD,DelegationAuthority.Stage.CLAIM,state.authorizationVerbs(),context->{return store.claim(id,physicalOwner);});});}
    JdbcNativeDemoGenerationStore.State publish(UUID id,UUID physicalOwner,long epoch){var hint=store.routingHint(id);return tx.execute(status->authority.heldDelegated(delegations,Objects.requireNonNull(hint.delegation()),resolver.parent(hint),NativeDemoGenerationResolver.WORKLOAD,DelegationAuthority.Stage.FINAL_COMMIT,hint.authorizationVerbs(),context->{
        var current=store.requireLease(id,physicalOwner,epoch);if(!current.inputHash().equals(hint.inputHash()))throw new IllegalStateException("Original generation changed");publication.verifyHeld(context,current);publication.clearPreviousHeld(context,current);store.publish(current);var result=store.lock(id);audit.accept(new JdbcNativeDemoUsageRows.Mutation(context.actor,context.platformScope?"PLATFORM":"TENANT",context.tenant,"PUBLISHED",current.command(),List.of(),current.inputHash(),current.inputHash(),current.inputHash(),context.sourceHash(),id,epoch,context.release.epoch()));return result;
    }));}
    JdbcNativeDemoGenerationStore.State batch(UUID id,UUID physicalOwner,long epoch) {
        var state = store.routingHint(id);
        return tx.execute(status -> authority.withLockedVerificationConfiguration(() -> batchHeld(state,physicalOwner,epoch)));
    }
    private JdbcNativeDemoGenerationStore.State batchHeld(JdbcNativeDemoGenerationStore.State state,UUID physicalOwner,long epoch) {
        UUID id = state.id();
        if(!Objects.equals(state.owner(),physicalOwner)||state.epoch()!=epoch||!state.status().equals("RUNNING"))throw new IllegalStateException("Routing hint is not the claimed physical epoch");long offset=state.staged();int count=(int)Math.min(32,state.plan().expectedRows()-offset);if(count<=0)throw new IllegalStateException("Generation already fully staged");
        var bindings=resolver.batch(state,offset,count);
        UUID childCommand=UUID.nameUUIDFromBytes((state.plan().batchCommand(offset)+":"+epoch).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var child=delegations.derive(state.delegation(),bindings,childCommand,NativeDemoGenerationResolver.WORKLOAD);
        try {
            return authority.heldDelegated(delegations,child.id(),bindings,NativeDemoGenerationResolver.WORKLOAD,DelegationAuthority.Stage.CHECKPOINT,state.authorizationVerbs(),context->{
                var current=store.requireLease(id,physicalOwner,epoch);if(current.staged()!=offset||!current.inputHash().equals(state.inputHash()))throw new IllegalStateException("Original checkpoint changed");
                for(int n=0;n<count;n++){long position=offset+n;rows.insertGeneratedHeld(context,current,position);}
                store.checkpoint(current,count);var after=store.lock(id);
                audit.accept(new JdbcNativeDemoUsageRows.Mutation(context.actor,context.platformScope?"PLATFORM":"TENANT",context.tenant,"BATCH",childCommand,List.of(),state.inputHash(),state.inputHash(),state.inputHash(),context.sourceHash(),id,epoch,context.release.epoch()));return after;
            });
        } catch (DelegationAuthority.OriginalDelegationExpired | DelegationAuthority.OriginalDelegationUnavailable rejected) {
            throw NativeDemoDispatchDiagnostics.checkpointFailure(rejected, child.id());
        }
    }
    void execute(UUID id,JdbcNativeDemoGenerationCleanup technical,NativeDemoDispatchDiagnostics diagnostics){
        UUID owner=UUID.randomUUID();
        JdbcNativeDemoGenerationStore.State state=diagnostics.attempt(id,Set.of("PENDING"),null,0,()->claim(id,owner));long epoch=state.epoch();
        while(state.staged()<state.plan().expectedRows()){
            if(Thread.currentThread().isInterrupted())throw new IllegalStateException("Physical generation cancelled");
            state=diagnostics.attempt(id,Set.of("RUNNING"),owner,epoch,()->batch(id,owner,epoch));
        }
        diagnostics.attempt(id,Set.of("RUNNING"),owner,epoch,()->publish(id,owner,epoch));
    }
}
