package com.tiny.platform.infrastructure.export.pbac;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import java.nio.file.*;
import org.junit.jupiter.api.*;
import liquibase.integration.spring.SpringLiquibase;
import org.springframework.core.io.DefaultResourceLoader;
import static org.junit.jupiter.api.Assertions.*;
class NativeExport407MySqlRehearsalIT extends OwnedNativeExport407Fixture {
 long grantCount;
 @BeforeEach @Override void prepare()throws Exception{super.prepare();grantCount=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Long.class);}
 @Test void actualFullMasterThenFrozen408And407DeclareCompleteNativeExportWithoutGrants(){
  assertEquals(14,jdbc.queryForObject("SELECT COUNT(*) FROM permission WHERE tenant_id IS NULL AND module_code='native-export'",Integer.class));
  assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM permission WHERE tenant_id=11 AND module_code='native-export'",Integer.class));
  assertEquals(10,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id IS NULL AND name LIKE 'native.export.%'",Integer.class));
  assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id=11 AND name LIKE 'native.export.%'",Integer.class));
  assertEquals(10,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement r JOIN api_endpoint a ON a.id=r.api_endpoint_id WHERE a.tenant_id IS NULL AND a.name LIKE 'native.export.%'",Integer.class));
  assertEquals(grantCount,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Long.class));
  assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='pbac_export_artifact_chunk'",Integer.class));
  assertEquals(14,ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-export"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations().size());
 }

 @Test void installedOperationConfigurationPublishesTheExportTaskOwnerFactWithoutGrantingIt() {
  var registry = new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration(source).get();
  var owner = new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "ownerId");
  for (String point : List.of("platform.export.task.list", "platform.export.task.read",
          "tenant.export.task.list", "tenant.export.task.read")) {
   var operation = registry.requireExecutionPoint(point);
   assertEquals(com.tiny.platform.accesscontrol.domain.pbac.AttributeSchema.Type.TEXT,
       operation.attributeSchema().attributes().get(owner));
   assertEquals(0, jdbc.queryForObject("""
       SELECT COUNT(*) FROM role_permission rp JOIN permission p ON p.id=rp.permission_id
       WHERE p.permission_code=?
       """, Integer.class, operation.action()));
  }
  assertEquals(1, jdbc.queryForObject("""
      SELECT COUNT(*) FROM operation_configuration_migration_receipt
      WHERE migration_id='622-export-task-owner-attribute'
      """, Integer.class));
 }

 com.tiny.platform.identityaccess.application.port.DelegationAuthority delegated;
 NativeExportCapture capture;NativeExportTechnicalOperations technical;
 com.tiny.platform.infrastructure.export.core.NativeExportConfirmation confirmation;
 NativeExportRowAuthority rowAuthority;
 NativeExportMutationAudit mutation;
 NativeExportDocuments documents;
 com.tiny.platform.identityaccess.application.port.DelegationAuthority.CurrentAuthority actualCurrent;
 OwnedCountingExportDataSource meter;
 long configuredRows=256,configuredFile=1048576;
 final java.util.concurrent.atomic.AtomicBoolean mutationDown=new java.util.concurrent.atomic.AtomicBoolean();
 @Override void installMaster() throws Exception {
  if (!"fresh-install".equals(System.getenv("NATIVE_EXPORT_IT_INSTALL"))) {
   super.installMaster();
   return;
  }
  assertNull(System.getenv("PBAC_TEST_PREINITIALIZED_DATABASE"));
  try (var connection = source.getConnection()) {
   var migrationSource = new org.springframework.jdbc.datasource.SingleConnectionDataSource(connection, true);
   var migrationJdbc = new org.springframework.jdbc.core.JdbcTemplate(migrationSource);
   String sqlMode = migrationJdbc.queryForObject("SELECT @@SESSION.sql_mode", String.class);
   String compatible = String.join(",", java.util.Arrays.stream(sqlMode.split(","))
       .filter(mode -> !mode.equals("ONLY_FULL_GROUP_BY")).toList());
   migrationJdbc.update("SET SESSION sql_mode=?", compatible);
   try {
    var migration = new liquibase.integration.spring.SpringLiquibase();
    migration.setDataSource(migrationSource);
    migration.setChangeLog("classpath:db/bootstrap/db.changelog-fresh-install.yaml");
    migration.afterPropertiesSet();
   } finally {
    migrationJdbc.update("SET SESSION sql_mode=?", sqlMode);
   }
  }
 }
 void runtime()throws Exception{
  documents=new NativeExportDocuments(new tools.jackson.databind.ObjectMapper());
  jdbc.execute("CREATE TABLE owned_export_audit(id BIGINT PRIMARY KEY AUTO_INCREMENT,kind VARCHAR(64),detail MEDIUMTEXT)");
  String secret="owned-export-workload-secret-32-bytes";String checksum=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
  jdbc.update("INSERT INTO pbac_workload_principal(principal_id,credential_digest,enabled,revision,expires_at) VALUES('export-worker',?,TRUE,1,'2099-01-01')",checksum);
  var workloadGrants=new java.util.ArrayList<com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcWorkloadSourceStore.Grant>();
  for(var operation:ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-export"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()){
   boolean platform=operation.action().startsWith("platform:");if(!platform&&jdbc.queryForObject("SELECT COUNT(*) FROM permission WHERE permission_code=? AND tenant_id=11",Integer.class,operation.action())==0)jdbc.update("INSERT INTO permission(tenant_id,permission_code,permission_name,module_code,action_code,permission_type,enabled,built_in_flag,created_at,updated_at) VALUES(11,?,'Owned native export','native-export',?,'BUTTON',TRUE,FALSE,NOW(),NOW())",operation.action(),operation.action());long permission=jdbc.queryForObject("SELECT id FROM permission WHERE permission_code=? AND normalized_tenant_id=?",Long.class,operation.action(),platform?0:11);long role=platform?900002:900001;
   jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(?,?,?)",role,permission,platform?null:11L);
   long rp=jdbc.queryForObject("SELECT id FROM role_permission WHERE role_id=? AND permission_id=?",Long.class,role,permission);
   jdbc.update("INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) VALUES(?,'{\"kind\":\"constant\",\"value\":true}',1)",rp);
   workloadGrants.add(new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcWorkloadSourceStore.Grant(workloadGrants.size(),platform?"PLATFORM":"TENANT",platform?null:11L,operation.action(),operation.resourceType(),"{\"kind\":\"constant\",\"value\":true}"));
  }
  for(var operation:ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-export-technical"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()){boolean platform=operation.action().startsWith("platform:");workloadGrants.add(new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcWorkloadSourceStore.Grant(workloadGrants.size(),platform?"PLATFORM":"TENANT",platform?null:11L,operation.action(),operation.resourceType(),"{\"kind\":\"constant\",\"value\":true}"));}
  com.tiny.platform.boot.pbac.WorkloadSourceFixture.install(jdbc,"export-worker",checksum,workloadGrants,clock.instant().minusSeconds(60),clock.instant().plusSeconds(3600));
  var operations=new java.util.ArrayList<com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry.Operation>();operations.addAll(ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-identity"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations());operations.addAll(ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-export"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations());operations.addAll(ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-export-technical"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations());var registry=new com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry(operations);policies=new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore(source,registry,java.util.Set.of());publishExport(false);
  java.util.function.Consumer<java.util.List<com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuditRecord>> decision=records->{assertTrue(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());String payload=documents.mapper().writeValueAsString(records);if(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>4*1024*1024)throw new org.springframework.security.access.AccessDeniedException("Actual delegation audit budget exceeded");jdbc.update("INSERT INTO owned_export_audit(kind,detail) VALUES('DECISION',?)",payload);};
  var current=new com.tiny.platform.core.oauth.security.pbac.JdbcDelegationCurrentAuthority(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(source,java.time.ZoneOffset.UTC),security,policies,registry,java.util.List.of(new NativeExportDelegationResolver(source,java.time.ZoneOffset.UTC,documents,clock,com.tiny.platform.testsupport.OperationConfigurationFixture.load())),new com.tiny.platform.core.oauth.security.pbac.WorkloadCredentialAuthenticator(java.util.Map.of("export-worker",secret)),documents.mapper(),clock,java.time.ZoneOffset.UTC,decision);
  actualCurrent=current;delegated=new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcDelegationAuthority(source,current,clock,java.time.ZoneOffset.UTC);
  rowAuthority=new NativeExportRowAuthority(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,java.time.ZoneOffset.UTC,delegated,policies,registry,clock,decision);
  mutation=(actor,scope,id,job,event,detail)->{assertTrue(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());if(mutationDown.get())throw new IllegalStateException("owned-native-audit-down");jdbc.update("INSERT INTO owned_export_audit(kind,detail) VALUES(?,?)",event,detail);};
  technical=new NativeExportTechnicalOperations(source,new org.springframework.jdbc.datasource.DataSourceTransactionManager(source),new com.tiny.platform.core.oauth.security.pbac.WorkloadCredentialAuthenticator(java.util.Map.of("export-worker",secret)),policies,registry,clock,java.time.ZoneOffset.UTC,decision,value->{if(mutationDown.get())throw new IllegalStateException("owned-native-technical-audit-down");jdbc.update("INSERT INTO owned_export_audit(kind,detail) VALUES(CONCAT('TECHNICAL_',?),?)",value.event(),documents.mapper().writeValueAsString(value));});
  capture=new NativeExportCapture(source,new org.springframework.jdbc.datasource.DataSourceTransactionManager(source),documents,rowAuthority,delegated,mutation,clock,java.time.ZoneOffset.UTC,java.util.Set.of(),2,1,8,4,1073741824L,configuredFile,configuredRows,com.tiny.platform.testsupport.OperationConfigurationFixture.load());
  var previewAuthority=new NativeExportRequestAuthority(source,new org.springframework.jdbc.datasource.DataSourceTransactionManager(source),policies,registry,documents,clock,java.time.ZoneOffset.UTC,decision);confirmation=new JdbcNativeExportConfirmation(previewAuthority,new JdbcNativeExportPreparations(source,documents,previewAuthority,clock,java.time.ZoneOffset.UTC),capture,documents);
 }
 void publishExport(boolean denyField){
  var list=new java.util.ArrayList<com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Policy>();
  var all=new java.util.ArrayList<>(ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-export"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations());all.addAll(ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-export-technical"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations());for(var op:all){
   boolean platform=op.action().startsWith("platform:");var scope=new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Scope(platform?com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM:com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.TENANT,platform?"platform":"11");
   list.add(new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Policy("owned-export-"+op.action().replace(':','-'),scope,op.action(),op.resourceType(),denyField&&op.action().equals("tenant:export:field")?com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Effect.DENY:com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Effect.ALLOW,op.resourceType().equals(("native-export-technical"))?new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Text("workload:export-worker")):new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Constant(true),java.util.Set.of()));
  }
  long epoch=jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1",Long.class);policies.bootstrapIsolatedValidation(epoch,new com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease(epoch+1,list,java.util.List.of()),"owned-native-export");
 }
 com.tiny.platform.infrastructure.export.core.NativeExportCommands.Submit command(){return new com.tiny.platform.infrastructure.export.core.NativeExportCommands.Submit(java.util.UUID.randomUUID(),new com.tiny.platform.infrastructure.export.core.NativeExportRequest("owned",16,java.util.List.of(new com.tiny.platform.infrastructure.export.core.NativeExportRequest.Sheet("users","user",java.util.Map.of(),java.util.List.of(new com.tiny.platform.infrastructure.export.core.NativeExportRequest.Column("Name","username",java.util.List.of(),java.util.Map.of())),null,java.util.Map.of()))),com.tiny.platform.infrastructure.export.core.NativeExportCommands.Mode.ASYNC);}
 @Test void actualDoc3SubmissionPersistsOriginalProofAndStableReplay()throws Exception{runtime();var c=command();var result=capture.submit(c);assertEquals(result.jobId(),capture.submit(c).jobId());assertEquals("PENDING",result.status());assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_job",Integer.class));String proof=jdbc.queryForObject("SELECT d.source_proof FROM pbac_export_job j JOIN pbac_delegation d ON d.id=j.delegation_id WHERE j.id=?",String.class,result.jobId().toString());assertEquals(3,((Number)documents.object(proof).get("schemaVersion")).intValue());assertTrue(documents.object(proof).containsKey("originalFactors"));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM owned_export_audit WHERE kind='SUBMITTED'",Integer.class));}
 @Test void actualCurrentFieldDenialRollsBackEveryPreparedObject()throws Exception{runtime();publishExport(true);assertThrows(com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected.class,()->capture.submit(command()));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_job",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_delegation",Integer.class));}
 @Test void revokedOriginalAssignmentCannotReplayWithReplacementGrant()throws Exception{runtime();var c=command();capture.submit(c);jdbc.update("DELETE FROM role_assignment WHERE principal_type='USER' AND principal_id=7 AND role_id=900001");jdbc.update("INSERT INTO role_assignment(principal_type,principal_id,role_id,tenant_id,scope_type,scope_id,status,start_time,end_time,granted_at,updated_at) VALUES('USER',7,900001,11,'TENANT',11,'ACTIVE','2000-01-01','2099-01-01',NOW(),NOW())");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->capture.submit(c));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_job",Integer.class));}
 @Test void mandatoryMutationAuditFailureRollsBackJobManifestProjectionAndDelegation()throws Exception{runtime();mutationDown.set(true);assertThrows(IllegalStateException.class,()->capture.submit(command()));for(String table:java.util.List.of("pbac_export_job","pbac_export_sheet","pbac_delegation","owned_export_audit"))assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM "+table,Integer.class),table);}
 @Test void actualWorkloadWithdrawalRejectsClaimWithoutChangingPendingJob()throws Exception{
  runtime();var result=capture.submit(command());com.tiny.platform.boot.pbac.WorkloadSourceFixture.revokeCurrent(jdbc,"export-worker",clock.instant());
  var tx=ownedTx();var jobs=new JdbcNativeExportJobs(source,java.time.ZoneOffset.UTC,clock);var proofs=new NativeExportProofs(documents,com.tiny.platform.testsupport.OperationConfigurationFixture.load());
  assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tx.executeWithoutResult(status->{var job=jobs.lock(result.jobId()).orElseThrow();delegated.revalidate(job.delegationId(),proofs.job(job),NativeExportRowAuthority.WORKLOAD,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.CLAIM);jobs.claim(job,java.util.UUID.randomUUID(),java.time.Duration.ofSeconds(90));}));
  assertEquals("PENDING",jdbc.queryForObject("SELECT status FROM pbac_export_job WHERE id=?",String.class,result.jobId().toString()));assertEquals(0,jdbc.queryForObject("SELECT lease_token FROM pbac_export_job WHERE id=?",Long.class,result.jobId().toString()));
 }
 @Test void expiredRunningEpochCannotReclaimOrDeleteResidualOutputWithoutIndependentTechnicalAuthority()throws Exception{runtime();var result=capture.submit(command());var tx=ownedTx();var jobs=new JdbcNativeExportJobs(source,java.time.ZoneOffset.UTC,clock);java.util.UUID owner=java.util.UUID.randomUUID();var claimed=tx.execute(status->jobs.claim(jobs.lock(result.jobId()).orElseThrow(),owner,java.time.Duration.ofSeconds(30)));jdbc.update("UPDATE pbac_export_job SET lease_until=? WHERE id=?",java.time.LocalDateTime.ofInstant(clock.instant().minusSeconds(1),java.time.ZoneOffset.UTC),result.jobId().toString());assertThrows(IllegalStateException.class,()->tx.execute(status->jobs.claim(jobs.lock(result.jobId()).orElseThrow(),java.util.UUID.randomUUID(),java.time.Duration.ofSeconds(30))));technical.failExpiredLease(result.jobId(),owner,claimed.leaseToken());assertEquals("FAILED",jdbc.queryForObject("SELECT status FROM pbac_export_job WHERE id=?",String.class,result.jobId().toString()));assertThrows(IllegalStateException.class,()->tx.execute(status->jobs.claim(jobs.lock(result.jobId()).orElseThrow(),owner,java.time.Duration.ofSeconds(30))));assertEquals(claimed.authorityUntil(),tx.execute(status->jobs.lock(result.jobId()).orElseThrow().authorityUntil()));}
 org.springframework.transaction.support.TransactionTemplate ownedTx(){var tx=new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(source));tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);return tx;}

 @Test void capturedManifestRevalidatesActualRowsAndRejectsLaterRowRevision()throws Exception{
  runtime();var c=command();var result=capture.submit(c);var tx=ownedTx();var zone=java.time.ZoneOffset.UTC;var jobs=new JdbcNativeExportJobs(source,zone,clock);var manifests=new JdbcNativeExportManifest(source,documents.mapper(),zone,clock);var rows=new JdbcNativeExportRows(source,clock,zone);var marks=new JdbcNativeExportWatermarks(source);var verifier=new NativeExportManifestVerifier(manifests,rows,rowAuthority,marks,policies,documents,mutation);var proofs=new NativeExportProofs(documents,com.tiny.platform.testsupport.OperationConfigurationFixture.load());var dataset=new NativeExportDatasetCatalog().require("user",false);var sheet=c.request().sheets().getFirst();
  long count=tx.execute(status->{var job=jobs.claim(jobs.lock(result.jobId()).orElseThrow(),java.util.UUID.randomUUID(),java.time.Duration.ofMinutes(1));var range=verifier.originalRanges(job).getFirst();return rowAuthority.execute(job.delegationId(),proofs.job(job),com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.CHECKPOINT,dataset,range,ctx->{var actual=rowAuthority.verifyRows(ctx,rows.page(dataset,sheet,11L,ctx.plan(),null,16,0));assertFalse(actual.isEmpty());manifests.append(job.id(),0,"user",0,actual);manifests.complete(job.id(),0,actual.size());return (long)actual.size();});});
  tx.executeWithoutResult(status->{var job=jobs.lock(result.jobId()).orElseThrow();var verified=verifier.verify(job,new NativeExportManifestVerifier.Proof(job.delegationId(),proofs.job(job),verifier.originalRanges(job)),com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.FINAL_COMMIT);assertEquals(count,verified.rows());assertEquals(verifier.receipt(job).sha256(),verified.manifest());var range=verifier.originalRanges(job).getFirst();long allowed=rowAuthority.execute(job.delegationId(),proofs.job(job),com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.FINAL_COMMIT,dataset,range,ctx->rows.authorizedUnchangedManifestRows(dataset,sheet,11L,ctx.plan(),job.id(),0));assertEquals(count,allowed);});
  assertThrows(org.springframework.dao.DataAccessException.class,()->jdbc.update("UPDATE pbac_export_manifest SET row_valid_until=? WHERE job_id=? AND row_id=8",java.time.LocalDateTime.ofInstant(clock.instant().minusSeconds(1),zone),result.jobId().toString()));
  assertThrows(org.springframework.dao.DataAccessException.class,()->jdbc.update("DELETE FROM pbac_export_manifest WHERE job_id=?",result.jobId().toString()));
  assertThrows(org.springframework.dao.DataAccessException.class,()->jdbc.update("UPDATE pbac_export_sheet SET complete=FALSE WHERE job_id=?",result.jobId().toString()));
  jdbc.update("UPDATE user SET username='owned-target-revised' WHERE id=8");
  tx.executeWithoutResult(status->{var job=jobs.lock(result.jobId()).orElseThrow();long allowed=rowAuthority.execute(job.delegationId(),proofs.job(job),com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.FINAL_COMMIT,dataset,verifier.originalRanges(job).getFirst(),ctx->rows.authorizedUnchangedManifestRows(dataset,sheet,11L,ctx.plan(),job.id(),0));assertEquals(count-1,allowed);});
  assertThrows(IllegalStateException.class,()->tx.executeWithoutResult(status->{var job=jobs.lock(result.jobId()).orElseThrow();verifier.verify(job,new NativeExportManifestVerifier.Proof(job.delegationId(),proofs.job(job),verifier.originalRanges(job)),com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.FINAL_COMMIT);}));
 }

 @Test void onePassFactsComeOnlyFromLockedOriginalAndStillRejectSubsequentRevocation()throws Exception{
  runtime();var result=capture.submit(command());var adapter=new CountingNativeDelegationAdapter(actualCurrent);var store=new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcDelegationAuthority(source,adapter,clock,java.time.ZoneOffset.UTC);var jobs=new JdbcNativeExportJobs(source,java.time.ZoneOffset.UTC,clock);var proofs=new NativeExportProofs(documents,com.tiny.platform.testsupport.OperationConfigurationFixture.load());var tx=ownedTx();
  var originalStamp=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();
  tx.executeWithoutResult(status->{var job=jobs.lock(result.jobId()).orElseThrow();var verified=store.revalidateAndReadFacts(job.delegationId(),proofs.job(job),"export-worker",com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.CLAIM);assertEquals(job.delegationId(),verified.delegation().id());assertEquals(originalStamp.originalFactors(),verified.facts().originalFactors());assertEquals(7,verified.facts().subjectId());assertEquals("TENANT",verified.facts().scopeType());assertEquals(11L,verified.facts().scopeId());});
  assertEquals(1,adapter.reads);assertEquals(0,adapter.validates);
  jdbc.update("DELETE FROM role_assignment WHERE principal_type='USER' AND principal_id=7 AND role_id=900001");
  assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tx.executeWithoutResult(status->{var job=jobs.lock(result.jobId()).orElseThrow();store.revalidateAndReadFacts(job.delegationId(),proofs.job(job),"export-worker",com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.CHECKPOINT);}));assertEquals(2,adapter.reads);assertEquals(0,adapter.validates);
 }
 @Test void boundedManifestWindowAccepts255And256ButRejects257Atomically()throws Exception{
  runtime();var jobs=new JdbcNativeExportJobs(source,java.time.ZoneOffset.UTC,clock);
  for(int size:java.util.List.of(255,256,257)){var result=capture.submit(command());var physicalOwner=java.util.UUID.randomUUID();Runnable append=()->ownedTx().executeWithoutResult(status->{var job=jobs.claim(jobs.lock(result.jobId()).orElseThrow(),physicalOwner,java.time.Duration.ofSeconds(90));
   for(int n=0;n<size;n++)jdbc.update("INSERT INTO pbac_export_manifest(job_id,sheet_no,position_no,row_id,row_revision,row_digest) VALUES(?,0,?,?,1,?)",job.id().toString(),n,7+n,"a".repeat(64));
   jdbc.update("UPDATE pbac_export_sheet SET rows_written=?,last_row_id=? WHERE job_id=? AND sheet_no=0",size,6+size,job.id().toString());});
   if(size==257){assertThrows(org.springframework.dao.DataAccessException.class,append::run);assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_manifest WHERE job_id=?",Integer.class,result.jobId().toString()));assertEquals("PENDING",jdbc.queryForObject("SELECT status FROM pbac_export_job WHERE id=?",String.class,result.jobId().toString()));}
   else{append.run();assertEquals(size,jdbc.queryForObject("SELECT rows_written FROM pbac_export_sheet WHERE job_id=? AND sheet_no=0",Integer.class,result.jobId().toString()));technical.fail(result.jobId(),physicalOwner,1);}
  }
 }
 @Test void boundedManifestProgressRejectsGapsOrphansDuplicatesOutsideWindowAndImmutablePrefix()throws Exception{
  runtime();var result=capture.submit(command());var jobs=new JdbcNativeExportJobs(source,java.time.ZoneOffset.UTC,clock);
  for(String attack:java.util.List.of("GAP","ORPHAN","DUPLICATE","OUTSIDE","TOO_WIDE","MUTATE_PREFIX","DELETE_PREFIX")){
   assertThrows(org.springframework.dao.DataAccessException.class,()->ownedTx().executeWithoutResult(status->{var job=jobs.claim(jobs.lock(result.jobId()).orElseThrow(),java.util.UUID.randomUUID(),java.time.Duration.ofSeconds(90));
    long position=attack.equals("GAP")?1:attack.equals("OUTSIDE")?256:0;
    jdbc.update("INSERT INTO pbac_export_manifest(job_id,sheet_no,position_no,row_id,row_revision,row_digest) VALUES(?,0,?,7,1,?)",job.id().toString(),position,"a".repeat(64));
    if(attack.equals("ORPHAN"))jdbc.update("INSERT INTO pbac_export_manifest(job_id,sheet_no,position_no,row_id,row_revision,row_digest) VALUES(?,0,255,8,1,?)",job.id().toString(),"b".repeat(64));
    if(attack.equals("DUPLICATE"))jdbc.update("INSERT INTO pbac_export_manifest(job_id,sheet_no,position_no,row_id,row_revision,row_digest) VALUES(?,0,0,8,1,?)",job.id().toString(),"b".repeat(64));
    jdbc.update("UPDATE pbac_export_sheet SET rows_written=?,last_row_id=7 WHERE job_id=? AND sheet_no=0",attack.equals("TOO_WIDE")?257:1,job.id().toString());
    if(attack.equals("MUTATE_PREFIX"))jdbc.update("UPDATE pbac_export_manifest SET row_digest=? WHERE job_id=?","c".repeat(64),job.id().toString());
    if(attack.equals("DELETE_PREFIX"))jdbc.update("DELETE FROM pbac_export_manifest WHERE job_id=?",job.id().toString());
   }),attack);
   assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_manifest WHERE job_id=?",Integer.class,result.jobId().toString()));assertEquals("PENDING",jdbc.queryForObject("SELECT status FROM pbac_export_job WHERE id=?",String.class,result.jobId().toString()));
  }
 }
 @Test void originalRowContextCannotBeReusedInAnotherTransaction()throws Exception{
  runtime();var command=command();var result=capture.submit(command);var jobs=new JdbcNativeExportJobs(source,java.time.ZoneOffset.UTC,clock);var proofs=new NativeExportProofs(documents,com.tiny.platform.testsupport.OperationConfigurationFixture.load());var dataset=new NativeExportDatasetCatalog().require("user",false);
  var escaped=ownedTx().execute(status->{var job=jobs.claim(jobs.lock(result.jobId()).orElseThrow(),java.util.UUID.randomUUID(),java.time.Duration.ofSeconds(90));return rowAuthority.execute(job.delegationId(),proofs.job(job),com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.CHECKPOINT,dataset,range(job),ctx->ctx);});
  assertThrows(org.springframework.security.access.AccessDeniedException.class,()->ownedTx().executeWithoutResult(status->rowAuthority.verifyRows(escaped,java.util.List.of())));
 }
 @Test void newWiderRowGrantCannotBroadenOriginalCapturedRange()throws Exception{
  runtime();String action=rowAuthority.rowAction(false,"user");long permission=jdbc.queryForObject("SELECT id FROM permission WHERE tenant_id=11 AND permission_code=?",Long.class,action);long relation=jdbc.queryForObject("SELECT id FROM role_permission WHERE role_id=900001 AND permission_id=?",Long.class,permission);
  byte[] narrow=new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec().encodeCondition(new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Equal(((new PolicyModel.Attribute((PolicyModel.Namespace.RESOURCE),(("id"))))),new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Text("7")));
  jdbc.update("UPDATE pbac_grant_condition SET condition_document=?,revision=revision+1 WHERE role_permission_id=?",new String(narrow,java.nio.charset.StandardCharsets.UTF_8),relation);
  var command=command();var result=capture.submit(command);
  jdbc.update("INSERT INTO role(id,role_level,tenant_id,code,name,enabled,builtin,risk_level,approval_mode,created_at) VALUES(900003,'TENANT',11,'OWNED_EXPORT_WIDER','Owned wider export',TRUE,FALSE,'NORMAL','NONE',NOW())");
  jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(900003,?,11)",permission);long wide=jdbc.queryForObject("SELECT id FROM role_permission WHERE role_id=900003 AND permission_id=?",Long.class,permission);
  jdbc.update("INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) VALUES(?,'{\"kind\":\"constant\",\"value\":true}',1)",wide);
  jdbc.update("INSERT INTO role_assignment(principal_type,principal_id,role_id,tenant_id,scope_type,scope_id,status,start_time,end_time,granted_at,updated_at) VALUES('USER',7,900003,11,'TENANT',11,'ACTIVE','2000-01-01','2099-01-01',NOW(),NOW())");
  var jobs=new JdbcNativeExportJobs(source,java.time.ZoneOffset.UTC,clock);var proofs=new NativeExportProofs(documents,com.tiny.platform.testsupport.OperationConfigurationFixture.load());var dataset=new NativeExportDatasetCatalog().require("user",false);var rows=new JdbcNativeExportRows(source,clock,java.time.ZoneOffset.UTC);
  ownedTx().executeWithoutResult(status->{var job=jobs.claim(jobs.lock(result.jobId()).orElseThrow(),java.util.UUID.randomUUID(),java.time.Duration.ofSeconds(90));rowAuthority.execute(job.delegationId(),proofs.job(job),com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.CHECKPOINT,dataset,range(job),ctx->{var actual=rowAuthority.verifyRows(ctx,rows.page(dataset,command.request().sheets().getFirst(),11L,ctx.plan(),null,16,0));assertEquals(java.util.List.of(7L),actual.stream().map(JdbcNativeExportRows.Row::id).toList());return true;});});
 }
 @Test void submissionKeepsWorkerRowRestrictionWhenUserRangeIsWider() throws Exception {
  runtime();
  String workload = "export-worker";
  String action = rowAuthority.rowAction(false, "user");
  String prior = jdbc.queryForObject("SELECT current_source_id FROM pbac_workload_source_head WHERE principal_id=?", String.class, workload);
  String credential = jdbc.queryForObject("SELECT credential_digest FROM pbac_workload_source WHERE source_id=?", String.class, prior);
  var serviceGrants = jdbc.query("SELECT ordinal,scope_type,scope_id,action,resource_type,condition_document FROM pbac_workload_source_grant WHERE source_id=? ORDER BY ordinal",
      (rs, n) -> {
       String condition = action.equals(rs.getString("action"))
           ? "{\"kind\":\"equal\",\"attribute\":{\"namespace\":\"RESOURCE\",\"name\":\"id\"},\"expected\":{\"kind\":\"text\",\"value\":\"7\"}}"
           : rs.getString("condition_document");
       return new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcWorkloadSourceStore.Grant(n,
           rs.getString("scope_type"), (Long) rs.getObject("scope_id"), rs.getString("action"), rs.getString("resource_type"), condition);
      }, prior);
  com.tiny.platform.boot.pbac.WorkloadSourceFixture.revoke(jdbc, prior, clock.instant());
  com.tiny.platform.boot.pbac.WorkloadSourceFixture.install(jdbc, workload, credential, serviceGrants, clock.instant().minusSeconds(60), clock.instant().plusSeconds(3600));

  var command = command();
  var submitted = capture.submit(command);
  var jobs = new JdbcNativeExportJobs(source, java.time.ZoneOffset.UTC, clock);
  var claims = new NativeExportProofs(documents, com.tiny.platform.testsupport.OperationConfigurationFixture.load());
  var dataset = new NativeExportDatasetCatalog().require("user", false);
  var rows = new JdbcNativeExportRows(source, clock, java.time.ZoneOffset.UTC);
  ownedTx().executeWithoutResult(status -> {
   var job = jobs.claim(jobs.lock(submitted.jobId()).orElseThrow(), java.util.UUID.randomUUID(), java.time.Duration.ofSeconds(90));
   rowAuthority.execute(job.delegationId(), claims.job(job), com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.CHECKPOINT,
       dataset, range(job), context -> {
        var selected = rows.page(dataset, command.request().sheets().getFirst(), 11L, context.plan(), null, 16, 0);
        assertEquals(java.util.List.of(7L), rowAuthority.verifyRows(context, selected).stream().map(JdbcNativeExportRows.Row::id).toList());
        return true;
       });
  });
 }
 @Test void revokedRowOriginalCannotExecuteWithSameRoleRecreated()throws Exception{
  runtime();var result=capture.submit(command());jdbc.update("DELETE FROM role_assignment WHERE principal_type='USER' AND principal_id=7 AND role_id=900001");jdbc.update("INSERT INTO role_assignment(principal_type,principal_id,role_id,tenant_id,scope_type,scope_id,status,start_time,end_time,granted_at,updated_at) VALUES('USER',7,900001,11,'TENANT',11,'ACTIVE','2000-01-01','2099-01-01',NOW(),NOW())");var jobs=new JdbcNativeExportJobs(source,java.time.ZoneOffset.UTC,clock);var proofs=new NativeExportProofs(documents,com.tiny.platform.testsupport.OperationConfigurationFixture.load());var dataset=new NativeExportDatasetCatalog().require("user",false);
  assertThrows(org.springframework.security.access.AccessDeniedException.class,()->ownedTx().executeWithoutResult(status->{var job=jobs.claim(jobs.lock(result.jobId()).orElseThrow(),java.util.UUID.randomUUID(),java.time.Duration.ofSeconds(90));rowAuthority.execute(job.delegationId(),proofs.job(job),com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.CHECKPOINT,dataset,range(job),ctx->true);}));assertEquals("PENDING",jdbc.queryForObject("SELECT status FROM pbac_export_job WHERE id=?",String.class,result.jobId().toString()));
 }
 private com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Condition range(JdbcNativeExportJobs.Job job){return new NativeExportManifestVerifier(new JdbcNativeExportManifest(source,documents.mapper(),java.time.ZoneOffset.UTC,clock),new JdbcNativeExportRows(source,clock,java.time.ZoneOffset.UTC),rowAuthority,new JdbcNativeExportWatermarks(source),policies,documents,mutation).originalRanges(job).getFirst();}

 @Test void allUserDatasetDependencyUpdatesAdvanceActualRowEpochAndWatermark()throws Exception{
  runtime();capture.submit(command());
  for(String sql:java.util.List.of("UPDATE user SET user_code=CONCAT(user_code,'x') WHERE id=8","UPDATE user_scope_profile SET display_name=CONCAT(display_name,'x') WHERE user_id=8 AND scope_type='TENANT' AND tenant_id=11","UPDATE tenant_user SET status='SUSPENDED' WHERE user_id=8 AND tenant_id=11")){
   long epoch=jdbc.queryForObject("SELECT revision FROM pbac_export_row_revision WHERE dataset='user' AND scope_key='TENANT:11' AND row_id=8",Long.class);long watermark=jdbc.queryForObject("SELECT revision FROM pbac_export_dataset_watermark WHERE dataset='user' AND scope_key='TENANT:11'",Long.class);assertEquals(1,jdbc.update(sql));assertTrue(jdbc.queryForObject("SELECT revision FROM pbac_export_row_revision WHERE dataset='user' AND scope_key='TENANT:11' AND row_id=8",Long.class)>epoch);assertTrue(jdbc.queryForObject("SELECT revision FROM pbac_export_dataset_watermark WHERE dataset='user' AND scope_key='TENANT:11'",Long.class)>watermark);
  }
 }
 @Test void userInsertDeleteAndCrossScopeDependenciesAdvanceActualWatermarks()throws Exception{
  jdbc.update("INSERT INTO tenant(id,code,name,enabled,lifecycle_status,max_users) VALUES(22,'owned_export_other','Other export',TRUE,'ACTIVE',10)");
  user(900,"owned_epoch_row");assertEquals(Boolean.TRUE,jdbc.queryForObject("SELECT present FROM pbac_export_row_revision WHERE dataset='user' AND scope_key='PLATFORM' AND row_id=900",Boolean.class));
  jdbc.update("INSERT INTO tenant_user(tenant_id,user_id,status,joined_at,is_default) VALUES(11,900,'ACTIVE','2000-01-01',FALSE)");
  jdbc.update("INSERT INTO user_scope_profile(user_id,scope_type,tenant_id,display_name,revision) VALUES(900,'TENANT',11,'Owned epoch',1)");
  long old=jdbc.queryForObject("SELECT revision FROM pbac_export_dataset_watermark WHERE dataset='user' AND scope_key='TENANT:11'",Long.class);
  jdbc.update("UPDATE tenant_user SET tenant_id=22 WHERE user_id=900 AND tenant_id=11");
  jdbc.update("UPDATE user_scope_profile SET tenant_id=22 WHERE user_id=900 AND scope_type='TENANT' AND tenant_id=11");
  assertTrue(jdbc.queryForObject("SELECT revision FROM pbac_export_dataset_watermark WHERE dataset='user' AND scope_key='TENANT:11'",Long.class)>old);
  assertEquals(Boolean.FALSE,jdbc.queryForObject("SELECT present FROM pbac_export_row_revision WHERE dataset='user' AND scope_key='TENANT:11' AND row_id=900",Boolean.class));
  long beforeDelete=jdbc.queryForObject("SELECT revision FROM pbac_export_row_revision WHERE dataset='user' AND scope_key='TENANT:22' AND row_id=900",Long.class);
  jdbc.update("DELETE FROM user_scope_profile WHERE user_id=900 AND scope_type='TENANT' AND tenant_id=22");
  assertTrue(jdbc.queryForObject("SELECT revision FROM pbac_export_row_revision WHERE dataset='user' AND scope_key='TENANT:22' AND row_id=900",Long.class)>beforeDelete);
  jdbc.update("DELETE FROM tenant_user WHERE user_id=900 AND tenant_id=22");
  jdbc.update("DELETE FROM user WHERE id=900");
  assertEquals(Boolean.FALSE,jdbc.queryForObject("SELECT present FROM pbac_export_row_revision WHERE dataset='user' AND scope_key='PLATFORM' AND row_id=900",Boolean.class));
  assertEquals(Boolean.FALSE,jdbc.queryForObject("SELECT present FROM pbac_export_row_revision WHERE dataset='user' AND scope_key='TENANT:22' AND row_id=900",Boolean.class));
 }
 @Test void usageCasUpdateAndDeleteAdvanceEpochsButCrossScopeMutationIsRejected()throws Exception{
  jdbc.update("INSERT INTO tenant(id,code,name,enabled,lifecycle_status,max_users) VALUES(22,'owned_export_usage_other','Other usage',TRUE,'ACTIVE',10)");
  jdbc.update("INSERT INTO demo_export_usage(id,tenant_id,usage_date,product_code,product_name,usage_qty,unit,unit_price,amount) VALUES(990,11,'2026-01-01','owned_usage','Owned usage',1,'req',1,1)");
  long original=jdbc.queryForObject("SELECT revision FROM pbac_export_row_revision WHERE dataset='demo_export_usage' AND scope_key='TENANT:11' AND row_id=990",Long.class);
  assertThrows(org.springframework.dao.DataAccessException.class,()->jdbc.update("UPDATE demo_export_usage SET amount=2 WHERE id=990"));
  assertEquals(1,jdbc.update("UPDATE demo_export_usage SET metadata=JSON_OBJECT('owned',TRUE),amount=2,pbac_revision=pbac_revision+1 WHERE id=990 AND pbac_revision=1"));
  long updated=jdbc.queryForObject("SELECT revision FROM pbac_export_row_revision WHERE dataset='demo_export_usage' AND scope_key='TENANT:11' AND row_id=990",Long.class);assertTrue(updated>original);
  var marks=jdbc.queryForList("SELECT scope_key,revision FROM pbac_export_dataset_watermark WHERE dataset='demo_export_usage' ORDER BY scope_key");
  assertThrows(org.springframework.dao.DataAccessException.class,()->jdbc.update("UPDATE demo_export_usage SET tenant_id=22,pbac_revision=pbac_revision+1 WHERE id=990 AND pbac_revision=2"));
  assertEquals(marks,jdbc.queryForList("SELECT scope_key,revision FROM pbac_export_dataset_watermark WHERE dataset='demo_export_usage' ORDER BY scope_key"));assertEquals(11,jdbc.queryForObject("SELECT tenant_id FROM demo_export_usage WHERE id=990",Integer.class));assertEquals(updated,jdbc.queryForObject("SELECT revision FROM pbac_export_row_revision WHERE dataset='demo_export_usage' AND scope_key='TENANT:11' AND row_id=990",Long.class));
  jdbc.update("DELETE FROM demo_export_usage WHERE id=990");
  for(String scope:java.util.List.of("PLATFORM","TENANT:11"))assertEquals(Boolean.FALSE,jdbc.queryForObject("SELECT present FROM pbac_export_row_revision WHERE dataset='demo_export_usage' AND scope_key=? AND row_id=990",Boolean.class,scope));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_row_revision WHERE dataset='demo_export_usage' AND scope_key='TENANT:22' AND row_id=990",Integer.class));
 }

 @Test void retainedStorageCountsStagingSealedAndExpiredUntilActualChunkDeletion()throws Exception{
  jdbc.update("INSERT INTO tenant(id,code,name,enabled,lifecycle_status,max_users) VALUES(22,'owned_export_storage_other','Other storage',TRUE,'ACTIVE',10)");
  runtime();var result=capture.submit(command());var contributor=new NativeExportStorageUsageContributor(source,8);var tx=ownedTx();
  assertEquals(0L,tx.<Long>execute(status->contributor.retainedBytes(11)));
  var artifact=java.util.UUID.randomUUID();jdbc.update("INSERT INTO pbac_export_artifact(id,job_id,lease_token,state,expected_sha256,expected_size,chunk_count,stored_bytes,expires_at) VALUES(?,?,1,'STAGING',?,3,1,3,?)",artifact.toString(),result.jobId().toString(),"a".repeat(64),java.time.LocalDateTime.ofInstant(clock.instant().minusSeconds(1),java.time.ZoneOffset.UTC));
  jdbc.update("INSERT INTO pbac_export_artifact_chunk(artifact_id,sequence_no,sha256,payload) VALUES(?,0,?,?)",artifact.toString(),"b".repeat(64),new byte[]{1,2,3});
  assertEquals(3L,tx.<Long>execute(status->contributor.retainedBytes(11)));assertEquals(0L,tx.<Long>execute(status->contributor.retainedBytes(22)));
  jdbc.update("UPDATE pbac_export_artifact SET state='SEALED' WHERE id=?",artifact.toString());assertEquals(3L,tx.<Long>execute(status->contributor.retainedBytes(11)));
  jdbc.update("UPDATE pbac_export_job SET status='FAILED' WHERE id=?",result.jobId().toString());assertEquals(3L,tx.<Long>execute(status->contributor.retainedBytes(11)));
  jdbc.update("DELETE FROM pbac_export_artifact WHERE id=?",artifact.toString());assertEquals(0L,tx.<Long>execute(status->contributor.retainedBytes(11)));
  assertThrows(IllegalStateException.class,()->contributor.retainedBytes(11));
 }
 @Test void retainedStorageUsesCurrentLockedReadAfterOldRepeatableReadViewAndTenantWait()throws Exception{
  runtime();var result=capture.submit(command());var contributor=new NativeExportStorageUsageContributor(source,8);var locked=new java.util.concurrent.CountDownLatch(1);var reading=new java.util.concurrent.CountDownLatch(1);var pool=java.util.concurrent.Executors.newSingleThreadExecutor();
  try{ownedTx().executeWithoutResult(status->{
    assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_artifact_chunk",Integer.class));
    var child=pool.submit(()->ownedTx().executeWithoutResult(other->{
      jdbc.queryForObject("SELECT id FROM tenant WHERE id=11 FOR UPDATE",Long.class);
      var artifact=java.util.UUID.randomUUID();jdbc.update("INSERT INTO pbac_export_artifact(id,job_id,lease_token,state,expected_sha256,expected_size,chunk_count,stored_bytes,expires_at) VALUES(?,?,1,'STAGING',?,3,1,3,?)",artifact.toString(),result.jobId().toString(),"a".repeat(64),java.time.LocalDateTime.ofInstant(clock.instant().plusSeconds(300),java.time.ZoneOffset.UTC));jdbc.update("INSERT INTO pbac_export_artifact_chunk(artifact_id,sequence_no,sha256,payload) VALUES(?,0,?,?)",artifact.toString(),"b".repeat(64),new byte[]{1,2,3});locked.countDown();
      try{if(!reading.await(5,java.util.concurrent.TimeUnit.SECONDS))throw new AssertionError("Parent never entered current quota read");Thread.sleep(150);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IllegalStateException(interrupted);}
    }));
    try{assertTrue(locked.await(5,java.util.concurrent.TimeUnit.SECONDS));reading.countDown();assertEquals(3,contributor.retainedBytes(11));child.get(5,java.util.concurrent.TimeUnit.SECONDS);}catch(Exception failure){throw new IllegalStateException(failure);}
    assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_artifact_chunk",Integer.class));
  });}finally{pool.shutdownNow();}
 }
 @Test void maximumNativeHeaderPersistsAll128FieldsAnd144SyncClaimsUnderRealClock()throws Exception{
  var meter=new OwnedCountingExportDataSource(source);source=meter;jdbc=new org.springframework.jdbc.core.JdbcTemplate(source);security=new com.tiny.platform.core.oauth.security.TokenSecurityStateService(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(source));runtime();
  var fields=new NativeExportDatasetCatalog().require("demo_export_usage",false).fields().keySet().stream().sorted().limit(32).toList();var columns=fields.stream().map(f->new com.tiny.platform.infrastructure.export.core.NativeExportRequest.Column(f,f,java.util.List.of(),java.util.Map.of())).toList();var sheets=java.util.stream.IntStream.range(0,4).mapToObj(n->new com.tiny.platform.infrastructure.export.core.NativeExportRequest.Sheet("owned"+n,"demo_export_usage",java.util.Map.of(),columns,null,java.util.Map.of())).toList();
  var command=new com.tiny.platform.infrastructure.export.core.NativeExportCommands.Submit(java.util.UUID.randomUUID(),new com.tiny.platform.infrastructure.export.core.NativeExportRequest("maximum-native-header",64,sheets),com.tiny.platform.infrastructure.export.core.NativeExportCommands.Mode.SYNC);meter.reset();long started=System.nanoTime();com.tiny.platform.infrastructure.export.core.NativeExportCommands.Submitted result;
  try{result=capture.submit(command);}catch(RuntimeException rejected){System.out.println("NATIVE_EXPORT_MAX_HEADER fields=128 sheets=4 claims=144 outcome=REJECTED elapsed_ms="+java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started)+" sql="+meter.statements.get()+" buckets="+meter.counts());throw rejected;}long elapsed=java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started);
  assertEquals("PENDING",jdbc.queryForObject("SELECT status FROM pbac_export_job WHERE id=?",String.class,result.jobId().toString()));assertEquals(144,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_delegation_claim c JOIN pbac_export_job j ON j.delegation_id=c.delegation_id WHERE j.id=?",Integer.class,result.jobId().toString()));assertEquals(4,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_sheet WHERE job_id=?",Integer.class,result.jobId().toString()));
  System.out.println("NATIVE_EXPORT_MAX_HEADER fields=128 sheets=4 claims=144 outcome=COMMITTED elapsed_ms="+elapsed+" sql="+meter.statements.get()+" buckets="+meter.counts());
 }
 @Test void originalAuthorityExpiryReleasesPendingStorageWithoutGrantRefresh()throws Exception{
  runtime();finiteOriginal(2);var result=capture.submit(command());Thread.sleep(2100);
  var retention=new NativeExportRetention(source,technical,clock,java.time.ZoneOffset.UTC);
  assertEquals(1,retention.expire());assertEquals("EXPIRED",jdbc.queryForObject("SELECT status FROM pbac_export_job WHERE id=?",String.class,result.jobId().toString()));assertEquals(0,jdbc.queryForObject("SELECT storage_reservation_bytes FROM pbac_export_job WHERE id=?",Long.class,result.jobId().toString()));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM owned_export_audit WHERE kind='TECHNICAL_expire'",Integer.class));assertEquals(0,retention.expire());
 }
 @Test void authorityExpiryCleanupAuditFailureRollsBackReservationRelease()throws Exception{
  runtime();finiteOriginal(2);var result=capture.submit(command());Thread.sleep(2100);mutationDown.set(true);
  var retention=new NativeExportRetention(source,technical,clock,java.time.ZoneOffset.UTC);assertEquals(0,retention.expire());assertEquals("TRANSIENT_EXECUTION_FAILURE",jdbc.queryForObject("SELECT retention_reason FROM pbac_export_job WHERE id=?",String.class,result.jobId().toString()));assertEquals("PENDING",jdbc.queryForObject("SELECT status FROM pbac_export_job WHERE id=?",String.class,result.jobId().toString()));assertTrue(jdbc.queryForObject("SELECT storage_reservation_bytes FROM pbac_export_job WHERE id=?",Long.class,result.jobId().toString())>0);
 }
 @Test void actualWorkerWithoutRequestAuthenticationWritesXlsxAndPublishesSharedArtifact()throws Exception{executeOwnedWorker(false);}
 @Test void originalSourceRevokedAfterRealXlsxWritingPreventsPublicationAndCleansOwnedLease()throws Exception{executeOwnedWorker(true);}
 @Test void publishedArtifactRetentionDoesNotDependOnExpiredGenerationAuthority()throws Exception{executeOwnedWorker(false,"RETENTION");}
 @Test void freshDownloadRechecksActualManifestBeforeFirstByteAndTransfersOutsideTransactions()throws Exception{executeOwnedWorker(false,"POSITIVE");}
 @Test void changedPublishedRowBlocksFreshDownloadBeforeFirstByte()throws Exception{executeOwnedWorker(false,"ROW_CHANGED");}
 @Test void mandatoryDownloadAuditFailureRollsBackBeforeFirstByte()throws Exception{executeOwnedWorker(false,"AUDIT_FAIL");}
 @Test void revokedOriginalSourceBetweenBoundedFramesStopsFurtherOutputAndCancels()throws Exception{executeOwnedWorker(false,"REVOKE_AFTER_FRAME");}
 @Test void asyncDeliveryRetriesInterruptedAttemptAndReleasesOnlyAfterActiveSiblingCloses()throws Exception{
  executeOwnedWorker(false,"DELIVERY");
 }
 @Test void publishedSynchronousInterruptionWithoutCertificateReleasesReservation()throws Exception{
  executeOwnedWorker(false,"SYNC_INTERRUPTED");
 }
 @Test void abandonedSynchronousPublicationExpiresAtOriginalAuthorityBoundary()throws Exception{
  executeOwnedWorker(false,"SYNC_ABANDONED");
 }
 void executeOwnedWorker(boolean revokeAfterWriting)throws Exception{executeOwnedWorker(revokeAfterWriting,null);}
 @RepeatedTest(3) void actualClockSixtyFourRowsStrictlyPublishWithoutRelaxingAuthorityFences()throws Exception{executeOwnedWorker(false,"CAPACITY64");}
 @RepeatedTest(3) void actualClockSixtyFourRowsNineFieldsTwoSheetsStrictlyPublish()throws Exception{executeOwnedWorker(false,"CAPACITY64_MULTI");}
 @Test void actualClockWideFourSheetsAt31232CellsStrictlyPublish()throws Exception{executeOwnedWorker(false,"CAPACITY_WIDE");}
 @Test void valueCellBudgetRejectsWholePreviewWithoutCreatingJobsOrDelegations() throws Exception {
  configuredRows = 100_000;
  // Four sheets of 32 fields select 78,128 rows and 2,500,096 value cells.
  seedUsageRows(19_532);
  runtime();
  var intent = new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Intent(
      java.util.UUID.randomUUID(), com.tiny.platform.infrastructure.export.core.NativeExportCommands.Mode.SYNC,
      wideUsageRequest(), new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Expected("7","TENANT","11"));
  assertThrows(com.tiny.platform.infrastructure.export.core.NativeExportCapacityExceeded.class, () -> confirmation.prepare(intent));
  assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_prepared_command",Integer.class));
  assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_job",Integer.class));
  assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_delegation",Integer.class));
 }
 void seedUsageRows(int count) {
  var ids = java.util.stream.IntStream.range(20_000,20_000 + count).boxed().toList();
  jdbc.batchUpdate("INSERT INTO demo_export_usage(id,tenant_id,usage_date,product_code,product_name,usage_qty,unit,unit_price,amount) VALUES(?,11,'2026-01-01','owned_wide','Owned wide',1,'req',1,1)",
      ids, 256, (statement, id) -> statement.setInt(1, id));
 }
 com.tiny.platform.infrastructure.export.core.NativeExportRequest wideUsageRequest(){var fields=java.util.List.of("id","usageDate","productCode","productName","planTier","region","usageQty","unit","unitPrice","amount","currency","taxRate","billable","status","metadata","description","priority","tags","usageTime","qualityScore","discountPercentage","categoryPath","departmentId","customerName","themeColor","apiKey","searchKeyword","startDate","endDate","selectedFeatures","minValue","maxValue");var columns=fields.stream().map(f->new com.tiny.platform.infrastructure.export.core.NativeExportRequest.Column(f,f,java.util.List.of(),java.util.Map.of())).toList();var sheets=new java.util.ArrayList<com.tiny.platform.infrastructure.export.core.NativeExportRequest.Sheet>();for(int i=0;i<4;i++)sheets.add(new com.tiny.platform.infrastructure.export.core.NativeExportRequest.Sheet("wide"+i,"demo_export_usage",java.util.Map.of(),columns,null,java.util.Map.of()));return new com.tiny.platform.infrastructure.export.core.NativeExportRequest("wide",256,sheets);}
 @Test void actualClockTenThousandRowsNineFieldsStrictlyPublish()throws Exception{executeOwnedWorker(false,"CAPACITY10K_MULTI");}
 void executeOwnedWorker(boolean revokeAfterWriting,String downloadScenario)throws Exception{
  if("CAPACITY_WIDE".equals(downloadScenario)){configuredRows=10000;configuredFile=104857600;seedUsageRows(244);original(11L);}
  if("CAPACITY10K_MULTI".equals(downloadScenario)){
   configuredRows=10000;configuredFile=104857600;jdbc.update("UPDATE tenant SET max_users=10000 WHERE id=11");
   String digit="(SELECT 0 n UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4 UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9)";
   String numbers="SELECT a.n+10*b.n+100*c.n+1000*d.n+10000*e.n AS n FROM "+digit+" a CROSS JOIN "+digit+" b CROSS JOIN "+digit+" c CROSS JOIN "+digit+" d CROSS JOIN "+digit+" e";
   jdbc.update("INSERT INTO `user`(id,username,user_code,enabled,account_non_expired,account_non_locked,credentials_non_expired,failed_login_count) SELECT 1000+n,CONCAT('owned_capacity_',n),CONCAT('owned_capacity_',n),TRUE,TRUE,TRUE,TRUE,0 FROM ("+numbers+") sequence WHERE n<9998");
   jdbc.update("INSERT INTO tenant_user(tenant_id,user_id,status,joined_at,is_default) SELECT 11,id,'ACTIVE','2000-01-01',FALSE FROM `user` WHERE id>=1000 AND id<10998");
   jdbc.update("INSERT INTO user_scope_profile(user_id,scope_type,tenant_id,display_name,revision) SELECT id,'TENANT',11,username,1 FROM `user` WHERE id>=1000 AND id<10998");
   assertEquals(10000,jdbc.queryForObject("SELECT COUNT(*) FROM tenant_user WHERE tenant_id=11",Integer.class));
   original(11L); // Explicit FIRST issuer for this request, after fixture data setup, before capture; Worker never renews it.
  }

  if(downloadScenario!=null&&downloadScenario.startsWith("CAPACITY")){meter=new OwnedCountingExportDataSource(source);source=meter;jdbc=new org.springframework.jdbc.core.JdbcTemplate(source);security=new com.tiny.platform.core.oauth.security.TokenSecurityStateService(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(source));}
  if(downloadScenario!=null&&downloadScenario.startsWith("CAPACITY64")){jdbc.update("UPDATE tenant SET max_users=100 WHERE id=11");for(long id=1000;id<1062;id++){user(id,"owned_capacity_"+id);jdbc.update("INSERT INTO tenant_user(tenant_id,user_id,status,joined_at,is_default) VALUES(11,?,'ACTIVE','2000-01-01',FALSE)",id);jdbc.update("INSERT INTO user_scope_profile(user_id,scope_type,tenant_id,display_name,revision) VALUES(?,'TENANT',11,?,1)",id,"Owned capacity "+id);}}
  runtime();var c=command();if("CAPACITY_WIDE".equals(downloadScenario))c=new com.tiny.platform.infrastructure.export.core.NativeExportCommands.Submit(java.util.UUID.randomUUID(),wideUsageRequest(),com.tiny.platform.infrastructure.export.core.NativeExportCommands.Mode.ASYNC);if("CAPACITY64_MULTI".equals(downloadScenario)||"CAPACITY10K_MULTI".equals(downloadScenario)){var columns=java.util.List.of("id","username","displayName","email","phone","membershipStatus","membershipId","userCode","effectiveActive").stream().map(f->new com.tiny.platform.infrastructure.export.core.NativeExportRequest.Column(f,f,java.util.List.of(),java.util.Map.of())).toList();var sheets="CAPACITY10K_MULTI".equals(downloadScenario)?java.util.List.of(new com.tiny.platform.infrastructure.export.core.NativeExportRequest.Sheet("users","user",java.util.Map.of(),columns,null,java.util.Map.of())):java.util.List.of(new com.tiny.platform.infrastructure.export.core.NativeExportRequest.Sheet("usersA","user",java.util.Map.of(),columns,null,java.util.Map.of()),new com.tiny.platform.infrastructure.export.core.NativeExportRequest.Sheet("usersB","user",java.util.Map.of(),columns,null,java.util.Map.of()));c=new com.tiny.platform.infrastructure.export.core.NativeExportCommands.Submit(java.util.UUID.randomUUID(),new com.tiny.platform.infrastructure.export.core.NativeExportRequest("wide",16,sheets),com.tiny.platform.infrastructure.export.core.NativeExportCommands.Mode.ASYNC);}
  if (downloadScenario!=null && downloadScenario.startsWith("SYNC_")) {
   c=new com.tiny.platform.infrastructure.export.core.NativeExportCommands.Submit(c.commandId(),c.request(),com.tiny.platform.infrastructure.export.core.NativeExportCommands.Mode.SYNC);
  }
  if(meter!=null)meter.reset();long captureStarted=System.nanoTime();var result=capture.submit(c);if(meter!=null)System.out.println("NATIVE_EXPORT_CAPTURE scenario="+downloadScenario+" elapsed_ms="+java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-captureStarted)+" sql="+meter.statements.get()+" pip="+meter.counts());var zone=java.time.ZoneOffset.UTC;var manager=new org.springframework.jdbc.datasource.DataSourceTransactionManager(source);var manifests=new JdbcNativeExportManifest(source,documents.mapper(),zone,clock);var rows=new JdbcNativeExportRows(source,clock,zone);var marks=new JdbcNativeExportWatermarks(source);var verifier=new NativeExportManifestVerifier(manifests,rows,rowAuthority,marks,policies,documents,mutation);
  jdbc.update("UPDATE tenant SET max_storage_gb=1 WHERE id=11");
  var retained=new NativeExportStorageUsageContributor(source,8);
  var quota=new com.tiny.platform.tenantmanagement.application.TenantQuotaPolicy(){
   public void assertStorageQuotaAvailable(Long tenant,long bytes,String op){Integer maximum=jdbc.queryForObject("SELECT max_storage_gb FROM tenant WHERE id=?",Integer.class,tenant);long current=retained.retainedBytes(tenant);if(maximum==null||maximum<0||bytes<0||Math.addExact(current,bytes)>Math.multiplyExact(maximum.longValue(),1073741824L))throw new IllegalStateException("Actual owned storage quota denied");}
   public void validateQuotaSettingsForCreate(Integer a,Integer b){throw new UnsupportedOperationException();}public void validateQuotaSettingsForUpdate(Integer a,Integer b){throw new UnsupportedOperationException();}public void assertCanCreateUsers(Long a,int b,String c){throw new UnsupportedOperationException();}public void assertMaxUsersNotBelowCurrentUsage(Long a,Integer b){throw new UnsupportedOperationException();}public void assertMaxStorageNotBelowCurrentUsage(Long a,Integer b){throw new UnsupportedOperationException();}public long resolveUsedStorageBytes(Long id){return jdbc.queryForObject("SELECT COALESCE(SUM(file_size),0) FROM pbac_export_job WHERE scope_id=? AND status='PUBLISHED'",Long.class,id);}
  };
  var fence=new NativeExportArtifactAuthorization(source,manager,zone,clock,delegated,verifier,marks,policies,documents,mutation,quota,com.tiny.platform.testsupport.OperationConfigurationFixture.load());var beanFactory=new org.springframework.beans.factory.support.StaticListableBeanFactory();beanFactory.addBean("ownedFence",fence);var store=new JdbcNativeExportArtifactStore(source,beanFactory.getBeanProvider(NativeExportArtifactFence.class),configuredFile,"REVOKE_AFTER_FRAME".equals(downloadScenario)?1024:downloadScenario!=null&&downloadScenario.startsWith("CAPACITY")?1048576:65536,zone,clock);
  var attrs=java.nio.file.attribute.PosixFilePermissions.asFileAttribute(java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));var directory=Files.createTempDirectory("pbac-export-stage-",attrs).toRealPath();var scratch=Files.createTempDirectory("pbac-export-scratch-",attrs).toRealPath();
  try{
   var files=new NativeExportFiles(directory,configuredFile,Math.multiplyExact(configuredFile,3));var writer=new com.tiny.platform.infrastructure.export.writer.poi.POIWriterAdapter(16,100,true,new com.tiny.platform.infrastructure.export.core.PrivateTemporaryFiles(scratch,configuredFile));com.tiny.platform.infrastructure.export.writer.WriterAdapter effectiveWriter=(out,sheets)->{writer.writeMultiSheet(out,sheets);if(revokeAfterWriting)jdbc.update("DELETE FROM role_assignment WHERE principal_type='USER' AND principal_id=7 AND role_id=900001");};var worker=new NativeExportWorker(source,manager,documents,rowAuthority,verifier,delegated,files,store,effectiveWriter,java.util.Map.of(),mutation,clock,zone,configuredRows,technical,com.tiny.platform.testsupport.OperationConfigurationFixture.load());
   requestScope.close();requestScope=null;com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();org.springframework.security.core.context.SecurityContextHolder.clearContext();com.tiny.platform.core.oauth.tenant.TenantContext.clear();if(meter!=null)meter.reset();long nativeExecutionStarted=System.nanoTime();
   if(revokeAfterWriting){assertThrows(org.springframework.security.access.AccessDeniedException.class,()->worker.execute(result.jobId()));assertEquals("FAILED",jdbc.queryForObject("SELECT status FROM pbac_export_job WHERE id=?",String.class,result.jobId().toString()));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_artifact WHERE job_id=?",Integer.class,result.jobId().toString()));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM owned_export_audit WHERE kind='PUBLISHED'",Integer.class));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM owned_export_audit WHERE kind='TECHNICAL_fail'",Integer.class));try(var listing=Files.list(directory)){assertEquals(0,listing.count());}return;}try{worker.execute(result.jobId());}catch(Exception failed){if(meter!=null)System.out.println("NATIVE_EXPORT_CAPACITY scenario="+downloadScenario+" outcome=REJECTED elapsed_ms="+java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-nativeExecutionStarted)+" sql="+meter.statements.get()+" pip="+meter.counts()+" receipted_rows="+jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_manifest WHERE job_id=?",Long.class,result.jobId().toString()));throw failed;}
   assertEquals("PUBLISHED",jdbc.queryForObject("SELECT status FROM pbac_export_job WHERE id=?",String.class,result.jobId().toString()));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_artifact WHERE job_id=? AND state='SEALED'",Integer.class,result.jobId().toString()));assertTrue(jdbc.queryForObject("SELECT SUM(OCTET_LENGTH(payload)) FROM pbac_export_artifact_chunk",Long.class)>100);assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM export_task WHERE task_id=?",Integer.class,result.jobId().toString()));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM owned_export_audit WHERE kind='PUBLISHED'",Integer.class));
   if(downloadScenario!=null&&downloadScenario.startsWith("CAPACITY")){assertEquals(downloadScenario.equals("CAPACITY10K_MULTI")?10000:downloadScenario.equals("CAPACITY_WIDE")?976:downloadScenario.equals("CAPACITY64_MULTI")?128:64,jdbc.queryForObject("SELECT row_count FROM pbac_export_job WHERE id=?",Long.class,result.jobId().toString()));System.out.println("NATIVE_EXPORT_CAPACITY scenario="+downloadScenario+" outcome=COMMITTED elapsed_ms="+java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-nativeExecutionStarted)+" sql="+meter.statements.get()+" pip="+meter.counts());}
   if("RETENTION".equals(downloadScenario)){jdbc.update("UPDATE pbac_export_job SET authority_until=? WHERE id=?",java.time.LocalDateTime.ofInstant(clock.instant().minusSeconds(1),zone),result.jobId().toString());assertEquals(0,new NativeExportRetention(source,technical,clock,zone).expire());assertEquals("PUBLISHED",jdbc.queryForObject("SELECT status FROM pbac_export_job WHERE id=?",String.class,result.jobId().toString()));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_artifact WHERE job_id=? AND state='SEALED'",Integer.class,result.jobId().toString()));return;}
   if (downloadScenario!=null && downloadScenario.startsWith("SYNC_")) {
    var downloads = new NativeExportDownloadsCoordinator(source,manager,zone,clock,documents,verifier,rowAuthority,delegated,mutation,com.tiny.platform.testsupport.OperationConfigurationFixture.load());
    if ("SYNC_INTERRUPTED".equals(downloadScenario)) {
     downloads.finishDelivery(result.jobId(),null,true,false);
    } else {
     jdbc.update("UPDATE pbac_export_job SET authority_until=? WHERE id=?",
         java.time.LocalDateTime.ofInstant(clock.instant().minusSeconds(1),zone),result.jobId().toString());
    }
    assertDeliveryCleaned(result.jobId(), "SYNC_INTERRUPTED");
    return;
   }
   if(downloadScenario!=null&&!downloadScenario.startsWith("CAPACITY")){
    original(11L);var downloads=new NativeExportDownloadsCoordinator(source,manager,zone,clock,documents,verifier,rowAuthority,delegated,mutation,com.tiny.platform.testsupport.OperationConfigurationFixture.load());
    com.tiny.platform.infrastructure.export.core.NativeExportCommands.Download sibling = null;
    if ("DELIVERY".equals(downloadScenario)) {
     var interrupted = downloads.fresh(result.jobId());
     downloads.finishDelivery(result.jobId(), interrupted.certificateId(), false, false);
     assertEquals(0,new NativeExportRetention(source,technical,clock,zone).expire());
     sibling = downloads.fresh(result.jobId());
    }
    var certificate=downloads.fresh(result.jobId());requestScope.close();requestScope=null;com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();org.springframework.security.core.context.SecurityContextHolder.clearContext();com.tiny.platform.core.oauth.tenant.TenantContext.clear();
    var artifact=jdbc.queryForMap("SELECT id,expected_sha256,expected_size,chunk_count FROM pbac_export_artifact WHERE job_id=?",result.jobId().toString());var receipt=new com.tiny.platform.infrastructure.export.core.NativeExportArtifactStore.Receipt(java.util.UUID.fromString((String)artifact.get("id")),result.jobId(),(String)artifact.get("expected_sha256"),((Number)artifact.get("expected_size")).longValue(),((Number)artifact.get("chunk_count")).intValue());
    var bytes=new java.io.ByteArrayOutputStream();var finished=new java.util.concurrent.atomic.AtomicBoolean();var cancelled=new java.util.concurrent.atomic.AtomicBoolean();var output=new com.tiny.platform.infrastructure.export.core.NativeExportOutput(){public java.time.Instant finalOutputUntil(){return certificate.authorityUntil();}public void write(byte[] frame,Checkpoint checkpoint){assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());assertTrue(clock.instant().isBefore(checkpoint.outputUntil()));assertTrue(frame.length<=checkpoint.maximumBytes());bytes.writeBytes(frame);if("REVOKE_AFTER_FRAME".equals(downloadScenario)&&bytes.size()==frame.length)jdbc.update("DELETE FROM role_assignment WHERE principal_type='USER' AND principal_id=7 AND role_id=900001");}public void finish(){finished.set(true);}public void cancel(Throwable cause){cancelled.set(true);}};
    var reference=new com.tiny.platform.infrastructure.export.core.NativeExportArtifactStore.Read(result.jobId(),certificate.certificateId());
    if(downloadScenario.equals("ROW_CHANGED"))jdbc.update("UPDATE user SET username='owned-target-after-publication' WHERE id=8");if(downloadScenario.equals("AUDIT_FAIL"))mutationDown.set(true);
    if(Set.of("POSITIVE","DELIVERY").contains(downloadScenario)){store.transfer(reference,receipt,output);assertTrue(finished.get());assertFalse(cancelled.get());assertEquals(receipt.size(),bytes.size());assertEquals((byte)'P',bytes.toByteArray()[0]);assertEquals((byte)'K',bytes.toByteArray()[1]);assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM owned_export_audit WHERE kind='DOWNLOAD_STARTED'",Integer.class));}
    else if(downloadScenario.equals("REVOKE_AFTER_FRAME")){assertTrue(receipt.chunks()>1);assertThrows(org.springframework.security.access.AccessDeniedException.class,()->store.transfer(reference,receipt,output));assertTrue(bytes.size()>0&&bytes.size()<receipt.size());assertEquals(1024,bytes.size());assertFalse(finished.get());assertTrue(cancelled.get());assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM owned_export_audit WHERE kind='DOWNLOAD_STARTED'",Integer.class));}
    else{assertThrows(IllegalStateException.class,()->store.transfer(reference,receipt,output));assertEquals(0,bytes.size());assertFalse(finished.get());assertTrue(cancelled.get());assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM owned_export_audit WHERE kind='DOWNLOAD_STARTED'",Integer.class));}
    if ("DELIVERY".equals(downloadScenario)) {
     downloads.finishDelivery(result.jobId(),certificate.certificateId(),false,true);
     downloads.finishDelivery(result.jobId(),certificate.certificateId(),false,true);
     assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM owned_export_audit WHERE kind='DOWNLOAD_COMPLETED'",Integer.class));
     assertEquals(0,new NativeExportRetention(source,technical,clock,zone).expire());
     assertEquals("PUBLISHED",jdbc.queryForObject("SELECT status FROM pbac_export_job WHERE id=?",String.class,result.jobId().toString()));
     downloads.finishDelivery(result.jobId(),Objects.requireNonNull(sibling).certificateId(),false,false);
     assertDeliveryCleaned(result.jobId(), "DELIVERED");
    }
   }

  }finally{for(var root:java.util.List.of(directory,scratch)){try(var walk=Files.walk(root)){for(var entry:walk.sorted(java.util.Comparator.reverseOrder()).toList())Files.delete(entry);}}}
 }

 private void assertDeliveryCleaned(UUID job, String deliveryState) {
  var retention = new NativeExportRetention(source,technical,clock,java.time.ZoneOffset.UTC);
  assertEquals(1,retention.expire());
  var row = jdbc.queryForMap("SELECT status,row_count,storage_reservation_bytes,delivery_state FROM pbac_export_job WHERE id=?",job.toString());
  assertEquals("EXPIRED",row.get("status"));
  assertEquals(deliveryState,row.get("delivery_state"));
  assertEquals(0L,((Number) row.get("storage_reservation_bytes")).longValue());
  assertTrue(((Number) row.get("row_count")).longValue()>0);
  for (String table : List.of("pbac_export_artifact","pbac_export_manifest","pbac_export_sheet")) {
   assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM "+table+" WHERE job_id=?",Integer.class,job.toString()));
  }
  assertEquals(0,retention.expire());
 }

 @Test void selectedBigintIdentifiersRemainExactTextBeforeExcelWriter()throws Exception{
  long target=9007199254740993L;user(target,"owned_bigint_target");jdbc.update("INSERT INTO tenant_user(tenant_id,user_id,status,joined_at,is_default) VALUES(11,?,'ACTIVE','2000-01-01',FALSE)",target);jdbc.update("INSERT INTO user_scope_profile(user_id,scope_type,tenant_id,display_name,revision) VALUES(?,'TENANT',11,'Owned bigint',1)",target);runtime();var field=new com.tiny.platform.infrastructure.export.core.NativeExportRequest.Column("ID","id",java.util.List.of(),java.util.Map.of());var sheet=new com.tiny.platform.infrastructure.export.core.NativeExportRequest.Sheet("users","user",java.util.Map.of(),java.util.List.of(field),null,java.util.Map.of());var c=new com.tiny.platform.infrastructure.export.core.NativeExportCommands.Submit(java.util.UUID.randomUUID(),new com.tiny.platform.infrastructure.export.core.NativeExportRequest("ids",16,java.util.List.of(sheet)),com.tiny.platform.infrastructure.export.core.NativeExportCommands.Mode.ASYNC);var result=capture.submit(c);var tx=ownedTx();var jobs=new JdbcNativeExportJobs(source,java.time.ZoneOffset.UTC,clock);var manifests=new JdbcNativeExportManifest(source,documents.mapper(),java.time.ZoneOffset.UTC,clock);var rows=new JdbcNativeExportRows(source,clock,java.time.ZoneOffset.UTC);var verifier=new NativeExportManifestVerifier(manifests,rows,rowAuthority,new JdbcNativeExportWatermarks(source),policies,documents,mutation);var proofs=new NativeExportProofs(documents,com.tiny.platform.testsupport.OperationConfigurationFixture.load());var dataset=new NativeExportDatasetCatalog().require("user",false);
  tx.executeWithoutResult(status->{var job=jobs.lock(result.jobId()).orElseThrow();rowAuthority.execute(job.delegationId(),proofs.job(job),com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.CHECKPOINT,dataset,verifier.originalRanges(job).getFirst(),ctx->{var actual=rowAuthority.verifyRows(ctx,rows.page(dataset,sheet,11L,ctx.plan(),null,16,0));var record=actual.stream().filter(r->r.id()==target).findFirst().orElseThrow();assertEquals("9007199254740993",record.selected().get("id"));return null;});});
 }


 @Test void originalOpaquePreparationRetainsFixedInputDeadlineAndAtomicCommandReplay()throws Exception{runtime();var c=command();var stamp=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();var intent=new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Intent(c.commandId(),c.mode(),c.request(),new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Expected(Long.toString(stamp.subjectId()),stamp.scopeType(),stamp.scopeId().toString()));var prepared=confirmation.prepare(intent);assertTrue(prepared.expiresAt().isAfter(clock.instant().plusSeconds(30)));assertEquals(prepared,confirmation.prepare(intent));var committed=confirmation.commit(c.mode(),new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Commit(prepared.previewId(),prepared.commandId()));assertEquals(committed.jobId(),confirmation.commit(c.mode(),new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Commit(prepared.previewId(),prepared.commandId())).jobId());assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_job",Integer.class));assertEquals("CONSUMED",jdbc.queryForObject("SELECT status FROM pbac_export_prepared_command",String.class));}
 @Test void originalOpaquePreparationRejectsScopeActorMismatchWithoutAnyPreview()throws Exception{runtime();var c=command();var intent=new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Intent(c.commandId(),c.mode(),c.request(),new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Expected("999","TENANT","11"));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->confirmation.prepare(intent));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_prepared_command",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_job",Integer.class));}
 @Test void originalOpaquePreparationRejectsChangedEpochAndDoesNotRestamp()throws Exception{runtime();var c=command();var stamp=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();var intent=new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Intent(c.commandId(),c.mode(),c.request(),new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Expected(Long.toString(stamp.subjectId()),stamp.scopeType(),stamp.scopeId().toString()));var prepared=confirmation.prepare(intent);publishExport(true);assertThrows(org.springframework.security.access.AccessDeniedException.class,()->confirmation.commit(c.mode(),new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Commit(prepared.previewId(),prepared.commandId())));assertEquals("READY",jdbc.queryForObject("SELECT status FROM pbac_export_prepared_command",String.class));assertEquals(Long.parseLong(prepared.releaseEpoch()),jdbc.queryForObject("SELECT release_epoch FROM pbac_export_prepared_command",Long.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_job",Integer.class));}
 @Test void opaqueCommitAuditFailureRollsBackDelegationJobAndConsumption()throws Exception{runtime();var c=command();var stamp=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();var intent=new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Intent(c.commandId(),c.mode(),c.request(),new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Expected(Long.toString(stamp.subjectId()),stamp.scopeType(),stamp.scopeId().toString()));var prepared=confirmation.prepare(intent);mutationDown.set(true);assertThrows(IllegalStateException.class,()->confirmation.commit(c.mode(),new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Commit(prepared.previewId(),prepared.commandId())));assertEquals("READY",jdbc.queryForObject("SELECT status FROM pbac_export_prepared_command",String.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_job",Integer.class));mutationDown.set(false);assertEquals("PENDING",confirmation.commit(c.mode(),new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Commit(prepared.previewId(),prepared.commandId())).status());}

 @Test void opaquePreparationRejectsOtherScopeWrongUuidAndReassignedOriginalSource()throws Exception{runtime();var c=command();var stamp=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();var intent=new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Intent(c.commandId(),c.mode(),c.request(),new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Expected(Long.toString(stamp.subjectId()),stamp.scopeType(),stamp.scopeId().toString()));var prepared=confirmation.prepare(intent);assertThrows(org.springframework.security.access.AccessDeniedException.class,()->confirmation.commit(c.mode(),new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Commit(prepared.previewId(),java.util.UUID.randomUUID())));original(null);assertThrows(org.springframework.security.access.AccessDeniedException.class,()->confirmation.commit(c.mode(),new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Commit(prepared.previewId(),prepared.commandId())));original(11L);jdbc.update("DELETE FROM role_assignment WHERE principal_type='USER' AND principal_id=7 AND role_id=900001");jdbc.update("INSERT INTO role_assignment(principal_type,principal_id,role_id,tenant_id,scope_type,scope_id,status,start_time,end_time,granted_at,updated_at) VALUES('USER',7,900001,11,'TENANT',11,'ACTIVE','2000-01-01','2099-01-01',NOW(),NOW())");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->confirmation.commit(c.mode(),new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Commit(prepared.previewId(),prepared.commandId())));assertEquals("READY",jdbc.queryForObject("SELECT status FROM pbac_export_prepared_command",String.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_job",Integer.class));}
 void finiteOriginal(int seconds){var stamp=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();var until=clock.instant().plusSeconds(seconds);requestScope.close();requestScope=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.bind(new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot(stamp.subjectId(),stamp.tenantId(),stamp.scopeType(),stamp.scopeId(),stamp.tokenSecurityVersion(),stamp.tokenNotBefore(),until,until,stamp.originalFactors(),com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Kind.REQUEST));}
 @Test void opaquePreviewShanghaiStoragePreservesAbsoluteDeadlineAndCommandReplay()throws Exception{runtime();var registry=new com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry(java.util.stream.Stream.of(ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-identity"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-export"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-export-technical"),com.tiny.platform.testsupport.OperationConfigurationFixture.load())).flatMap(m->m.operations().stream()).toList());var zone=java.time.ZoneId.of("Asia/Shanghai");var decisions=(java.util.function.Consumer<java.util.List<com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuditRecord>>)(r)->{if(failDecision.get())throw new IllegalStateException("owned-decision-down");};var authority=new NativeExportRequestAuthority(source,new org.springframework.jdbc.datasource.DataSourceTransactionManager(source),policies,registry,documents,clock,java.time.ZoneOffset.UTC,decisions);var previews=new JdbcNativeExportPreparations(source,documents,authority,clock,zone);var facade=new JdbcNativeExportConfirmation(authority,previews,capture,documents);var c=command();var intent=new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Intent(c.commandId(),c.mode(),c.request(),new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Expected("7","TENANT","11"));var prepared=facade.prepare(intent);var stored=jdbc.queryForObject("SELECT expires_at FROM pbac_export_prepared_command WHERE id=?",java.time.LocalDateTime.class,prepared.previewId().toString());assertEquals(prepared.expiresAt(),stored.atZone(zone).toInstant());assertTrue(prepared.expiresAt().isAfter(clock.instant().plusSeconds(30)));assertEquals(prepared,facade.prepare(intent));var submitted=facade.commit(c.mode(),new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Commit(prepared.previewId(),prepared.commandId()));assertEquals(submitted,facade.commit(c.mode(),new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Commit(prepared.previewId(),prepared.commandId())));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_job",Integer.class));}
 @Test void totalRowBudgetRejects10001WithoutPreviewJobOrDelegation()throws Exception{configuredRows=10000;jdbc.update("UPDATE tenant SET max_users=10001 WHERE id=11");String digit="(SELECT 0 n UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4 UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9)";String numbers="SELECT a.n+10*b.n+100*c.n+1000*d.n AS n FROM "+digit+" a CROSS JOIN "+digit+" b CROSS JOIN "+digit+" c CROSS JOIN "+digit+" d";jdbc.update("INSERT INTO `user`(id,username,user_code,enabled,account_non_expired,account_non_locked,credentials_non_expired,failed_login_count) SELECT 50000+n,CONCAT('owned_budget_',n),CONCAT('owned_budget_',n),TRUE,TRUE,TRUE,TRUE,0 FROM ("+numbers+") sequence WHERE n<9999");jdbc.update("INSERT INTO tenant_user(tenant_id,user_id,status,joined_at,is_default) SELECT 11,id,'ACTIVE','2000-01-01',FALSE FROM `user` WHERE id>=50000 AND id<59999");jdbc.update("INSERT INTO user_scope_profile(user_id,scope_type,tenant_id,display_name,revision) SELECT id,'TENANT',11,username,1 FROM `user` WHERE id>=50000 AND id<59999");assertEquals(10001,jdbc.queryForObject("SELECT COUNT(*) FROM tenant_user WHERE tenant_id=11",Integer.class));original(11L);runtime();var c=command();var intent=new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Intent(c.commandId(),c.mode(),c.request(),new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Expected("7","TENANT","11"));assertThrows(IllegalArgumentException.class,()->confirmation.prepare(intent));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_prepared_command",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_job",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_delegation",Integer.class));}
 @Test void thirtyTwoExpiredPreviewTombstonesDoNotBlockNewUuidOrReviveOldUuid()throws Exception{runtime();var c=command();var expected=new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Expected("7","TENANT","11");var p=confirmation.prepare(new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Intent(c.commandId(),c.mode(),c.request(),expected));var row=jdbc.queryForMap("SELECT * FROM pbac_export_prepared_command WHERE id=?",p.previewId().toString());java.util.UUID old=null;for(int i=0;i<32;i++){var commandId=java.util.UUID.randomUUID();var previewId=java.util.UUID.randomUUID();var job=java.util.UUID.randomUUID();if(i==0)old=commandId;String input=documents.encode(java.util.Map.of("commandId",commandId.toString(),"mode",c.mode().name(),"request",documents.request(c.request()),"jobId",job.toString()));jdbc.update("INSERT INTO pbac_export_prepared_command(id,command_id,subject_id,scope_type,scope_id,scope_key,mode,reserved_job_id,input_document,input_hash,source_hash,release_epoch,expires_at,retain_until,status,result_document,revision,created_at) VALUES(?,?,7,'TENANT',11,'TENANT:11',?,?,CAST(? AS JSON),?,?,?,?,?,'READY',NULL,1,?)",previewId.toString(),commandId.toString(),c.mode().name(),job.toString(),input,documents.documentHash(input),row.get("source_hash"),row.get("release_epoch"),java.time.LocalDateTime.ofInstant(clock.instant().minusSeconds(10),java.time.ZoneOffset.UTC),row.get("retain_until"),java.time.LocalDateTime.ofInstant(clock.instant().minusSeconds(60),java.time.ZoneOffset.UTC));}var expired=old;assertThrows(org.springframework.security.access.AccessDeniedException.class,()->confirmation.prepare(new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Intent(expired,c.mode(),c.request(),expected)));var fresh=confirmation.prepare(new com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.Intent(java.util.UUID.randomUUID(),c.mode(),c.request(),expected));assertNotNull(fresh);assertEquals(34,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_prepared_command",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_job",Integer.class));}
 @Test void fiveSheetsAnd129FieldsRejectBeforeAnyPreparationOrJob()throws Exception{var request=wideUsageRequest();var sheets=new java.util.ArrayList<>(request.sheets());sheets.add(new com.tiny.platform.infrastructure.export.core.NativeExportRequest.Sheet("fifth","demo_export_usage",java.util.Map.of(),request.sheets().getFirst().columns(),null,java.util.Map.of()));assertThrows(IllegalArgumentException.class,()->new com.tiny.platform.infrastructure.export.core.NativeExportRequest("over",64,sheets));var columns=new java.util.ArrayList<>(request.sheets().getFirst().columns());columns.add(new com.tiny.platform.infrastructure.export.core.NativeExportRequest.Column("extra","notes",java.util.List.of(),java.util.Map.of()));var more=new java.util.ArrayList<>(request.sheets());more.set(0,new com.tiny.platform.infrastructure.export.core.NativeExportRequest.Sheet("wide0","demo_export_usage",java.util.Map.of(),columns,null,java.util.Map.of()));assertThrows(IllegalArgumentException.class,()->new com.tiny.platform.infrastructure.export.core.NativeExportRequest("over",64,more));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_prepared_command",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_export_job",Integer.class));}
}
