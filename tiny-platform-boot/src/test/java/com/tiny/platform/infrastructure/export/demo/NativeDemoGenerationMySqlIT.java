package com.tiny.platform.infrastructure.export.demo;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.identityaccess.application.port.*;
import com.tiny.platform.infrastructure.export.core.*;
import java.time.*;
import java.util.*;
import liquibase.integration.spring.SpringLiquibase;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.access.AccessDeniedException;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Owned actual full master including407/414, actual realm proofs/source/PDP/workload and durable physical epochs. */
class NativeDemoGenerationMySqlIT extends OwnedNativeDemoGenerationFixture {
 NativeDemoUsageAuthority authority;JdbcNativeDemoUsageRows rows;JdbcNativeDemoGenerationStore generations;
 NativeDemoGenerationResolver resolver;JdbcNativeDemoGenerationSubmission submission;JdbcNativeDemoGenerationWorker worker;
 DelegationAuthority delegations;JdbcNativeDemoGenerationCleanup cleanup;
 final java.util.concurrent.atomic.AtomicBoolean mutationDown=new java.util.concurrent.atomic.AtomicBoolean();
 @Override void installMaster() throws Exception {
  if ("fresh-install".equals(System.getenv("DEMO_GENERATION_IT_INSTALL"))) {
   assertNull(System.getenv("PBAC_TEST_PREINITIALIZED_DATABASE"));
   assertNull(System.getenv("DEMO_RECOVERY_SCHEMA_ONLY"));
   try (var connection = source.getConnection()) {
    var migrationSource = new org.springframework.jdbc.datasource.SingleConnectionDataSource(connection, true);
    var migrationJdbc = new org.springframework.jdbc.core.JdbcTemplate(migrationSource);
    String sqlMode = migrationJdbc.queryForObject("SELECT @@SESSION.sql_mode", String.class);
    // 615 counts duplicate identifiers grouped by an explicit collation. Run its original precondition.
    String compatible = String.join(",", Arrays.stream(sqlMode.split(",")).filter(mode -> !mode.equals("ONLY_FULL_GROUP_BY")).toList());
    migrationJdbc.update("SET SESSION sql_mode=?", compatible);
    try {
     installChangelog("db/bootstrap/db.changelog-fresh-install.yaml", migrationSource);
    } finally {
     migrationJdbc.update("SET SESSION sql_mode=?", sqlMode);
    }
    assertEquals(sqlMode, migrationJdbc.queryForObject("SELECT @@SESSION.sql_mode", String.class));
    assertEquals(sqlMode, jdbc.queryForObject("SELECT @@SESSION.sql_mode", String.class));
   }
   installGenerationTriggers();
   // The installation baseline contains only schema and contract seeds; this fixture owns an empty dataset.
   assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM demo_export_usage", Integer.class));
   if (jdbc.queryForList("SELECT next_id FROM native_demo_usage_id_sequence WHERE singleton=1", Long.class).isEmpty()) {
    jdbc.update("INSERT INTO native_demo_usage_id_sequence(singleton,next_id) VALUES(1,1)");
   }
   if (jdbc.queryForList("SELECT id FROM native_demo_usage_prepared_budget WHERE id=1", Long.class).isEmpty()) {
    jdbc.update("INSERT INTO native_demo_usage_prepared_budget(id) VALUES(1)");
   }
   return;
  }
  if(!"ALLOW_SCHEMA_ONLY_DEMO_RECOVERY".equals(System.getenv("DEMO_RECOVERY_SCHEMA_ONLY"))){
   super.installMaster();
   return;
  }
  String reviewedSchema=System.getenv("PBAC_TEST_PREINITIALIZED_DATABASE");
  assertNotNull(reviewedSchema);
  assertTrue(reviewedSchema.matches("tp_pbac_[a-f0-9]{32}"));
  assertEquals(reviewedSchema,jdbc.queryForObject("SELECT DATABASE()",String.class));
  assertEquals("dc67ad14-9914-11f0-8286-9863279b9310",jdbc.queryForObject("SELECT @@server_uuid",String.class));
  for(String table:List.of("user","pbac_delegation","native_demo_usage_generation","native_demo_generation_retry_receipt","demo_export_usage")){
   assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM `"+table+"`",Integer.class));
  }
  jdbc.update("INSERT INTO pbac_policy_head(id,epoch) VALUES(1,0)");
  jdbc.update("INSERT INTO native_demo_usage_id_sequence(singleton,next_id) VALUES(1,1)");
 }
 private void installGenerationTriggers() {
  // The 614 schema-only bootstrap omits triggers; use the reviewed original DDL in this isolated fixture.
  var required = new HashSet<>(List.of("trg_native_export_usage_insert", "trg_native_export_usage_update", "trg_native_export_usage_delete",
      "tr_native_demo_generation_visibility", "tr_native_demo_generation_guard", "tr_native_demo_stage_insert",
      "tr_native_demo_stage_update", "tr_native_demo_stage_delete", "tr_native_demo_prepared_immutable",
      "tr_native_demo_reservation_guard", "native_demo_retry_receipt_no_update", "native_demo_retry_receipt_no_delete",
      "native_demo_cleanup_recovery_no_update", "native_demo_cleanup_recovery_no_delete",
      "trg_workload_source_update", "trg_workload_source_delete", "trg_workload_source_grant_insert",
      "trg_workload_source_grant_update", "trg_workload_source_grant_delete", "trg_workload_source_head_insert",
      "trg_workload_source_head_update", "trg_workload_source_head_delete"));
  for (String table : List.of("role_assignment", "role_hierarchy", "role_permission", "role", "permission",
      "tenant_user", "tenant", "user", "pbac_grant_condition")) {
   for (String event : List.of("insert", "update", "delete")) required.add("pbac_rev_" + table + "_" + event);
  }
  for (String receipt : List.of("proposal", "approval", "revocation")) {
   for (String event : List.of("update", "delete")) required.add("pbac_workload_" + receipt + "_no_" + event);
  }
  var installed = new HashSet<String>();
  for (String change : List.of("386-pbac-durable-delegation-source-proof", "407-pbac-native-export", "414-native-demo-control",
      "519-workload-independent-source", "520-workload-source-governance", "525-native-demo-retry-configuration",
      "526-native-demo-generation-reservation", "528-demo-cleanup-recovery-receipt")) {
   var yaml = new org.springframework.beans.factory.config.YamlPropertiesFactoryBean();
   yaml.setResources(new org.springframework.core.io.ClassPathResource("db/changelog/" + change + ".yaml"));
   var properties = Objects.requireNonNull(yaml.getObject());
   for (String key : properties.stringPropertyNames()) {
    String sql = properties.getProperty(key).strip();
    if (!sql.startsWith("CREATE TRIGGER ")) continue;
    String trigger = sql.split("\\s+", 4)[2];
    if (!required.contains(trigger)) continue;
    assertTrue(installed.add(trigger), "Ambiguous trigger " + trigger);
    jdbc.execute(sql);
    assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.triggers WHERE trigger_schema=DATABASE() AND trigger_name=?", Integer.class, trigger));
   }
  }
  assertEquals(required, installed);
  System.out.printf("NATIVE_DEMO_ISOLATED_BASELINE fresh_install=614 capacity_617=%d generation_triggers=%d sql_mode=%s%n",
      jdbc.queryForObject("SELECT COUNT(*) FROM DATABASECHANGELOG WHERE ID='617-demo-generation-capacity'", Integer.class),
      installed.size(), jdbc.queryForObject("SELECT @@SESSION.sql_mode", String.class));
 }
 @BeforeEach @Override void prepare()throws Exception{
  super.prepare();
  var configuration=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
  var userOperations=new ArrayList<>(ExecutionContract.materialize(OperationContracts.requireModule("native-demo-usage"),configuration).operations());
  userOperations.addAll(ExecutionContract.materialize(
      OperationContracts.requireModule("native-demo-generation-control"),configuration).operations());
  var all=new ArrayList<>(userOperations);
  all.addAll(ExecutionContract.materialize(OperationContracts.requireModule("native-demo-generation-cleanup"),configuration).operations());
  var registry=new OperationRegistry(all);policies=new JdbcPolicyReleaseStore(source,registry,Set.of());
  var rules=new ArrayList<PolicyModel.Policy>();int number=0;
  long head=jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1",Long.class);
  var sourceTransaction=new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(source));
  for(var operation:userOperations) {boolean platform=operation.action().startsWith("platform:");long permission=970000+(number++),role=platform?900002:900001;
   Long tenant=platform?null:11L;
   var existing=jdbc.queryForList("SELECT id FROM permission WHERE permission_code=? AND normalized_tenant_id=?",Long.class,operation.action(),platform?0L:11L);
   if(existing.isEmpty()){
    jdbc.update("INSERT INTO permission(id,permission_code,permission_name,module_code,action_code,permission_type,enabled,tenant_id,built_in_flag,created_at,updated_at) VALUES(?,?,'Owned generation','native-demo-usage',?,'BUTTON',TRUE,?,FALSE,NOW(),NOW())",permission,operation.action(),"owned-"+permission,tenant);
   }else{
    assertEquals(1,existing.size());
    permission=existing.getFirst();
   }
   jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(?,?,?)",role,permission,tenant);
   long rp=jdbc.queryForObject("SELECT id FROM role_permission WHERE role_id=? AND permission_id=?",Long.class,role,permission);
   var scope=new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":"11");
   var capabilities=operation.fieldCapabilities();
   var fields=capabilities==null?null:new FieldAccess.Rules(capabilities.readable(),capabilities.writable());
   sourceTransaction.executeWithoutResult(status->{
    jdbc.update("INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) VALUES(?,'{\"kind\":\"constant\",\"value\":true}',1)",rp);
    JdbcSourceAuthorizationStore.activateWithGrantLimitsAndFields(jdbc,registry,rp,scope,operation.action(),operation.resourceType(),
        null,UUID.randomUUID().toString(),head,LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC),null,fields);
   });
   rules.add(new PolicyModel.Policy("owned-"+operation.action().replace(':','-'),new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":"11"),operation.action(),operation.resourceType(),PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
  }
  for(var operation:ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-demo-generation-cleanup"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()){boolean platform=operation.action().startsWith("platform:");rules.add(new PolicyModel.Policy("owned-cleanup-"+operation.action().replace(':','-'),new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":"11"),operation.action(),operation.resourceType(),PolicyModel.Effect.ALLOW,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text("workload:demo-generator")),Set.of()));}
  policies.bootstrapIsolatedValidation(head,new PolicyRelease(head+1,rules,List.of()),"owned-native-generation");
  String secret="owned-generation-workload-secret-32-bytes";String checksum=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
  jdbc.update("INSERT INTO pbac_workload_principal(principal_id,credential_digest,enabled,revision,expires_at) VALUES('demo-generator',?,TRUE,1,'2099-01-01')",checksum);
  var workloadGrants=new java.util.ArrayList<com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcWorkloadSourceStore.Grant>();
  for(var operation:ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-demo-usage"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations())if(operation.action().endsWith(":generate")||operation.action().endsWith(":create")){boolean platform=operation.action().startsWith("platform:");workloadGrants.add(new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcWorkloadSourceStore.Grant(workloadGrants.size(),platform?"PLATFORM":"TENANT",platform?null:11L,operation.action(),operation.resourceType(),"{\"kind\":\"constant\",\"value\":true}"));}
  for(var operation:ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-demo-generation-cleanup"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()){boolean platform=operation.action().startsWith("platform:");workloadGrants.add(new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcWorkloadSourceStore.Grant(workloadGrants.size(),platform?"PLATFORM":"TENANT",platform?null:11L,operation.action(),operation.resourceType(),"{\"kind\":\"constant\",\"value\":true}"));}
  com.tiny.platform.boot.pbac.WorkloadSourceFixture.install(jdbc,"demo-generator",checksum,workloadGrants,clock.instant().minusSeconds(60),clock.instant().plusSeconds(3600));
  jdbc.execute("CREATE TABLE owned_demo_generation_audit(id BIGINT PRIMARY KEY AUTO_INCREMENT,kind VARCHAR(64),payload MEDIUMTEXT)");var manager=new DataSourceTransactionManager(source);var mapper=new ObjectMapper();
  java.util.function.Consumer<List<PbacExecutionService.AuditRecord>> decision=records->{assertTrue(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());if(failDecision.get())throw new IllegalStateException("Owned generation decision audit down");jdbc.update("INSERT INTO owned_demo_generation_audit(kind,payload) VALUES('DECISION',?)",mapper.writeValueAsString(records));};
  java.util.function.Consumer<JdbcNativeDemoUsageRows.Mutation> mutation=value->{assertTrue(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());if(mutationDown.get())throw new IllegalStateException("Owned generation mutation audit down");jdbc.update("INSERT INTO owned_demo_generation_audit(kind,payload) VALUES(?,?)",value.verb(),mapper.writeValueAsString(value));};
  var verification = new com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification(source,manager,
      () -> null, () -> null, new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcOriginalCredentialTransactionFence(source, clock, ZoneOffset.UTC),clock,ZoneOffset.UTC);
  authority=new NativeDemoUsageAuthority(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,manager,policies,registry,clock,ZoneOffset.UTC,decision,verification);rows=new JdbcNativeDemoUsageRows(source,mapper,authority,mutation);generations=new JdbcNativeDemoGenerationStore(source,mapper,clock,ZoneOffset.UTC);resolver=new NativeDemoGenerationResolver(generations,rows,com.tiny.platform.testsupport.OperationConfigurationFixture.load());
  var current=new com.tiny.platform.core.oauth.security.pbac.JdbcDelegationCurrentAuthority(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(source,ZoneOffset.UTC),security,policies,registry,List.of(resolver),new com.tiny.platform.core.oauth.security.pbac.WorkloadCredentialAuthenticator(Map.of("demo-generator",secret)),mapper,clock,ZoneOffset.UTC,decision);
  delegations=new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcDelegationAuthority(source,current,clock,ZoneOffset.UTC);
  cleanup=new JdbcNativeDemoGenerationCleanup(source,manager,generations,new com.tiny.platform.core.oauth.security.pbac.WorkloadCredentialAuthenticator(Map.of("demo-generator",secret)),policies,registry,clock,ZoneOffset.UTC,decision,value->{if(mutationDown.get())throw new IllegalStateException("Owned technical audit down");jdbc.update("INSERT INTO owned_demo_generation_audit(kind,payload) VALUES('TECHNICAL_CLEANUP',?)",mapper.writeValueAsString(value));});
  submission=new JdbcNativeDemoGenerationSubmission(generations,rows,resolver,delegations,mapper,mutation);worker=new JdbcNativeDemoGenerationWorker(generations,resolver,authority,rows,delegations,manager,mutation,new JdbcNativeDemoGenerationPublication(source, rows));
 }
 NativeDemoUsageCommands.GenerationSubmitted submit(int count){var command=new NativeDemoUsageCommands.Generate(UUID.randomUUID(),LocalDate.of(2026,10,9),count>2000?count/2000:1,count>2000?2000:count,"OWNED");var prepared=authority.execute(Set.of("generate","create"),context->submission.prepareHeld(context,command));return authority.execute(Set.of("generate","create"),context->submission.commitHeld(context,prepared));}
 @Test void actualOriginalGenerationClaimsEveryCreateAndPublishesOnlyCompleteCurrentEpoch(){var result=submit(2);UUID owner=UUID.randomUUID();var claimed=worker.claim(result.jobId(),owner);var staged=worker.batch(result.jobId(),owner,claimed.epoch());assertEquals(2,staged.staged());assertEquals(0,rows.list(Map.of(),0,10).total());var published=worker.publish(result.jobId(),owner,claimed.epoch());assertEquals("PUBLISHED",published.status());assertEquals(2,rows.list(Map.of(),0,10).total());assertEquals(result.authorityUntil(),published.authorityUntil());}
 @Test void documentReviewUsesActualTransitionsAndFiltersOutOpenControl() {
  var generation = submit(2);
  UUID workerId = UUID.randomUUID();
  var claim = worker.claim(generation.jobId(),workerId);
  worker.batch(generation.jobId(),workerId,claim.epoch());
  worker.publish(generation.jobId(),workerId,claim.epoch());
  var fixture = rows.list(Map.of("productCode","OWNED","documentStatus","OPEN"),0,10).rows();
  assertEquals(2,fixture.size());
  String id = fixture.getFirst().id();
  String control = fixture.getLast().id();
  try (var engine = new com.tiny.platform.boot.DemoUsageApprovalWorkflowTest.EngineFixture(source,"11",rows)) {
   var confirmations = new JdbcNativeDemoConfirmation(authority,rows,
       new JdbcNativeDemoPreparedCommands(source,new ObjectMapper(),clock,ZoneOffset.UTC),submission,engine.workflow);

   documentTransition(confirmations,7,id,"1","SUBMIT",null);
   assertThrows(AccessDeniedException.class, () -> documentTransition(confirmations,7,id,"2","APPROVE",null));
   assertThrows(AccessDeniedException.class, () -> rows.readForEdit(id));
   assertThrows(AccessDeniedException.class,
       () -> rows.delete(new NativeDemoUsageCommands.Delete(UUID.randomUUID(),id,"2")));

   original(null);
   assertThrows(AccessDeniedException.class, () -> rows.read(id));

   original(11L);
   var pending = rows.read(id).orElseThrow().documentHistory().getFirst().workflowInstanceId();
   assertThrows(RuntimeException.class, () -> engine.claim(pending,7));
   original(8L,11L,Duration.ofMinutes(5));
   assertThrows(AccessDeniedException.class, () -> documentTransition(confirmations,8,id,"2","APPROVE",null));
   engine.complete(pending,8,"rejected","请核对数量");

   original(11L);
   assertEquals("请核对数量",rows.read(id).orElseThrow().documentHistory().getFirst().reason());
   documentTransition(confirmations,7,id,"3","SUBMIT",null);
   documentTransition(confirmations,7,id,"4","WITHDRAW",null);
   documentTransition(confirmations,7,id,"5","SUBMIT",null);
   var last = rows.read(id).orElseThrow().documentHistory().getFirst().workflowInstanceId();
   engine.complete(last,8,"approved",null);
   original(11L);
   var approved = rows.list(Map.of("productCode","OWNED","documentStatus","APPROVED"),0,10);
   assertEquals(1,approved.total());
   assertEquals(List.of(id),approved.rows().stream().map(NativeDemoUsageCommands.Row::id).toList());
   assertEquals(DemoUsageDocument.Status.OPEN,rows.read(control).orElseThrow().documentStatus());
   var detail = rows.read(id).orElseThrow();
   assertEquals("OK",detail.definition().get("status"));
   assertEquals(List.of("8","7","7","7","8","7"),detail.documentHistory().stream()
       .map(DemoUsageDocument.Event::actorId).toList());
   assertThrows(AccessDeniedException.class, () -> rows.readForEdit(id));
   var events = detail.documentHistory();
   assertEquals(events.get(0).workflowInstanceId(),events.get(1).workflowInstanceId());
   assertNotEquals(events.get(1).workflowInstanceId(),events.get(2).workflowInstanceId());
  }
 }

 private void documentTransition(JdbcNativeDemoConfirmation confirmations,long actor,String id,
                                 String revision,String transition,String reason) {
  var command = UUID.randomUUID();
  var input = new LinkedHashMap<String,Object>(Map.of("id",id,"expectedRevision",revision,"transition",transition));
  if (reason != null) input.put("reason",reason);
  var prepared = confirmations.prepare(new NativeDemoUsageConfirmation.Intent(command,"update",input,
      new NativeDemoUsageConfirmation.Expected(Long.toString(actor),"TENANT","11")));
  var commit = new NativeDemoUsageConfirmation.Commit(prepared.previewId(),command);
  var receipt = confirmations.commit("update",commit);
  assertEquals(Long.toString(Long.parseLong(revision)+1),receipt.mutation().resultRevision());
  assertEquals(receipt,confirmations.commit("update",commit));
 }

 @Test void blockedBeforeClaimResumesWithOriginalDelegationAndPublishes() throws Exception {
  var submitted=submit(1);
  String id=submitted.jobId().toString();
  var before=generations.routingHint(submitted.jobId());
  String proofQuery="SELECT source_proof,authenticated_until,expires_at,token_security_version,token_not_before FROM pbac_delegation WHERE id=?";
  var proof=jdbc.queryForMap(proofQuery,before.delegation().toString());
  var originalPolicy=policies.readActive();
  var action=com.tiny.platform.testsupport.OperationConfigurationFixture.load()
      .requireExecutionPoints(Set.of("demo.usage.native.tenant.generate")).action();
  var rules=new ArrayList<>(originalPolicy.policies());
  rules.add(new PolicyModel.Policy("owned-single-generation-deny",new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"11"),
      action,"native-demo-usage-dataset",PolicyModel.Effect.DENY,
      new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"id"),new PolicyModel.Text(id)),Set.of()));
  policies.bootstrapIsolatedValidation(originalPolicy.epoch(),new PolicyRelease(originalPolicy.epoch()+1,rules,originalPolicy.platformConstraints()),"owned-block-before-claim");

  var manager=new DataSourceTransactionManager(source);
  var diagnostics=new NativeDemoDispatchDiagnostics(source,manager,clock,ZoneOffset.UTC);
  var queued=new ArrayDeque<Runnable>();
  var lifecycle=new NativeDemoGenerationLifecycle(source,worker,cleanup,queued::add,clock,ZoneOffset.UTC,diagnostics);
  lifecycle.poll();
  assertEquals(1,queued.size(),"One exact generation reached the real worker");
  try(var executor=java.util.concurrent.Executors.newSingleThreadExecutor()){
   executor.submit(queued.remove()).get(20,java.util.concurrent.TimeUnit.SECONDS);
  }
  assertEquals("PENDING",generations.routingHint(submitted.jobId()).status());
  String dispatchQuery="SELECT dispatch_state,dispatch_reason,dispatch_revision,dispatch_attempts,dispatch_next_at,lease_token,lease_owner FROM native_demo_usage_generation WHERE id=?";
  var blocked=jdbc.queryForMap(dispatchQuery,id);
  assertEquals("BLOCKED",blocked.get("dispatch_state"));
  assertEquals("ORIGINAL_AUTHORIZATION_REJECTED",blocked.get("dispatch_reason"));
  assertEquals(1L,((Number)blocked.get("dispatch_attempts")).longValue());
  assertEquals(0L,((Number)blocked.get("lease_token")).longValue());
  assertNull(blocked.get("lease_owner"));assertNull(blocked.get("dispatch_next_at"));
  assertTrue(clock.instant().isBefore(before.authorityUntil()));
  for(int scan=0;scan<3;scan++) lifecycle.poll();
  assertTrue(queued.isEmpty());
  assertEquals(blocked,jdbc.queryForMap(dispatchQuery,id));

  policies.bootstrapIsolatedValidation(originalPolicy.epoch()+1,new PolicyRelease(originalPolicy.epoch()+2,originalPolicy.policies(),originalPolicy.platformConstraints()),"owned-remove-exact-deny");
  lifecycle.poll();assertTrue(queued.isEmpty(),"Removing the policy rejection must not restart the task");
  var controller=new NativeDemoGenerationRetryController(new JdbcNativeDemoGenerationRetry(source,authority,generations,resolver,delegations,clock));
  var command=UUID.randomUUID();
  var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller).build();
  String body=new ObjectMapper().writeValueAsString(new NativeDemoGenerationRetryController.Request(command.toString(),Long.toString(before.revision()),blocked.get("dispatch_revision").toString()));
  var response=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/demo/export-usage/generate/{jobId}/retry",id)
      .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse();
  assertEquals(200,response.getStatus(),response.getContentAsString());
  assertEquals("READY",new ObjectMapper().readTree(response.getContentAsString()).path("dispatchState").asText());
  assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM native_demo_generation_retry_receipt WHERE command_id=? AND generation_id=? AND delegation_id=? AND before_dispatch_revision=1 AND after_dispatch_revision=2",Integer.class,command.toString(),id,before.delegation().toString()));
  var ready=generations.routingHint(submitted.jobId());
  assertEquals(before.delegation(),ready.delegation());
  assertEquals(before.authorityUntil(),ready.authorityUntil());
  lifecycle.poll();assertEquals(1,queued.size());
  try(var executor=java.util.concurrent.Executors.newSingleThreadExecutor()){
   executor.submit(queued.remove()).get(20,java.util.concurrent.TimeUnit.SECONDS);
  }
  var published=generations.routingHint(submitted.jobId());
  assertEquals("PUBLISHED",published.status());
  assertEquals(before.delegation(),published.delegation());
  assertEquals(before.authorityUntil(),published.authorityUntil());
  assertEquals(proof,jdbc.queryForMap(proofQuery,before.delegation().toString()));
  assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM demo_export_usage WHERE generation_id=? AND id=?",Integer.class,id,before.plan().rowId(0)));
  assertEquals(1,rows.list(Map.of(),0,10).total());
 }
 @Test void actualTenThousandGeneratedRowsPublishWithinOriginalRecentAuthority(){long started=System.nanoTime();var result=submit(10000);UUID owner=UUID.randomUUID();var state=worker.claim(result.jobId(),owner);while(state.staged()<state.plan().expectedRows())state=worker.batch(result.jobId(),owner,state.epoch());state=worker.publish(result.jobId(),owner,state.epoch());assertEquals("PUBLISHED",state.status());assertEquals(10000,rows.list(Map.of(),0,10).total());assertEquals(result.authorityUntil(),state.authorityUntil());assertEquals(10000,jdbc.queryForObject("SELECT COUNT(*) FROM owned_demo_generation_audit WHERE kind='generate-row'",Integer.class));System.out.println("NATIVE_DEMO_GENERATION_CAPACITY rows=10000 outcome=COMMITTED elapsed_ms="+java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started));}
 @org.junit.jupiter.params.ParameterizedTest
 @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
 void platformGenerationPublishesWithGenerateOnlyAndServerProductCode(boolean untilRevoked) {
  var freshness = com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults();
  original(null, freshness.authentication());
  assertEquals(1, jdbc.update("DELETE rp FROM role_permission rp JOIN permission p ON p.id=rp.permission_id "
      + "WHERE rp.role_id=900002 AND p.permission_code='platform:demo:usage:create'"));
  String digest = jdbc.queryForObject("SELECT credential_digest FROM pbac_workload_principal WHERE principal_id='demo-generator'", String.class);
  com.tiny.platform.boot.pbac.WorkloadSourceFixture.revokeCurrent(jdbc, "demo-generator", clock.instant());
  com.tiny.platform.boot.pbac.WorkloadSourceFixture.install(jdbc, "demo-generator", digest, List.of(
      new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcWorkloadSourceStore.Grant(0, "PLATFORM", null,
          "platform:demo:usage:generate", "native-demo-usage-dataset",
          "{\"kind\":\"equal\",\"attribute\":{\"namespace\":\"RESOURCE\",\"name\":\"tenantId\"},\"expected\":{\"kind\":\"text\",\"value\":\"PLATFORM\"}}")),
      clock.instant().minusSeconds(60), untilRevoked ? null : clock.instant().plusSeconds(3600));
  assertThrows(AccessDeniedException.class, () -> authority.execute(Set.of("create"), context -> null));

  UUID commandId = UUID.randomUUID();
  var intent = new NativeDemoUsageConfirmation.Intent(commandId, "generate",
      Map.of("firstDate","2026-10-09","days",1,"rowsPerDay",33),
      new NativeDemoUsageConfirmation.Expected("7","PLATFORM",null));
  var confirmation = new JdbcNativeDemoConfirmation(authority, rows,
      new JdbcNativeDemoPreparedCommands(source, new ObjectMapper(), clock, ZoneOffset.UTC), submission);
  var prepared = confirmation.prepare(intent);
  assertEquals("DEMO-" + commandId, prepared.generationPlan().productCode());
  assertEquals(prepared, confirmation.generationReservation(commandId).preparation());
  var submitted = confirmation.commit("generate",
      new NativeDemoUsageConfirmation.Commit(prepared.previewId(), commandId)).generation();

  UUID owner = UUID.randomUUID();
  var state = worker.claim(submitted.jobId(), owner);
  assertTrue(state.generateOnly());
  state = worker.batch(state.id(), owner, state.epoch());
  state = worker.batch(state.id(), owner, state.epoch());
  assertEquals(33, state.staged());
  assertEquals(0, rows.list(Map.of("productCode", "DEMO-" + commandId),0,10).total());
  var published = worker.publish(state.id(), owner, state.epoch());
  assertEquals("PUBLISHED", published.status());
  assertEquals(submitted.authorityUntil(), published.authorityUntil());
  assertEquals(33, rows.list(Map.of("productCode", "DEMO-" + commandId),0,10).total());
  assertThrows(AccessDeniedException.class, () -> authority.execute(Set.of("create"), context -> null));
 }
 @Test void explicitHundredThousandRowTargetPublishesOneAuditedPlatformJob() {
  var freshness = com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults();
  original(null, freshness.authentication());
  var initial = VerifiedCredentialContext.current();
  var admission = new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcCredentialAuthenticationAcceptance(source, clock, ZoneOffset.UTC);
  var admitted = admission.acceptFresh(initial.originalFactors(), new ActiveScopeCredentialAcceptance.Target("PLATFORM", null, null), initial.authenticationUntil());
  assertEquals(initial, admitted);
  int targetRows = 100_000;
  String product = "OWNED_GENERATION_100K";
  UUID commandId = UUID.randomUUID();
  var intent = new NativeDemoUsageConfirmation.Intent(commandId, "generate", Map.of("firstDate", "2026-10-09",
      "days", 7, "rowsPerDay", 2000, "productCode", product, "targetRows", targetRows), new NativeDemoUsageConfirmation.Expected("7", "PLATFORM", null));
  var confirmation = new JdbcNativeDemoConfirmation(authority, rows,
      new JdbcNativeDemoPreparedCommands(source, new ObjectMapper(), clock, ZoneOffset.UTC), submission);
  long started = System.nanoTime();
  var prepared = confirmation.prepare(intent);
  var original = confirmation.generationReservation(commandId);
  assertEquals(prepared, original.preparation());
  var submitted = confirmation.commit("generate", new NativeDemoUsageConfirmation.Commit(prepared.previewId(), commandId)).generation();
  assertEquals(targetRows, submitted.expectedRows());
  UUID jobId = submitted.jobId();
  UUID workerId = UUID.randomUUID();
  var state = worker.claim(jobId, workerId);
  assertEquals(commandId, state.command());
  assertEquals("PLATFORM", state.scope());
  assertNull(state.scopeId());
  assertEquals(targetRows, state.plan().expectedRows());
  assertEquals(product, state.plan().productCode());
  assertFalse(submitted.authorityUntil().isAfter(admitted.authorityUntil()));
  System.out.printf("NATIVE_DEMO_AUTH original_window_seconds=%d sensitive_totp_seconds=%d task_until=%s%n",
      freshness.authentication().toSeconds(), freshness.sensitiveTotp().toSeconds(), submitted.authorityUntil());
  while (state.staged() < targetRows) {
   long before = state.staged();
   try {
    state = worker.batch(jobId, workerId, state.epoch());
   } catch (RuntimeException failure) {
    var stopped = generations.routingHint(jobId);
    System.out.printf("NATIVE_DEMO_GENERATION_STOPPED job=%s status=%s staged=%d cutoff=%s observed=%s%n",
        jobId, stopped.status(), stopped.staged(), stopped.authorityUntil(), clock.instant());
    throw failure;
   }
   assertTrue(state.staged() > before && state.staged() <= targetRows);
   if (state.staged() / 10_000 != before / 10_000) {
    System.out.printf("NATIVE_DEMO_GENERATION_PROGRESS job=%s staged=%d elapsed_ms=%d%n",
        jobId, state.staged(), java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
   }
  }
  assertEquals(0, rows.list(Map.of("productCode", product), 0, 10).total());
  worker.publish(jobId, workerId, state.epoch());
  var published = generations.routingHint(jobId);
  assertEquals("PUBLISHED", published.status());
  assertEquals(targetRows, published.staged());
  assertEquals(submitted.authorityUntil(), published.authorityUntil());
  assertEquals(targetRows, rows.list(Map.of("productCode", product), 0, 10).total());
  assertEquals(targetRows, jdbc.queryForObject("""
      SELECT COUNT(*) FROM demo_export_usage
      WHERE generation_id=? AND tenant_id IS NULL AND product_code=? AND id BETWEEN ? AND ?
      """, Integer.class, jobId.toString(), product, state.plan().rowId(0), state.plan().lastId()));
  var audit = jdbc.queryForMap("""
      SELECT COUNT(*) AS total, COUNT(DISTINCT JSON_UNQUOTE(JSON_EXTRACT(payload, '$.ids[0]'))) AS distinct_row_ids
      FROM owned_demo_generation_audit WHERE kind='generate-row'
      AND JSON_UNQUOTE(JSON_EXTRACT(payload, '$.generationId'))=?
      """, jobId.toString());
  assertEquals(targetRows, ((Number) audit.get("total")).intValue());
  assertEquals(targetRows, ((Number) audit.get("distinct_row_ids")).intValue());
  System.out.printf("NATIVE_DEMO_GENERATION_CAPACITY rows=%d job=%s outcome=PUBLISHED elapsed_ms=%d%n",
      targetRows, jobId, java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
 }
 @Test void currentCreatePolicyMustCoverEveryActualRowAtFinalPublication(){var result=submit(2);UUID owner=UUID.randomUUID();var state=worker.claim(result.jobId(),owner);state=worker.batch(result.jobId(),owner,state.epoch());long first=state.plan().rowId(0);var rules=new ArrayList<PolicyModel.Policy>();for(var operation:ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-demo-usage"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()){boolean platform=operation.action().startsWith("platform:");var condition=operation.action().equals(((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((false)) + "|" + String.valueOf(("create"))){case "false|list" -> Set.of("demo.usage.native.tenant.list"); case "false|read" -> Set.of("demo.usage.native.tenant.read"); case "false|delete" -> Set.of("demo.usage.native.tenant.delete","demo.usage.native.tenant.delete.commit","demo.usage.native.tenant.delete.prepare"); case "false|generate" -> Set.of("demo.usage.native.tenant.generate","demo.usage.native.tenant.generate.commit","demo.usage.native.tenant.generate.prepare","demo.usage.native.tenant.generate.status"); case "false|update" -> Set.of("demo.usage.native.tenant.update","demo.usage.native.tenant.update.commit","demo.usage.native.tenant.update.prepare"); case "false|create" -> Set.of("demo.usage.native.tenant.create","demo.usage.native.tenant.create.commit","demo.usage.native.tenant.create.prepare"); case "false|clear" -> Set.of("demo.usage.native.tenant.clear","demo.usage.native.tenant.clear.commit","demo.usage.native.tenant.clear.prepare"); case "true|list" -> Set.of("demo.usage.native.platform.list"); case "true|read" -> Set.of("demo.usage.native.platform.read"); case "true|delete" -> Set.of("demo.usage.native.platform.delete","demo.usage.native.platform.delete.commit","demo.usage.native.platform.delete.prepare"); case "true|generate" -> Set.of("demo.usage.native.platform.generate","demo.usage.native.platform.generate.commit","demo.usage.native.platform.generate.prepare","demo.usage.native.platform.generate.status"); case "true|update" -> Set.of("demo.usage.native.platform.update","demo.usage.native.platform.update.commit","demo.usage.native.platform.update.prepare"); case "true|create" -> Set.of("demo.usage.native.platform.create","demo.usage.native.platform.create.commit","demo.usage.native.platform.create.prepare"); case "true|clear" -> Set.of("demo.usage.native.platform.clear","demo.usage.native.platform.clear.commit","demo.usage.native.platform.clear.prepare"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()))?new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),new PolicyModel.Text(Long.toString(first))):new PolicyModel.Constant(true);rules.add(new PolicyModel.Policy("current-"+operation.action().replace(':','-'),new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":"11"),operation.action(),operation.resourceType(),PolicyModel.Effect.ALLOW,condition,Set.of()));}long head=jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1",Long.class);policies.bootstrapIsolatedValidation(head,new PolicyRelease(head+1,rules,List.of()),"owned-current-create-whole-plan");long epoch=state.epoch();assertThrows(AccessDeniedException.class,()->worker.publish(result.jobId(),owner,epoch));assertEquals("RUNNING",jdbc.queryForObject("SELECT status FROM native_demo_usage_generation WHERE id=?",String.class,result.jobId().toString()));assertEquals(0,rows.list(Map.of(),0,10).total());}
 @Test void originalAssignmentRevocationAndReplacementCannotClaimPreparedGeneration(){var result=submit(2);jdbc.update("DELETE FROM role_assignment WHERE principal_type='USER' AND principal_id=7 AND role_id=900001");jdbc.update("INSERT INTO role_assignment(principal_type,principal_id,role_id,tenant_id,scope_type,scope_id,status,start_time,end_time,granted_at,updated_at) VALUES('USER',7,900001,11,'TENANT',11,'ACTIVE','2000-01-01','2099-01-01',NOW(),NOW())");assertThrows(AccessDeniedException.class,()->worker.claim(result.jobId(),UUID.randomUUID()));assertEquals("PENDING",jdbc.queryForObject("SELECT status FROM native_demo_usage_generation WHERE id=?",String.class,result.jobId().toString()));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM demo_export_usage WHERE generation_id=?",Integer.class,result.jobId().toString()));}
 @Test void perRowMandatoryAuditFailureRollsBackAllRowsAndCheckpoint(){var result=submit(2);UUID owner=UUID.randomUUID();var claimed=worker.claim(result.jobId(),owner);mutationDown.set(true);assertThrows(IllegalStateException.class,()->worker.batch(result.jobId(),owner,claimed.epoch()));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM demo_export_usage WHERE generation_id=?",Integer.class,result.jobId().toString()));assertEquals(0,jdbc.queryForObject("SELECT staged_rows FROM native_demo_usage_generation WHERE id=?",Integer.class,result.jobId().toString()));}

 JdbcNativeDemoGenerationStore.State terminalPrivate(){var submitted=submit(2);UUID owner=UUID.randomUUID();var state=worker.claim(submitted.jobId(),owner);state=worker.batch(submitted.jobId(),owner,state.epoch());var held=state;var tx=new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(source));tx.execute(status->{generations.fail(generations.lock(held.id()),false);return null;});return state;}
 @Test void independentTerminalCleanupSurvivesUserSourceRevocationWithoutMintingRequest(){var state=terminalPrivate();jdbc.update("DELETE FROM role_assignment WHERE principal_type='USER' AND principal_id=7 AND role_id=900001");assertEquals(2,cleanup.cleanup(state.id(),state.owner(),state.epoch()));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM demo_export_usage WHERE generation_id=?",Integer.class,state.id().toString()));assertEquals("FAILED",jdbc.queryForObject("SELECT status FROM native_demo_usage_generation WHERE id=?",String.class,state.id().toString()));}
 @Test void independentCleanupRejectsRevokedServiceAndWrongPhysicalEpoch(){var state=terminalPrivate();assertThrows(AccessDeniedException.class,()->cleanup.cleanup(state.id(),state.owner(),state.epoch()+1));com.tiny.platform.boot.pbac.WorkloadSourceFixture.revokeCurrent(jdbc,"demo-generator",clock.instant());assertThrows(AccessDeniedException.class,()->cleanup.cleanup(state.id(),state.owner(),state.epoch()));assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM demo_export_usage WHERE generation_id=?",Integer.class,state.id().toString()));}
 @Test void independentCleanupMandatoryAuditFailureRollsBackPhysicalDeletion(){var state=terminalPrivate();mutationDown.set(true);assertThrows(IllegalStateException.class,()->cleanup.cleanup(state.id(),state.owner(),state.epoch()));assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM demo_export_usage WHERE generation_id=?",Integer.class,state.id().toString()));mutationDown.set(false);assertEquals(2,cleanup.cleanup(state.id(),state.owner(),state.epoch()));}
 @Test void independentCleanupNeverDeletesPublishedRows(){var result=submit(2);UUID owner=UUID.randomUUID();var state=worker.claim(result.jobId(),owner);state=worker.batch(result.jobId(),owner,state.epoch());state=worker.publish(result.jobId(),owner,state.epoch());var published=state;assertThrows(AccessDeniedException.class,()->cleanup.cleanup(published.id(),published.owner(),published.epoch()));assertEquals(2,rows.list(Map.of(),0,10).total());}

 @Test void independentFailRequiresItsOwnGrantAndAllowsCleanupAfterUserRevocation(){var result=submit(2);UUID owner=UUID.randomUUID();var state=worker.claim(result.jobId(),owner);state=worker.batch(result.jobId(),owner,state.epoch());jdbc.update("DELETE FROM role_assignment WHERE principal_type='USER' AND principal_id=7 AND role_id=900001");com.tiny.platform.boot.pbac.WorkloadSourceFixture.replaceCurrent(jdbc,"demo-generator",java.util.Map.of(),((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((false))){case "false" -> Set.of("demo.generation.technical.tenant.cleanup"); case "true" -> Set.of("demo.generation.technical.platform.cleanup"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),clock.instant());cleanup.fail(state.id(),owner,state.epoch());assertEquals("FAILED",jdbc.queryForObject("SELECT status FROM native_demo_usage_generation WHERE id=?",String.class,state.id().toString()));var own=state;assertThrows(AccessDeniedException.class,()->cleanup.cleanup(own.id(),owner,own.epoch()));assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM demo_export_usage WHERE generation_id=?",Integer.class,state.id().toString()));}
 @Test void independentQueuedExpiryRequiresOriginalAbsoluteDeadlineAndNeverExpiresLivePending()throws Exception{var stamp=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();var finite=clock.instant().plusSeconds(2);requestScope.close();requestScope=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.bind(new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot(stamp.subjectId(),stamp.tenantId(),stamp.scopeType(),stamp.scopeId(),stamp.tokenSecurityVersion(),stamp.tokenNotBefore(),finite,finite,stamp.originalFactors(),com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Kind.REQUEST));var submitted=submit(2);assertThrows(AccessDeniedException.class,()->cleanup.expire(submitted.jobId()));Thread.sleep(2100);cleanup.expire(submitted.jobId());assertEquals("EXPIRED",jdbc.queryForObject("SELECT status FROM native_demo_usage_generation WHERE id=?",String.class,submitted.jobId().toString()));assertEquals(0,jdbc.queryForObject("SELECT lease_token FROM native_demo_usage_generation WHERE id=?",Integer.class,submitted.jobId().toString()));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM demo_export_usage WHERE generation_id=?",Integer.class,submitted.jobId().toString()));assertThrows(AccessDeniedException.class,()->cleanup.expire(submitted.jobId()));}
}
