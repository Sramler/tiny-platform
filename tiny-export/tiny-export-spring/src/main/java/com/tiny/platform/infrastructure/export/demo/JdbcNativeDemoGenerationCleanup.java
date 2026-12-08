package com.tiny.platform.infrastructure.export.demo;
import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.identityaccess.application.port.RegisteredWorkloadCredentialVerifier;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
/** Independently authorized bounded deletion of private terminal physical rows;
no user proof is minted. */
final class JdbcNativeDemoGenerationCleanup {
    record Mutation(String workload,UUID generation,UUID physicalOwner,long physicalEpoch,String scopeType,Long scopeId,String inputHash,long releaseEpoch,int deleted,String event){
    }
    private final DataSource source;
    private final JdbcWorkloadSourceStore workloadSources;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final JdbcNativeDemoGenerationStore store;
    private final RegisteredWorkloadCredentialVerifier credentials;
    private final JdbcPolicyReleaseStore policies;
    private final OperationRegistry registry;
    private final Clock clock;
    private final ZoneId zone;
    private final Consumer<List<PbacExecutionService.AuditRecord>> decisions;
    private final Consumer<Mutation> mutations;
    JdbcNativeDemoGenerationCleanup(DataSource source,PlatformTransactionManager manager,JdbcNativeDemoGenerationStore store,RegisteredWorkloadCredentialVerifier credentials,JdbcPolicyReleaseStore policies,OperationRegistry registry,Clock clock,ZoneId zone,Consumer<List<PbacExecutionService.AuditRecord>> decisions,Consumer<Mutation> mutations){
        this.source=source;
        workloadSources=new JdbcWorkloadSourceStore(source,zone);
        jdbc=new JdbcTemplate(Objects.requireNonNull(source));
        jdbc.setQueryTimeout(10);
        tx=new TransactionTemplate(Objects.requireNonNull(manager));
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        tx.setTimeout(10);
        this.store=Objects.requireNonNull(store);
        this.credentials=Objects.requireNonNull(credentials);
        this.policies=Objects.requireNonNull(policies);
        this.registry=Objects.requireNonNull(registry);
        this.clock=Objects.requireNonNull(clock);
        this.zone=Objects.requireNonNull(zone);
        this.decisions=Objects.requireNonNull(decisions);
        this.mutations=Objects.requireNonNull(mutations);
    }
    void fail(UUID generation,UUID physicalOwner,long epoch){
        operate(generation,physicalOwner,epoch,"fail",false);
    }
    int cleanup(UUID generation,UUID physicalOwner,long epoch){
        return operate(generation,physicalOwner,epoch,"cleanup",false);
    }
    void failExpiredLease(UUID generation,UUID physicalOwner,long epoch){
        operate(generation,physicalOwner,epoch,"fail",true);
    }
    void expire(UUID generation){
        operate(generation,null,0,"expire",false);
    }
    NativeDemoCleanupRecoveryMaintenance.Result recover(NativeDemoCleanupRecovery.Command command,Runnable fence,Instant maintenanceDeadline,boolean rollback,Consumer<NativeDemoCleanupRecoveryMaintenance.Result> receipt){
        var hint=store.routingHint(command.generationId());
        String phase=NativeDemoCleanupRecovery.phase(hint,command,clock.instant());
        var result=new java.util.concurrent.atomic.AtomicReference<NativeDemoCleanupRecoveryMaintenance.Result>();
        operate(command.generationId(),command.physicalOwner(),command.physicalEpoch(),phase,phase.equals("fail"),command,fence,maintenanceDeadline,rollback,value->{
            receipt.accept(value);
            result.set(value);
        }
        );
        return Objects.requireNonNull(result.get());
    }
    private int operate(UUID generation,UUID physicalOwner,long epoch,String verb,boolean requireExpiredLease){
        return operate(generation,physicalOwner,epoch,verb,requireExpiredLease,null,()->{
        }
        ,null,false,null);
    }
    private int operate(UUID generation,UUID physicalOwner,long epoch,String verb,boolean requireExpiredLease,NativeDemoCleanupRecovery.Command recovery,Runnable fence,Instant maintenanceDeadline,boolean rollback,Consumer<NativeDemoCleanupRecoveryMaintenance.Result> receipt){
        boolean fail=verb.equals("fail"),expire=verb.equals("expire");
        if((expire?epoch!=0||physicalOwner!=null:epoch<1||physicalOwner==null)||TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalArgumentException("Independent exact physical cleanup transaction required");
        return tx.execute(status->{
            requireBoundConnection();
            fence.run();
            if(rollback)status.setRollbackOnly();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
                @Override public void beforeCommit(boolean readOnly){
                    fence.run();
                }
            }
            );
            long captureStart=System.nanoTime();
            Instant observed=clock.instant(),until=recovery==null?observed.plusSeconds(1):recoveryDeadline(observed,maintenanceDeadline);
            String workload=NativeDemoGenerationResolver.WORKLOAD;
            var serviceSource=workloadSources.readCurrent(workload,observed);
            credentials.authenticate(workload,serviceSource.proof().credentialDigest());
            until=min(until,serviceSource.proof().authorityBoundary());
            var state=store.lock(generation);
            if(recovery==null)store.requireCleanupReadyHeld(state);
            else if(!verb.equals(NativeDemoCleanupRecovery.phase(state,recovery,clock.instant())))throw denied();
            if(!Objects.equals(state.owner(),physicalOwner)||state.epoch()!=epoch||!(expire?state.status().equals("PENDING"):fail?state.status().equals("RUNNING"):Set.of("FAILED","EXPIRED").contains(state.status())))throw denied();
            if(expire){
                if(state.staged()!=0||state.delegation()==null||state.authorityUntil()==null||clock.instant().isBefore(state.authorityUntil())||jdbc.queryForObject("SELECT COUNT(*) FROM demo_export_usage WHERE generation_id=? FOR SHARE",Long.class,generation.toString())!=0)throw denied();
                var proofs=jdbc.queryForList("SELECT expires_at FROM pbac_delegation WHERE id=? FOR SHARE",state.delegation().toString());
                if(proofs.size()!=1||!instant(proofs.getFirst().get("expires_at")).equals(state.authorityUntil()))throw denied();
            }
            if(requireExpiredLease&&(state.leaseUntil()==null||clock.instant().isBefore(state.leaseUntil())))throw denied();
            boolean platform=state.scope().equals("PLATFORM");
            var scope=new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":state.scopeId().toString());
            String action=((registry).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((verb))){
                case "false|cleanup" -> Set.of("demo.generation.technical.tenant.cleanup");
                 case "false|expire" -> Set.of("demo.generation.technical.tenant.expire");
                 case "false|fail" -> Set.of("demo.generation.technical.tenant.fail");
                 case "true|cleanup" -> Set.of("demo.generation.technical.platform.cleanup");
                 case "true|expire" -> Set.of("demo.generation.technical.platform.expire");
                 case "true|fail" -> Set.of("demo.generation.technical.platform.fail");
                 default -> throw new IllegalArgumentException("Unknown execution operation");
            }
            ).action());
            var grants=serviceSource.authorizedGrants(scope,action,registry);
            if(grants.isEmpty())throw denied();
            var validatedRelease=policies.readValidatedActiveForExecution(registry,Set.of());
            var release=validatedRelease.release();
            var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text("workload:"+workload),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),new PolicyModel.Text(generation.toString()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("workload"))),new PolicyModel.Text(workload),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("status"))),new PolicyModel.Text(state.status()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("physicalEpoch"))),new PolicyModel.IntegerValue(epoch),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("inputHash"))),new PolicyModel.Text(state.inputHash()));
            Instant deadline=until;
            guard(deadline);
            var snapshot=new PbacExecutionService.Snapshot(generation.toString(),new PolicyModel.Request("workload:"+workload,scope,scope,action,("native-demo-generation-cleanup"),true,facts,observed),grants,validatedRelease.bundle(),release.epoch(),observed,deadline);
            return new PbacExecutionService(registry,ignored->snapshot,clock,record->decisions.accept(List.of(record)),Map.of()).execute(new PbacExecutionService.Invocation(("demo.generation.technical."+((platform)?"platform":"tenant")+"."+(verb)),generation.toString()),()->{
                if(recovery!=null){
                    NativeDemoCleanupRecovery.persistHeld(jdbc,state,recovery,clock.instant(),value->receipt.accept(new NativeDemoCleanupRecoveryMaintenance.Result(value,serviceSource.proof(),release.epoch(),deadline)));
                    fence.run();
                    guard(deadline);
                    return 0;
                }
                if(expire){
                    if(jdbc.update("UPDATE native_demo_usage_generation SET status='EXPIRED',revision=revision+1,cleanup_revision=cleanup_revision+1,cleanup_state='READY',cleanup_next_at=NULL,cleanup_reason=NULL,cleanup_attempts=0 WHERE id=? AND status='PENDING' AND revision=? AND lease_token=0 AND lease_owner IS NULL AND staged_rows=0",generation.toString(),state.revision())!=1)throw denied();
                    mutations.accept(new Mutation(workload,generation,null,0,state.scope(),state.scopeId(),state.inputHash(),release.epoch(),0,"QUEUED_EXPIRED"));
                    guard(deadline);
                    return 0;
                }
                if(fail){
                    boolean expired=state.authorityUntil()==null||!clock.instant().isBefore(state.authorityUntil());
                    store.fail(state,expired);
                    mutations.accept(new Mutation(workload,generation,physicalOwner,epoch,state.scope(),state.scopeId(),state.inputHash(),release.epoch(),0,expired?"EXPIRED":"FAILED"));
                    guard(deadline);
                    return 0;
                }
                long mutationStart=System.nanoTime();
                var ids=jdbc.queryForList("SELECT id FROM demo_export_usage WHERE generation_id=? AND generation_lease_token=? ORDER BY id LIMIT 16 FOR UPDATE",Long.class,generation.toString(),epoch);
                if (ids.isEmpty() && !jdbc.queryForList(
                        "SELECT id FROM demo_export_usage WHERE generation_id=? LIMIT 1 FOR SHARE",
                        Long.class, generation.toString()).isEmpty()) {
                    // Rows from another physical generation cannot be deleted by this owner.
                    // Fail closed so the independent cleanup diagnostic stops polling them.
                    throw denied();
                }
                for(Long id:ids){
                    if(id<state.plan().rowId(0)||id>state.plan().lastId())throw denied();
                }
                long rowsLocked=System.nanoTime();
                int removed=0;
                if(!ids.isEmpty()){
                    var args=new ArrayList<Object>(ids.size()+2);
                    args.add(generation.toString());
                    args.add(epoch);
                    args.addAll(ids);
                    String placeholders=String.join(",",Collections.nCopies(ids.size(),"?"));
                    removed=jdbc.update("DELETE FROM demo_export_usage WHERE generation_id=? AND generation_lease_token=? AND id IN ("+placeholders+")",args.toArray());
                }
                if(removed!=ids.size())throw denied();
                if(jdbc.update("UPDATE native_demo_usage_generation SET cleanup_revision=cleanup_revision+1,cleanup_state='READY',cleanup_next_at=NULL,cleanup_reason=NULL,cleanup_attempts=0 WHERE id=? AND revision=?",generation.toString(),state.revision())!=1)throw denied();
                long auditStart=System.nanoTime();
                mutations.accept(new Mutation(workload,generation,physicalOwner,epoch,state.scope(),state.scopeId(),state.inputHash(),release.epoch(),removed,"CLEANUP"));
                try {
                    guard(deadline);
                } catch (AccessDeniedException expired) {
                    long failedAt=System.nanoTime();
                    org.slf4j.LoggerFactory.getLogger(JdbcNativeDemoGenerationCleanup.class).warn(
                            "Private generation cleanup exceeded its authorization deadline: rows={}, authorityMs={}, lockMs={}, writeMs={}, auditMs={}",
                            removed, elapsedMillis(captureStart,mutationStart), elapsedMillis(mutationStart,rowsLocked),
                            elapsedMillis(rowsLocked,auditStart), elapsedMillis(auditStart,failedAt));
                    throw expired;
                }
                return removed;
            }
            );
        }
        );
    }
    private static long elapsedMillis(long start,long end){
        return java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(end-start);
    }
    private void guard(Instant until){
        if(!clock.instant().isBefore(until))throw denied();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
            @Override public void beforeCommit(boolean readOnly){
                if(!clock.instant().isBefore(until))throw denied();
            }
        });
    }
    private Instant instant(Object value){
        if(value instanceof LocalDateTime time)return time.atZone(zone).toInstant();
        if(value instanceof java.sql.Timestamp time)return time.toLocalDateTime().atZone(zone).toInstant();
        throw new IllegalStateException("Actual registered service expiry required");
    }
    private static Instant min(Instant a,Instant b){
        return a.isBefore(b)?a:b;
    }
    private static AccessDeniedException denied(){
        return new AccessDeniedException("Current independent private physical cleanup authority required");
    }
    private void requireBoundConnection(){
        var connection=org.springframework.jdbc.datasource.DataSourceUtils.getConnection(source);
        try{
            if(!TransactionSynchronizationManager.isActualTransactionActive()||!org.springframework.jdbc.datasource.DataSourceUtils.isConnectionTransactional(connection,source))throw new IllegalStateException("Same-source owned JDBC transaction required");
        }
        finally{
            org.springframework.jdbc.datasource.DataSourceUtils.releaseConnection(connection,source);
        }
    }
    static Instant recoveryDeadline(Instant now,Instant requested){
        if(requested==null||!now.isBefore(requested))throw new AccessDeniedException("Fixed maintenance deadline expired");
        return min(requested,now.plusSeconds(10));
    }
}
