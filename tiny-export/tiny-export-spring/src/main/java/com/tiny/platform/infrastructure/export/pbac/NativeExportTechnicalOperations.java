package com.tiny.platform.infrastructure.export.pbac;
import com.tiny.platform.accesscontrol.application.pbac.*;import com.tiny.platform.accesscontrol.domain.pbac.*;import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.identityaccess.application.port.RegisteredWorkloadCredentialVerifier;
import java.time.*;import java.util.*;import java.util.function.Consumer;import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;import org.springframework.security.access.AccessDeniedException;import org.springframework.transaction.*;import org.springframework.transaction.support.*;
/** Finite independent service PEP; expired original user execution never becomes a new execution grant. */
final class NativeExportTechnicalOperations {
 record Mutation(String workload,String scopeType,Long scopeId,UUID job,long physicalEpoch,String inputHash,long releaseEpoch,String event,int affected){}
 private record Recovery(NativeExportRetentionRecovery.Command command, Runnable fence,
                         Instant until, boolean rollback, Consumer<NativeExportRetentionRecovery.Receipt> audit) {}
 private final NativeExportPhaseDiagnostics diagnostics;
 private final DataSource source;
 private final JdbcWorkloadSourceStore workloadSources;private final JdbcTemplate jdbc;private final JdbcNativeExportJobs jobs;private final TransactionTemplate tx;private final RegisteredWorkloadCredentialVerifier credentials;private final JdbcPolicyReleaseStore policies;private final OperationRegistry registry;private final Clock clock;private final ZoneId zone;private final Consumer<List<PbacExecutionService.AuditRecord>> decisions;private final Consumer<Mutation> mutations;
 NativeExportTechnicalOperations(DataSource source,PlatformTransactionManager manager,RegisteredWorkloadCredentialVerifier credentials,JdbcPolicyReleaseStore policies,OperationRegistry registry,Clock clock,ZoneId zone,Consumer<List<PbacExecutionService.AuditRecord>> decisions,Consumer<Mutation> mutations){this.source=Objects.requireNonNull(source);diagnostics=new NativeExportPhaseDiagnostics(source,manager,clock,zone);workloadSources=new JdbcWorkloadSourceStore(source,zone);jdbc=new JdbcTemplate(Objects.requireNonNull(source));jdbc.setQueryTimeout(10);jobs=new JdbcNativeExportJobs(source,zone,clock);tx=new TransactionTemplate(Objects.requireNonNull(manager));tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);tx.setTimeout(10);this.credentials=Objects.requireNonNull(credentials);this.policies=Objects.requireNonNull(policies);this.registry=Objects.requireNonNull(registry);this.clock=Objects.requireNonNull(clock);this.zone=Objects.requireNonNull(zone);this.decisions=Objects.requireNonNull(decisions);this.mutations=Objects.requireNonNull(mutations);}
 boolean retentionAttempt(UUID job, Set<String> phases, String owner, long epoch, NativeExportPhaseDiagnostics.Work action) throws Exception {
  return diagnostics.attempt(job, NativeExportPhaseDiagnostics.Phase.RETENTION, phases, owner, epoch, action);
 }
 void fail(UUID job,UUID owner,long epoch){operate(job,"fail",owner,epoch,false);}
 void failExpiredLease(UUID job,UUID owner,long epoch){operate(job,"fail",owner,epoch,true);}
 void expire(UUID job){operate(job,"expire",null,0,false);}
 void retire(UUID job){operate(job,"retire",null,-1,false);}
 int cleanup(UUID job,long epoch){return operate(job,"cleanup",null,epoch,false);}
 void recoverRetention(NativeExportRetentionRecovery.Command command, Runnable fence, Instant until, boolean rollback,
                       Consumer<NativeExportRetentionRecovery.Receipt> audit) {
  Objects.requireNonNull(command);
  var recovery = new Recovery(command, Objects.requireNonNull(fence), Objects.requireNonNull(until), rollback, Objects.requireNonNull(audit));
  operate(command.jobId(), command.verb(), command.leaseOwner(), command.leaseToken(), "RUNNING".equals(command.status()), recovery);
 }
 private int operate(UUID id,String verb,UUID owner,long epoch,boolean leaseExpired) {
  return operate(id,verb,owner,epoch,leaseExpired,null);
 }
 private int operate(UUID id,String verb,UUID owner,long epoch,boolean leaseExpired,Recovery recovery){if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Independent technical transaction required");var hints=jdbc.queryForList("SELECT scope_type,scope_id FROM pbac_export_job WHERE id=?",id.toString());if(hints.size()!=1)throw denied();String expectedType=hints.getFirst().get("scope_type").toString();Long expectedScope=hints.getFirst().get("scope_id")==null?null:((Number)hints.getFirst().get("scope_id")).longValue();return tx.execute(status->{if(recovery!=null)requireRecoveryConnection();Instant observed=clock.instant();String workload=NativeExportRowAuthority.WORKLOAD;var serviceSource=workloadSources.readCurrent(workload,observed);credentials.authenticate(workload,serviceSource.proof().credentialDigest());Instant until=min(observed.plusSeconds(recovery==null?1:10),serviceSource.proof().endsAt());var job=jobs.lockAfterTenant(id,expectedType,expectedScope).orElseThrow();
  if (recovery == null) {
   diagnostics.requireDueHeld(id, NativeExportPhaseDiagnostics.Phase.RETENTION);
  } else {
   var command = recovery.command();
   if (!job.status().equals(command.status()) || !job.inputHash().equals(command.inputHash())
       || !Objects.equals(job.delegationId(), command.delegationId()) || !Objects.equals(job.leaseOwner(), command.leaseOwner())
       || job.leaseToken() != command.leaseToken()) throw denied();
   recovery.fence().run();
   if (recovery.rollback()) status.setRollbackOnly();
   until = min(until, recovery.until());
   TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
     public void beforeCommit(boolean readOnly) { recovery.fence().run(); }
   });
  }
  boolean authExpired=job.authorityUntil()!=null&&!clock.instant().isBefore(job.authorityUntil()),retentionExpired=!clock.instant().isBefore(job.expiresAt());
  if(verb.equals("fail")){if(!job.status().equals("RUNNING")||epoch<1||!Objects.equals(job.leaseOwner(),owner)||job.leaseToken()!=epoch||leaseExpired&&(job.leaseUntil()==null||clock.instant().isBefore(job.leaseUntil())))throw denied();}
  else if(verb.equals("expire")){if(!job.status().equals("PENDING")||job.leaseToken()!=0||job.leaseOwner()!=null||!authExpired||job.delegationId()==null||jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_manifest WHERE job_id=? FOR SHARE",Long.class,id.toString())!=0||jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_artifact WHERE job_id=? FOR SHARE",Long.class,id.toString())!=0)throw denied();var original=jdbc.queryForList("SELECT expires_at FROM pbac_delegation WHERE id=? FOR SHARE",job.delegationId().toString());if(original.size()!=1||!instant(original.getFirst().get("expires_at")).equals(job.authorityUntil()))throw denied();}
  else if(verb.equals("retire")){if(!job.status().equals("PUBLISHED")||!retentionExpired||job.leaseToken()<1||job.manifestSha256()==null)throw denied();}
  else if(!Set.of("FAILED","EXPIRED").contains(job.status())||epoch<0||job.leaseToken()!=epoch)throw denied();
  boolean platform=job.scopeType().equals("PLATFORM");var scope=new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":job.scopeId().toString());String action=((registry).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((verb))){case "false|retire" -> Set.of("export.technical.tenant.retire"); case "false|cleanup" -> Set.of("export.technical.tenant.cleanup"); case "false|expire" -> Set.of("export.technical.tenant.expire"); case "false|fail" -> Set.of("export.technical.tenant.fail"); case "true|retire" -> Set.of("export.technical.platform.retire"); case "true|cleanup" -> Set.of("export.technical.platform.cleanup"); case "true|expire" -> Set.of("export.technical.platform.expire"); case "true|fail" -> Set.of("export.technical.platform.fail"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());var grants=serviceSource.authorizedGrants(scope,action,registry);if(grants.isEmpty())throw denied();var release=policies.readActiveForExecution();var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text("workload:"+workload),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),new PolicyModel.Text(id.toString()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("workload"))),new PolicyModel.Text(workload),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("status"))),new PolicyModel.Text(job.status()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("physicalEpoch"))),new PolicyModel.IntegerValue(job.leaseToken()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("inputHash"))),new PolicyModel.Text(job.inputHash()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("authorityExpired"))),new PolicyModel.Flag(authExpired),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("retentionExpired"))),new PolicyModel.Flag(retentionExpired));Instant deadline=until;guard(deadline);var snapshot=new PbacExecutionService.Snapshot(id.toString(),new PolicyModel.Request("workload:"+workload,scope,scope,action,("native-export-technical"),true,facts,observed),grants,release.compile(registry,Set.of()),release.epoch(),observed,deadline);return new PbacExecutionService(registry,ignored->snapshot,clock,record->decisions.accept(List.of(record)),Map.of()).execute(new PbacExecutionService.Invocation(("export.technical."+((platform)?"platform":"tenant")+"."+(verb)),id.toString()),()->{
   if (recovery != null) {
    long next = NativeExportRetentionRecovery.restoreHeld(jdbc, recovery.command());
    var proof = serviceSource.proof();
    recovery.audit().accept(new NativeExportRetentionRecovery.Receipt(recovery.command(), next,
        proof.sourceId(), proof.generation(), proof.definitionSha256(), release.epoch()));
    recovery.fence().run();
    guard(deadline);
    return 0;
   }
   int affected=0;
   if(!verb.equals("cleanup")){String terminal=verb.equals("fail")?"FAILED":"EXPIRED";if(jdbc.update("UPDATE pbac_export_job SET status=?,lease_until=NULL WHERE id=? AND status=? AND lease_token=?",terminal,id.toString(),job.status(),job.leaseToken())!=1)throw denied();jdbc.update("UPDATE pbac_export_download SET status='EXPIRED',verification_document=NULL,verified_until=NULL WHERE job_id=?",id.toString());}
   else{var chunks=jdbc.queryForList("SELECT c.artifact_id,c.sequence_no FROM pbac_export_artifact_chunk c JOIN pbac_export_artifact a ON a.id=c.artifact_id WHERE a.job_id=? AND a.lease_token=? ORDER BY c.artifact_id,c.sequence_no LIMIT 64 FOR UPDATE",id.toString(),epoch);for(var chunk:chunks)affected+=jdbc.update("DELETE FROM pbac_export_artifact_chunk WHERE artifact_id=? AND sequence_no=?",chunk.get("artifact_id"),chunk.get("sequence_no"));if(affected!=chunks.size())throw denied();if(chunks.isEmpty()){var manifest=jdbc.queryForList("SELECT sheet_no,position_no FROM pbac_export_manifest WHERE job_id=? AND lease_token=? ORDER BY sheet_no,position_no LIMIT 256 FOR UPDATE",id.toString(),epoch);for(var row:manifest)affected+=jdbc.update("DELETE FROM pbac_export_manifest WHERE job_id=? AND sheet_no=? AND position_no=? AND lease_token=?",id.toString(),row.get("sheet_no"),row.get("position_no"),epoch);if(affected!=manifest.size())throw denied();if(manifest.isEmpty()){jdbc.update("DELETE FROM pbac_export_artifact WHERE job_id=? AND lease_token=?",id.toString(),epoch);jdbc.update("DELETE FROM pbac_export_sheet WHERE job_id=?",id.toString());if(jdbc.update("UPDATE pbac_export_job SET storage_reservation_bytes=0,file_key=NULL,file_sha256=NULL,file_size=NULL,manifest_sha256=NULL WHERE id=? AND status IN('FAILED','EXPIRED') AND lease_token=?",id.toString(),epoch)!=1)throw denied();}}}
   if(jdbc.update("UPDATE pbac_export_job SET retention_revision=retention_revision+1,retention_reason=NULL,retention_next_at=NULL WHERE id=?",id.toString())!=1)throw denied();
   mutations.accept(new Mutation(workload,job.scopeType(),job.scopeId(),id,job.leaseToken(),job.inputHash(),release.epoch(),verb,affected));guard(deadline);return affected;});});}
 private void requireRecoveryConnection() {
  var connection = org.springframework.jdbc.datasource.DataSourceUtils.getConnection(source);
  try {
   if (!TransactionSynchronizationManager.isActualTransactionActive()
       || !org.springframework.jdbc.datasource.DataSourceUtils.isConnectionTransactional(connection, source)) {
    throw new IllegalStateException("Same-source owned export recovery transaction required");
   }
  } finally {
   org.springframework.jdbc.datasource.DataSourceUtils.releaseConnection(connection, source);
  }
 }
 private void guard(Instant until){if(!clock.instant().isBefore(until))throw denied();TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){if(!clock.instant().isBefore(until))throw denied();}});}
 private Instant instant(Object value){if(value instanceof LocalDateTime time)return time.atZone(zone).toInstant();if(value instanceof java.sql.Timestamp time)return time.toLocalDateTime().atZone(zone).toInstant();throw new IllegalStateException("Actual stored service time required");}private static Instant min(Instant a,Instant b){return a.isBefore(b)?a:b;}private static AccessDeniedException denied(){return new AccessDeniedException("Current independent finite native export technical authority required");}
}
