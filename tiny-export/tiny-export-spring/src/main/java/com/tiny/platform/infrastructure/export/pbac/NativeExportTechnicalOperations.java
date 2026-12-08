package com.tiny.platform.infrastructure.export.pbac;
import com.tiny.platform.accesscontrol.application.pbac.*;import com.tiny.platform.accesscontrol.domain.pbac.*;import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.identityaccess.application.port.RegisteredWorkloadCredentialVerifier;
import java.time.*;import java.util.*;import java.util.function.Consumer;import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;import org.springframework.security.access.AccessDeniedException;import org.springframework.transaction.*;import org.springframework.transaction.support.*;
/** Internal failure disposal and independently authorized retention operations. */
final class NativeExportTechnicalOperations {
 static final String SYSTEM_FAILURE_ACTOR = "system:export-failure";
 static final String SYSTEM_DELIVERY_ACTOR = "system:export-delivery";
 record Mutation(String workload,String scopeType,Long scopeId,UUID job,long physicalEpoch,String inputHash,long releaseEpoch,String event,int affected){}
 private record Recovery(NativeExportRetentionRecovery.Command command, Runnable fence,
                         Instant until, boolean rollback, boolean disposeTest, Consumer<NativeExportRetentionRecovery.Receipt> audit) {}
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
 boolean retireDelivery(UUID id, String expectedStatus, long epoch) {
  if (TransactionSynchronizationManager.isActualTransactionActive()) {
   throw new IllegalStateException("Independent export delivery retirement required");
  }
  var hints = jdbc.queryForList("SELECT scope_type,scope_id FROM pbac_export_job WHERE id=?", id.toString());
  if (hints.isEmpty()) return false;
  var hint = hints.getFirst();
  Long scope = hint.get("scope_id") == null ? null : ((Number) hint.get("scope_id")).longValue();
  return Boolean.TRUE.equals(tx.execute(status -> {
   var job = jobs.lockAfterTenant(id, hint.get("scope_type").toString(), scope).orElseThrow();
   if (!expectedStatus.equals(job.status()) || job.leaseToken() != epoch) return false;
   diagnostics.requireDueHeld(id, NativeExportPhaseDiagnostics.Phase.RETENTION);
   String delivery = jobs.deliveryState(job);
   boolean abandoned = "SYNC_OPEN".equals(delivery) && job.authorityUntil() != null
       && !clock.instant().isBefore(job.authorityUntil());
   if (!abandoned && !terminalDelivery(delivery)) return false;

   String verb;
   if ("PENDING".equals(job.status())) {
    if (epoch != 0 || job.delegationId() == null || job.leaseOwner() != null || job.leaseUntil() != null
        || job.artifactId() != null || job.manifestSha256() != null || "DELIVERED".equals(delivery)
        || !jdbc.queryForList("SELECT id FROM pbac_export_artifact WHERE job_id=? LIMIT 1 FOR UPDATE",
            String.class, id.toString()).isEmpty()
        || !jdbc.queryForList("SELECT position_no FROM pbac_export_manifest WHERE job_id=? LIMIT 1 FOR UPDATE",
            Long.class, id.toString()).isEmpty()) throw denied();
    verb = "expire";
   } else if ("PUBLISHED".equals(job.status())) {
    if (epoch < 1 || job.artifactId() == null || job.fileSha256() == null || job.fileSize() == null
        || job.manifestSha256() == null || job.leaseOwner() != null || job.leaseUntil() != null
        || jdbc.queryForList("""
          SELECT id FROM pbac_export_artifact
          WHERE id=? AND job_id=? AND lease_token=? AND state='SEALED'
            AND expected_sha256=? AND expected_size=? AND manifest_sha256=? FOR UPDATE
          """, String.class, job.artifactId().toString(), id.toString(), epoch, job.fileSha256(), job.fileSize(),
            job.manifestSha256()).size() != 1) throw denied();
    if (!jdbc.queryForList("""
          SELECT id FROM pbac_export_download
          WHERE job_id=? AND status<>'EXPIRED' AND expires_at>? LIMIT 1 FOR UPDATE
          """, String.class, id.toString(), LocalDateTime.ofInstant(clock.instant(), zone)).isEmpty()) return false;
    verb = "retire";
   } else {
    return false;
   }

   if (abandoned) jobs.recordDelivery(job, delivery, "SYNC_INTERRUPTED");
   mutateHeld(job, verb, SYSTEM_DELIVERY_ACTOR, policies.readActiveForExecution().epoch());
   return true;
  }));
 }
 static boolean terminalDelivery(String state) {
  return "DELIVERED".equals(state) || "SYNC_INTERRUPTED".equals(state);
 }
 int cleanup(UUID job,long epoch){return operate(job,"cleanup",null,epoch,false);}
 void recoverRetention(NativeExportRetentionRecovery.Command command, Runnable fence, Instant until, boolean rollback, boolean disposeTest,
                       Consumer<NativeExportRetentionRecovery.Receipt> audit) {
  Objects.requireNonNull(command);
  var recovery = new Recovery(command, Objects.requireNonNull(fence), Objects.requireNonNull(until), rollback, disposeTest, Objects.requireNonNull(audit));
  operate(command.jobId(), command.verb(), command.leaseOwner(), command.leaseToken(), "RUNNING".equals(command.status()), recovery);
 }
 private int operate(UUID id,String verb,UUID owner,long epoch,boolean leaseExpired) {
  return operate(id,verb,owner,epoch,leaseExpired,null);
 }
 private int operate(UUID id,String verb,UUID owner,long epoch,boolean leaseExpired,Recovery recovery){if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Independent technical transaction required");var hints=jdbc.queryForList("SELECT scope_type,scope_id,status,delivery_state," + NativeExportRetentionRecovery.REVIEWED_TEST_DISPOSAL + " AS reviewed_test_disposal FROM pbac_export_job WHERE id=?",id.toString());if(hints.size()!=1)throw denied();String expectedType=hints.getFirst().get("scope_type").toString();Long expectedScope=hints.getFirst().get("scope_id")==null?null:((Number)hints.getFirst().get("scope_id")).longValue();return tx.execute(status->{if(recovery!=null)requireRecoveryConnection();if (recovery == null && ("fail".equals(verb) || "cleanup".equals(verb)
      && "FAILED".equals(hints.getFirst().get("status")))) {
   var job = jobs.lockAfterTenant(id, expectedType, expectedScope).orElseThrow();
   diagnostics.requireDueHeld(id, NativeExportPhaseDiagnostics.Phase.RETENTION);
   validateFailureDisposal(job, verb, owner, epoch, leaseExpired, clock.instant());
   requireUnpublishedArtifactHeld(job);
   return mutateHeld(job, verb, SYSTEM_FAILURE_ACTOR, policies.readActiveForExecution().epoch());
  }
  if (recovery == null && "cleanup".equals(verb) && "EXPIRED".equals(hints.getFirst().get("status"))
      && terminalDelivery((String) hints.getFirst().get("delivery_state"))) {
   var job = jobs.lockAfterTenant(id, expectedType, expectedScope).orElseThrow();
   diagnostics.requireDueHeld(id, NativeExportPhaseDiagnostics.Phase.RETENTION);
   if (!"EXPIRED".equals(job.status()) || job.leaseToken() != epoch || job.leaseOwner() != null
       || job.leaseUntil() != null || !terminalDelivery(jobs.deliveryState(job))) throw denied();
   return mutateHeld(job, verb, SYSTEM_DELIVERY_ACTOR, policies.readActiveForExecution().epoch());
  }
  if (recovery != null && recovery.disposeTest()) {
   var job = jobs.lockAfterTenant(id, expectedType, expectedScope).orElseThrow();
   requireRecoveryTarget(job, recovery.command());
   var request = new NativeExportDocuments(new tools.jackson.databind.ObjectMapper()).readRequest(job.request());
   if (!"PLATFORM".equals(job.scopeType()) || !job.status().equals("PUBLISHED") || epoch<1
       || job.artifactId()==null || job.fileSha256()==null || job.manifestSha256()==null
       || request.sheets().stream().anyMatch(sheet -> !"demo_export_usage".equals(sheet.dataset()))) throw denied();
   if (!jdbc.queryForList("""
       SELECT id FROM pbac_export_download
       WHERE job_id=? AND status<>'EXPIRED' AND expires_at>? LIMIT 1 FOR UPDATE
       """, String.class, id.toString(), LocalDateTime.ofInstant(clock.instant(),zone)).isEmpty()) throw denied();
   if (jdbc.queryForList("""
       SELECT id FROM pbac_export_artifact WHERE job_id=? AND id=? AND lease_token=? AND state='SEALED'
       FOR UPDATE
       """, String.class, id.toString(), job.artifactId().toString(), epoch).size()!=1) throw denied();
   recovery.fence().run();
   if (recovery.rollback()) status.setRollbackOnly();
   long releaseEpoch = policies.readActiveForExecution().epoch();
   long next = NativeExportRetentionRecovery.retireReviewedTestHeld(jdbc, recovery.command());
   recovery.audit().accept(new NativeExportRetentionRecovery.Receipt(recovery.command(), next, null, null, null, releaseEpoch, true));
   recovery.fence().run();
   TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
    @Override public void beforeCommit(boolean readOnly) { recovery.fence().run(); }
   });
   guard(recovery.until());
   return 0;
  }
  if (recovery == null && "cleanup".equals(verb) && "EXPIRED".equals(hints.getFirst().get("status"))
      && Set.of("1", "true").contains(Objects.toString(hints.getFirst().get("reviewed_test_disposal")))) {
   var job = jobs.lockAfterTenant(id, expectedType, expectedScope).orElseThrow();
   diagnostics.requireDueHeld(id, NativeExportPhaseDiagnostics.Phase.RETENTION);
   if (!"EXPIRED".equals(job.status()) || job.leaseToken()!=epoch || job.leaseOwner()!=null || job.leaseUntil()!=null
       || jdbc.queryForList("SELECT id FROM pbac_export_job WHERE id=? AND "
           + NativeExportRetentionRecovery.REVIEWED_TEST_DISPOSAL + " FOR UPDATE", String.class, id.toString()).size()!=1) throw denied();
   return mutateHeld(job, verb, SYSTEM_FAILURE_ACTOR, policies.readActiveForExecution().epoch());
  }
  if (recovery != null && ("fail".equals(verb) || "FAILED".equals(recovery.command().status()))) {
   var job = jobs.lockAfterTenant(id, expectedType, expectedScope).orElseThrow();
   requireRecoveryTarget(job, recovery.command());
   validateFailureDisposal(job, verb, owner, epoch, leaseExpired, clock.instant());
   requireUnpublishedArtifactHeld(job);
   recovery.fence().run();
   if (recovery.rollback()) status.setRollbackOnly();
   TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
    @Override public void beforeCommit(boolean readOnly) { recovery.fence().run(); }
   });
   long releaseEpoch = policies.readActiveForExecution().epoch();
   long next = NativeExportRetentionRecovery.restoreSystemFailureHeld(jdbc, recovery.command());
   recovery.audit().accept(new NativeExportRetentionRecovery.Receipt(
       recovery.command(), next, null, null, null, releaseEpoch));
   recovery.fence().run();
   guard(recovery.until());
   return 0;
  }
  Instant observed=clock.instant();String workload=NativeExportRowAuthority.WORKLOAD;var serviceSource=workloadSources.readCurrent(workload,observed);credentials.authenticate(workload,serviceSource.proof().credentialDigest());Instant until=min(observed.plusSeconds(recovery==null?1:10),serviceSource.proof().authorityBoundary());var job=jobs.lockAfterTenant(id,expectedType,expectedScope).orElseThrow();
  if (recovery == null) {
   diagnostics.requireDueHeld(id, NativeExportPhaseDiagnostics.Phase.RETENTION);
  } else {
   var command = recovery.command();
   requireRecoveryTarget(job, command);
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
   int affected = mutateHeld(job, verb, workload, release.epoch());
   guard(deadline);
   return affected;
  });});}
 private static void requireRecoveryTarget(JdbcNativeExportJobs.Job job, NativeExportRetentionRecovery.Command command) {
   if (!job.status().equals(command.status()) || !job.inputHash().equals(command.inputHash())
       || !Objects.equals(job.delegationId(), command.delegationId()) || !Objects.equals(job.leaseOwner(), command.leaseOwner())
       || job.leaseToken() != command.leaseToken()) throw denied();
 }
 private void requireUnpublishedArtifactHeld(JdbcNativeExportJobs.Job job) {
   var incompatible = jdbc.queryForList("""
       SELECT id FROM pbac_export_artifact
       WHERE job_id=? AND (lease_token<>? OR state<>'STAGING') LIMIT 1 FOR UPDATE
       """, String.class, job.id().toString(), job.leaseToken());
   if (!incompatible.isEmpty()) throw denied();
 }
 static void validateFailureDisposal(JdbcNativeExportJobs.Job job, String verb, UUID owner, long epoch,
                                    boolean expiredLease, Instant now) {
  if (epoch < 1 || epoch != job.leaseToken() || job.manifestSha256() != null || job.leaseOwner() == null) {
   throw denied();
  }
  if ("fail".equals(verb)) {
   if (!"RUNNING".equals(job.status()) || !job.leaseOwner().equals(owner) || job.leaseUntil() == null
       || expiredLease != !now.isBefore(job.leaseUntil())) throw denied();
  } else if (!"cleanup".equals(verb) || !"FAILED".equals(job.status()) || job.leaseUntil() != null) {
   throw denied();
  }
 }
 private int mutateHeld(JdbcNativeExportJobs.Job job, String verb, String workload, long releaseEpoch) {
   UUID id = job.id();
   long epoch = job.leaseToken();
   int affected=0;
   if(!verb.equals("cleanup")){String terminal=verb.equals("fail")?"FAILED":"EXPIRED";if(jdbc.update("UPDATE pbac_export_job SET status=?,lease_until=NULL WHERE id=? AND status=? AND lease_token=?",terminal,id.toString(),job.status(),job.leaseToken())!=1)throw denied();jdbc.update("UPDATE pbac_export_download SET status='EXPIRED',verification_document=NULL,verified_until=NULL WHERE job_id=?",id.toString());}
   else{var chunks=jdbc.queryForList("SELECT c.artifact_id,c.sequence_no FROM pbac_export_artifact_chunk c JOIN pbac_export_artifact a ON a.id=c.artifact_id WHERE a.job_id=? AND a.lease_token=? ORDER BY c.artifact_id,c.sequence_no LIMIT 64 FOR UPDATE",id.toString(),epoch);for(var chunk:chunks)affected+=jdbc.update("DELETE FROM pbac_export_artifact_chunk WHERE artifact_id=? AND sequence_no=?",chunk.get("artifact_id"),chunk.get("sequence_no"));if(affected!=chunks.size())throw denied();if(chunks.isEmpty()){var manifest=jdbc.queryForList("SELECT sheet_no,position_no FROM pbac_export_manifest WHERE job_id=? AND lease_token=? ORDER BY sheet_no,position_no LIMIT 256 FOR UPDATE",id.toString(),epoch);if (!manifest.isEmpty()) {
    affected = jdbc.update("""
        DELETE FROM pbac_export_manifest WHERE job_id=? AND lease_token=?
        ORDER BY sheet_no,position_no LIMIT 256
        """, id.toString(), epoch);
   }if(affected!=manifest.size())throw denied();if(manifest.isEmpty()){jdbc.update("DELETE FROM pbac_export_artifact WHERE job_id=? AND lease_token=?",id.toString(),epoch);jdbc.update("DELETE FROM pbac_export_sheet WHERE job_id=?",id.toString());if(jdbc.update("UPDATE pbac_export_job SET storage_reservation_bytes=0,file_key=NULL,file_sha256=NULL,file_size=NULL,manifest_sha256=NULL WHERE id=? AND status IN('FAILED','EXPIRED') AND lease_token=?",id.toString(),epoch)!=1)throw denied();}}}
   if(jdbc.update("UPDATE pbac_export_job SET retention_revision=retention_revision+1,retention_reason=NULL,retention_next_at=NULL WHERE id=?",id.toString())!=1)throw denied();
   mutations.accept(new Mutation(workload,job.scopeType(),job.scopeId(),id,job.leaseToken(),job.inputHash(),releaseEpoch,verb,affected));return affected;
 }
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
