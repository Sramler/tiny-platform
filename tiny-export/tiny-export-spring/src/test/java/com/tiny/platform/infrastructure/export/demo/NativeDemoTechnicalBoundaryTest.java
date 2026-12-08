package com.tiny.platform.infrastructure.export.demo;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.application.port.RegisteredWorkloadCredentialVerifier;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Production technical command and PEP with an isolated JDBC response fixture; no physical database. */
class NativeDemoTechnicalBoundaryTest {
 @ParameterizedTest @CsvSource({"true,fail","true,expire","false,fail","false,expire","true,cleanup","false,cleanup"})
 void actualTechnicalCommandRequiresExactScopeObjectAndCurrentWorkloadSource(boolean platform,String verb) throws Exception {
  run(platform,verb,"match",true);run(platform,verb,"other-object",false);
  run(platform,verb,"revoked",false);run(platform,verb,"deny",false);
  if (verb.equals("cleanup")) run(platform, verb, "different-physical-epoch", false);
 }
 @ParameterizedTest @CsvSource({"true,fail","true,expire","false,fail","false,expire","true,cleanup","false,cleanup"})
 void explicitRecoveryReusesActualTechnicalPdpAndNeverExecutesCleanup(boolean platform,String verb)throws Exception {
  run(platform,verb,"match",true,true);run(platform,verb,"other-object",false,true);run(platform,verb,"revoked",false,true);run(platform,verb,"deny",false,true);
 }
 private void run(boolean platform,String verb,String scenario,boolean allowed) throws Exception {run(platform,verb,scenario,allowed,false);}
 private void run(boolean platform,String verb,String scenario,boolean allowed,boolean recovery) throws Exception {
  Instant now=Instant.parse("2026-11-05T00:00:00Z");UUID id=UUID.randomUUID(),owner=UUID.randomUUID(),delegation=UUID.randomUUID();
  boolean expiry=verb.equals("expire");Instant originalUntil=expiry?now.minusSeconds(1):now.plusSeconds(60);
  var state=new JdbcNativeDemoGenerationStore.State(id,UUID.randomUUID(),7,platform?"PLATFORM":"TENANT",platform?null:11L,"a".repeat(64),"b".repeat(64),null,0,expiry?"PENDING":verb.equals("cleanup")?"FAILED":"RUNNING",1,delegation,originalUntil,expiry?null:owner,expiry?0:1,now.minusSeconds(1));
  var registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();String point="demo.generation.technical."+(platform?"platform":"tenant")+"."+verb;
  var operation=registry.requireExecutionPoint(point);var scope=new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":"11");
  var policies=List.of(new PolicyModel.Policy("policy",scope,operation.action(),operation.resourceType(),scenario.equals("deny")?PolicyModel.Effect.DENY:PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
  var release=mock(JdbcPolicyReleaseStore.class);
  var policyRelease=new PolicyRelease(1,policies,List.of());
  var validated=mock(JdbcPolicyReleaseStore.ValidatedRelease.class);
  when(validated.release()).thenReturn(policyRelease);
  when(validated.bundle()).thenReturn(policyRelease.compile(registry,Set.of()));
  when(release.readValidatedActiveForExecution(registry,Set.of())).thenReturn(validated);
  var store=mock(JdbcNativeDemoGenerationStore.class);when(store.lock(id)).thenReturn(state);when(store.routingHint(id)).thenReturn(state);
  var dataSource=mock(DataSource.class);var connection=mock(java.sql.Connection.class);
  when(dataSource.getConnection()).thenReturn(connection);when(connection.getAutoCommit()).thenReturn(true);
  when(connection.getTransactionIsolation()).thenReturn(java.sql.Connection.TRANSACTION_READ_COMMITTED);
  var manager=new org.springframework.jdbc.datasource.DataSourceTransactionManager(dataSource);
  String wanted=scenario.equals("other-object")?UUID.randomUUID().toString():id.toString();
  String condition=new String(new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec().encodeCondition(new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"id"),new PolicyModel.Text(wanted))),java.nio.charset.StandardCharsets.UTF_8);
  var definition=new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcWorkloadSourceStore.Grant(0,platform?"PLATFORM":"TENANT",platform?null:11L,operation.action(),operation.resourceType(),condition);
  var proof=new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcWorkloadSourceStore.Proof(UUID.randomUUID().toString(),"demo-generator",1,"0".repeat(64),"1".repeat(64),now.minusSeconds(60),now.plusSeconds(60),UUID.randomUUID().toString());
  String hash=com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcWorkloadSourceStore.definitionSha256(proof,List.of(definition));
  var audit=new ArrayList<PbacExecutionService.AuditRecord>();var mutation=new ArrayList<JdbcNativeDemoGenerationCleanup.Mutation>();
  try(var sql=mockConstruction(JdbcTemplate.class,withSettings().defaultAnswer(call->{
   String method=call.getMethod().getName();Object[] args=call.getArguments();String query=args.length>0&&args[0] instanceof String?(String)args[0]:"";
   if(method.equals("queryForList")) {
    assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
    assertEquals(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ,TransactionSynchronizationManager.getCurrentTransactionIsolationLevel());
    assertTrue(org.springframework.jdbc.datasource.DataSourceUtils.isConnectionTransactional(connection,dataSource));
    if(query.contains("FROM pbac_workload_source_head"))return List.of(Map.of("current_source_id",proof.sourceId(),"current_generation",1L));
    if(query.contains("FROM pbac_workload_source WHERE")){
     var row=new HashMap<String,Object>();row.put("source_id",proof.sourceId());row.put("principal_id",proof.principalId());row.put("generation",1L);row.put("credential_digest",proof.credentialDigest());row.put("starts_at",LocalDateTime.ofInstant(proof.startsAt(),ZoneOffset.UTC));row.put("ends_at",LocalDateTime.ofInstant(proof.endsAt(),ZoneOffset.UTC));row.put("status",scenario.equals("revoked")?"REVOKED":"ACTIVE");row.put("revision",scenario.equals("revoked")?2L:1L);row.put("approval_receipt_id",proof.approvalReceiptId());row.put("definition_sha256",hash);return List.of(row);
    }
    if(query.contains("FROM pbac_workload_source_approval_receipt"))return List.of(Map.of("source_id",proof.sourceId(),"definition_sha256",hash,"proposer_id",1481L,"approver_id",3289L));
    if(query.contains("SELECT id FROM demo_export_usage")) {
     return scenario.equals("different-physical-epoch") && !query.contains("generation_lease_token")
         ? List.of(1L) : List.of();
    }
    if(query.contains("pbac_delegation"))return List.of(Map.of("expires_at",LocalDateTime.ofInstant(originalUntil,ZoneOffset.UTC)));
    throw new AssertionError("Unexpected query: "+query);

   }
   if(method.equals("query") && query.contains("FROM pbac_workload_source_grant"))return List.of(definition);
   if(method.equals("queryForObject"))return 0L;
   if (method.equals("update")) {
    if (!recovery && (verb.equals("cleanup") || expiry)) {
     assertTrue(query.contains("cleanup_revision=cleanup_revision+1"));
     assertTrue(query.contains("cleanup_state='READY',cleanup_next_at=NULL,cleanup_reason=NULL,cleanup_attempts=0"));
    }
    return 1;
   }
   return RETURNS_DEFAULTS.answer(call);
  }))) {
   {
    var command=new JdbcNativeDemoGenerationCleanup(dataSource,manager,store,mock(RegisteredWorkloadCredentialVerifier.class),release,registry,Clock.fixed(now,ZoneOffset.UTC),ZoneOffset.UTC,audit::addAll,mutation::add);
    var recoveries=new ArrayList<NativeDemoCleanupRecoveryMaintenance.Result>();
    org.junit.jupiter.api.function.Executable execute=()->{if(recovery){command.recover(new NativeDemoCleanupRecovery.Command(UUID.randomUUID(),id,1,0,expiry?null:owner,expiry?0:1),()->{},now.plusSeconds(8),false,recoveries::add);return;}if(expiry)command.expire(id);else if(verb.equals("cleanup"))command.cleanup(id,owner,1);else command.fail(id,owner,1);};
    if(allowed){assertDoesNotThrow(execute);assertEquals(recovery?0:1,mutation.size());if(recovery)assertEquals(1,recoveries.size());assertEquals(PolicyModel.Outcome.ALLOW,audit.getFirst().decision().outcome());if(!recovery&&verb.equals("fail"))verify(store).fail(state,false);if(recovery){verify(store,never()).fail(any(),anyBoolean());verify(store,never()).requireCleanupReadyHeld(any());}else verify(store).requireCleanupReadyHeld(state);verify(store,never()).requireDispatchReadyHeld(any());}
    else {
     var failure=assertThrows(RuntimeException.class,execute);
     if (scenario.equals("different-physical-epoch")) assertTrue(NativeDemoDispatchDiagnostics.denied(failure));
     assertTrue(mutation.isEmpty());verify(store,never()).fail(any(),anyBoolean());verify(connection).rollback();
    }
    if(allowed)verify(connection).commit();
    assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
   }
  }
 }
}
