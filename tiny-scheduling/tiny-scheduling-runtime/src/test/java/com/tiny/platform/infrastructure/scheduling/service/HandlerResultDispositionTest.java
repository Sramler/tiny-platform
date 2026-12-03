package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.application.pbac.OperationVerification;
import com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPip;
import com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPort;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.port.PlatformRoleGrantReader;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import java.time.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import tools.jackson.databind.ObjectMapper;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Executes the real transaction callback and PDP; mocked JDBC checks fences, not real database concurrency. */
class HandlerResultDispositionTest {
 private static final UUID COMMAND=UUID.fromString("28204461-7b0f-44f3-8307-71a069122e73");
 private static final String DIGEST="a".repeat(64);
 private final ObjectMapper json=new ObjectMapper();
 private final OperationRegistry registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
 private final String point=com.tiny.platform.authorization.contracts.SchedulingOperationContracts.discardResultExecutionPoint(true);
 private final OperationRegistry.Operation operation=registry.requireExecutionPoint(point);
 private final Scope scope=new Scope(ScopeKind.PLATFORM,"platform");
 private TrustedRiskFactsPip.Scope riskBinding;
 private OperationVerification.Gate verification=(request,until)->until;
 private int verificationCalls;
 @BeforeEach void bindConfiguredVerification(){
  riskBinding=TrustedRiskFactsPip.bind(new TrustedRiskFactsPort(){
   public boolean supports(SubjectBinding binding){return false;}
   public Capture capture(SubjectBinding binding){throw new AssertionError("No trusted risk facts requested by this fixture");}
   public void guardPhase(Capture capture,Instant until){throw new AssertionError("No risk capture expected");}
   public Instant verifyOperation(PolicyModel.Request request,Instant until){
    verificationCalls++;assertEquals(operation.action(),request.action());assertEquals(operation.resourceType(),request.resourceType());
    assertEquals(new Text("916"),request.facts().get(new Attribute(Namespace.RESOURCE,"instanceId")));
    assertEquals(new Text("RESULT_DISCARDED_ISOLATED"),request.facts().get(new Attribute(Namespace.RESOURCE,"proposedState")));
    return verification.check(request,until);
   }
  });
 }
 @AfterEach void clean(){if(riskBinding!=null)riskBinding.close();SecurityContextHolder.clearContext();TenantContext.clear();}
 private OperationVerification.Required verificationRequired(){return new OperationVerification.Required(new OperationVerification.Requirement(operation.action(),"1",true,Set.of(OperationVerification.Method.PASSWORD),60));}
 private HandlerResultDispositionService.Request request(){return new HandlerResultDispositionService.Request(COMMAND,"DISCARD_RESULT",HandlerResultDispositionService.MODE,"0","acceptance reason","1","2","3",DIGEST);}
 private Map<String,Object> row(){
  var result=new HashMap<String,Object>();
  result.put("instance_id",916L);result.put("attempt_no",1);result.put("execution_epoch",2L);result.put("reconcile_revision",3L);
  result.put("handler_id","original-handler");result.put("phase","SUCCESS");result.put("result_digest",DIGEST);result.put("lease_digest","b".repeat(64));result.put("callback_digest","c".repeat(64));result.put("input_digest","d".repeat(64));result.put("authorization_lease","original-lease");
  result.put("original_execution_id","original-delegation");result.put("lease_delegation_id","original-delegation");result.put("lease_worker_id","original-worker");result.put("lease_epoch",4L);result.put("lease_input_hash","e".repeat(64));result.put("lease_workload","scheduling-worker");result.put("lease_until",123L);
  result.put("instance_status","RUNNING");result.put("execution_active",true);result.put("local_exited",true);result.put("consumed",false);result.put("task_id",860L);result.put("execution_subject_id",7L);return result;
 }
 @ParameterizedTest @ValueSource(strings={"attempt_no","execution_epoch","reconcile_revision","result_digest"})
 void staleSnapshotCannotProceed(String field){var row=row();row.put(field,field.equals("result_digest")?"f".repeat(64):100L);assertThrows(RuntimeException.class,()->HandlerResultDispositionService.requireExpected(row,request()));}
 @ParameterizedTest @ValueSource(strings={"consumed","local_exited","execution_active","phase","authorization_lease","input_digest","original_execution_id"})
 void noPhysicalReleaseCanBeInferredFromAnIneligibleResult(String field){var row=row();row.put(field,switch(field){case "consumed"->true;case "local_exited","execution_active"->false;case "phase"->"RUNNING";default->null;});assertThrows(RuntimeException.class,()->HandlerResultDispositionService.requireExpected(row,request()));}
 @Test void exactSnapshotIsEligibleWithoutPretendingLocalExitIsRemoteExit(){assertDoesNotThrow(()->HandlerResultDispositionService.requireExpected(row(),request()));}
 @Test void malformedOrPhysicalCommandCannotEnterResultDisposition(){for(var action:JobControlHandler.Action.values())assertThrows(IllegalArgumentException.class,()->new HandlerResultDispositionService.Request(COMMAND,action.name(),HandlerResultDispositionService.MODE,"0","reason","1","2","3",DIGEST));assertThrows(IllegalArgumentException.class,()->HandlerResultDispositionService.number("9223372036854775808",true));}
 @Test void physicalTerminationSourceCannotAuthorizeAdministrativeDisposition(){
  var physical=registry.requireExecutionPoint(JobControlHandler.Action.TERMINATE.executionPoint(true));
  var f=new Fixture(new Constant(true),physical.action());
  assertThrows(PbacExecutionService.AuthorizationRejected.class,()->f.service.discard(916L,null,request()));
  assertEquals(1,f.manager.rollbacks);assertTrue(f.committed.isEmpty());assertNull(f.receipt);assertEquals(0,verificationCalls);
 }
 @Test void unboundInternalCallCannotSkipConfiguredOperationVerification(){
  var f=new Fixture(new Constant(true));riskBinding.close();riskBinding=null;
  assertThrows(IllegalStateException.class,()->f.service.discard(916L,null,request()));
  verifyNoInteractions(f.jdbc,f.audit);assertEquals(0,f.manager.commits);assertEquals(0,f.manager.rollbacks);
 }
 @Test void explicitlyConfiguredVerificationBlocksAllowedDispositionBeforeReceipt(){
  var f=new Fixture(new Constant(true));verification=(request,until)->{throw verificationRequired();};
  var failure=assertThrows(OperationVerification.Required.class,()->f.service.discard(916L,null,request()));
  assertEquals(operation.action(),failure.requirement().action());assertEquals(1,verificationCalls);
  assertEquals(1,f.manager.rollbacks);assertTrue(f.pending.isEmpty());assertTrue(f.committed.isEmpty());assertNull(f.receipt);assertNull(f.preparedReceipt);
 }
 @Test void operationVerificationIsRecheckedBeforeCommittingTheReceipt(){
  var f=new Fixture(new Constant(true));verification=(request,until)->{if(f.preparedReceipt!=null)throw verificationRequired();return until;};
  assertThrows(OperationVerification.Required.class,()->f.service.discard(916L,null,request()));
  assertTrue(verificationCalls>1);assertEquals(1,f.manager.rollbacks);assertEquals(0,f.manager.commits);
  assertTrue(f.pending.isEmpty());assertTrue(f.committed.isEmpty());assertNull(f.receipt);assertNull(f.preparedReceipt);
 }
 @Test void separateDispositionDoesNotEvaluateOrRepairAnUnrelatedChainLimitedTerminationSource(){
  var f=new Fixture(new Constant(true));
  var physical=registry.requireExecutionPoint(JobControlHandler.Action.TERMINATE.executionPoint(true));
  var condition=new Not(new Equal(new Attribute(Namespace.RESOURCE,"chainId"),new Text("0")));
  var document=new String(new PolicyReleaseCodec().encodeCondition(condition),StandardCharsets.UTF_8);
  f.grants.add(new PlatformRoleGrantReader.GrantView(21,22,23,physical.action(),f.clock.now.minusSeconds(1),f.clock.now.plusSeconds(60),24,document));
  f.service.discard(916L,null,request());
  assertEquals(1,f.manager.commits);assertEquals(0,f.manager.rollbacks);assertFalse(f.row.containsKey("chain_id"));
  assertEquals(operation.action(),json.readTree(f.receipt).path("action").asText());
 }
 @Test void successfulDispositionOnlyWritesAdministrativeFenceAndAtomicReceipt(){
  var f=new Fixture(new Constant(true));f.service.discard(916L,null,request());
  assertEquals(1,f.manager.commits);assertEquals(0,f.manager.rollbacks);assertEquals(5,f.committed.size());
  var cas=f.committed.stream().filter(s->s.startsWith("UPDATE scheduling_handler_execution")).findFirst().orElseThrow();
  for(String key:List.of("h.instance_id=?","h.tenant_id <=> ?","h.attempt_no=?","h.execution_epoch=?","h.reconcile_revision=?","h.consumed=FALSE","h.local_exited=TRUE","h.phase=?","h.input_digest","h.result_json","h.authorization_lease","h.callback_hash","i.authorization_delegation_id=?","i.execution_active=TRUE","l.worker_id=?","l.epoch=?","l.workload_principal=?","l.valid_until_micros=?"))assertTrue(cas.contains(key),key);
  assertTrue(f.committed.stream().noneMatch(s->s.startsWith("UPDATE scheduling_task_instance")||s.contains("SET consumed=")||s.contains("SET phase='SUCCESS'")||s.contains("SET result_json=")||s.contains("SET execution_active=")));
  var receipt=json.readTree(f.receipt);assertFalse(receipt.path("physicalExitConfirmed").asBoolean());assertFalse(receipt.path("occupancyReleased").asBoolean());assertEquals("SUCCESS",receipt.path("original").path("phase").asText());assertEquals("RUNNING",receipt.path("original").path("instance_status").asText());
  assertEquals(operation.action(),receipt.path("action").asText());assertEquals("DISCARD_RESULT",receipt.path("request").path("action").asText());
  assertTrue(verificationCalls>=2,"Configured verification must run before effects and at commit");
  assertTrue(f.committed.stream().filter(s->s.startsWith("INSERT INTO scheduling_handler_control")).allMatch(s->s.contains("'DISCARD_RESULT','DRAFT'")&&!s.contains("'TERMINATE'")));
  verify(f.audit,times(2)).log(eq("PBAC_DECISION"),any(),any(),any(),any(),any(),any(),eq(point),any(),eq("ALLOW"),any());
 }
 @Test void dispositionLocksOnlyItsNormalizedScopeCommandAndResultKeys(){
  var f=new Fixture(new Constant(true));f.service.discard(916L,null,request());
  verify(f.jdbc).queryForList(argThat(sql->sql.contains("FORCE INDEX (uk_handler_control_command)")&&sql.contains("c.scope_id=? AND c.tenant_id <=> ? AND c.command_id=?")&&sql.endsWith("FOR UPDATE")),eq(0L),isNull(),eq(COMMAND.toString()));
  verify(f.jdbc).queryForList(argThat(sql->sql.contains("FORCE INDEX (uk_handler_result_disposition)")&&sql.contains("WHERE scope_id=? AND instance_id=? AND tenant_id <=> ? AND attempt_no=? AND execution_epoch=?")&&sql.endsWith("FOR UPDATE")),eq(0L),eq(916L),isNull(),eq(1),eq(2L));
  assertEquals(1,f.manager.commits);
 }
 @Test void administrativeReadReturnsExactSnapshotWithoutEnablingPhysicalControlOrWriting(){
  var f=new Fixture(new Constant(true));var summary=new HashMap<>(f.row);
  summary.remove("authorization_lease");summary.remove("input_digest");summary.put("has_authorization_lease",true);summary.put("has_input_digest",true);
  doReturn(List.of(summary)).when(f.jdbc).queryForList(startsWith("SELECT h.attempt_no"),eq(916L),isNull());
  doReturn(List.of(Map.of("id",9007199254740993L,"phase","NONE"))).when(f.jdbc).queryForList(startsWith("SELECT id,phase FROM scheduling_handler_control"),eq(916L),isNull(),eq(1));
  doReturn(DIGEST).when(f.jdbc).queryForObject(startsWith("SELECT SHA2"),eq(String.class),eq(916L),isNull(),eq(1),eq(2L));
  doReturn(true).when(f.jdbc).queryForObject(startsWith("SELECT execution_active"),eq(Boolean.class),eq(916L),isNull());
  var physical=HandlerControlService.Status.unavailable(false,"执行控制未启用");
  var result=f.service.status(916L,null,physical);
  assertFalse(result.enabled());assertFalse(result.supported());assertTrue(result.allowedActions().isEmpty());
  assertEquals("9007199254740993",result.version());assertEquals("2",result.executionEpoch());assertEquals(1,result.attemptNo());assertEquals("SUCCESS",result.executionPhase());
  assertTrue(result.pendingResult().eligible());assertTrue(result.pendingResult().occupancyRetained());assertEquals(DIGEST,result.pendingResult().resultDigest());assertEquals("3",result.pendingResult().reconcileRevision());
  assertEquals(operation.action(),result.pendingResult().requiredAction());
  assertTrue(f.pending.isEmpty());assertTrue(f.committed.isEmpty());verifyNoInteractions(f.audit);
  summary.put("has_authorization_lease",false);assertFalse(f.service.status(916L,null,physical).pendingResult().eligible());
 }
 @Test void noHandlerLedgerKeepsPhysicalUnavailableWithoutFabricatingDisposition(){
  var f=new Fixture(new Constant(true));var physical=HandlerControlService.Status.unavailable(false,"执行控制未启用");
  assertSame(physical,f.service.status(916L,null,physical));assertTrue(f.pending.isEmpty());verifyNoInteractions(f.audit);
 }
 @Test void missingChainFactRemainsUnknownAndCannotUseAChainLimitedSource(){
  var f=new Fixture(new Not(new Equal(new Attribute(Namespace.RESOURCE,"chainId"),new Text("0"))));
  assertThrows(PbacExecutionService.AuthorizationRejected.class,()->f.service.discard(916L,null,request()));assertEquals(1,f.manager.rollbacks);assertTrue(f.committed.isEmpty());assertNull(f.receipt);
 }
 @Test void sourceMissingCannotCreateReceipt(){var f=new Fixture(new Constant(true));f.sourceMissing=true;assertThrows(org.springframework.security.access.AccessDeniedException.class,()->f.service.discard(916L,null,request()));assertTrue(f.committed.isEmpty());assertTrue(f.pending.isEmpty());}
 @Test void casRaceRollsBackDraftReceiptAndAuditLog(){var f=new Fixture(new Constant(true));f.cas=0;assertThrows(RuntimeException.class,()->f.service.discard(916L,null,request()));assertEquals(1,f.manager.rollbacks);assertTrue(f.committed.isEmpty());assertNull(f.receipt);}
 @Test void commitRevalidationRejectsExpiryAndRollsBackReceipt(){var f=new Fixture(new Constant(true));f.expireBeforeCommit=true;assertThrows(PbacExecutionService.AuthorizationRejected.class,()->f.service.discard(916L,null,request()));assertEquals(1,f.manager.rollbacks);assertTrue(f.committed.isEmpty());assertNull(f.receipt);}
 @Test void replayRechecksCurrentAuthorityAndRejectsRevokedSource(){var f=new Fixture(new Constant(true));f.service.discard(916L,null,request());int writes=f.committed.size();f.prepareReplay();f.service.discard(916L,null,request());assertEquals(writes,f.committed.size());f.sourceMissing=true;assertThrows(org.springframework.security.access.AccessDeniedException.class,()->f.service.discard(916L,null,request()));assertEquals(writes,f.committed.size());}
 @Test void productionNullOmissionAllowsOnlyAnUnchangedStandaloneReceiptReplay(){
  var productionJson=tools.jackson.databind.json.JsonMapper.builder()
      .changeDefaultPropertyInclusion(ignored->com.fasterxml.jackson.annotation.JsonInclude.Value.construct(
          com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL,com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)).build();
  var f=new Fixture(new Constant(true));ReflectionTestUtils.setField(f.service,"json",productionJson);
  f.row.put("chain_id",null);f.row.put("chain_run_id",null);f.row.put("remote_id","unchanged-remote");
  f.service.discard(916L,null,request());String originalReceipt=f.receipt;int writes=f.committed.size();
  var stored=productionJson.readTree(originalReceipt).path("original");
  assertTrue(stored.path("chain_id").isMissingNode());assertTrue(stored.path("chain_run_id").isMissingNode());
  f.prepareReplay();f.service.discard(916L,null,request());assertEquals(writes,f.committed.size());assertEquals(originalReceipt,f.receipt);
  for(String field:List.of("chain_id","chain_run_id")){
   f.row.put(field,123L);assertThrows(RuntimeException.class,()->f.service.discard(916L,null,request()),field);f.row.put(field,null);
   assertEquals(writes,f.committed.size());assertEquals(originalReceipt,f.receipt);
  }
  f.row.put("remote_id",null);assertThrows(RuntimeException.class,()->f.service.discard(916L,null,request()));f.row.put("remote_id","unchanged-remote");
  var missingRemote=productionJson.readTree(originalReceipt);
  ((tools.jackson.databind.node.ObjectNode)missingRemote.path("original")).remove("remote_id");
  assertThrows(RuntimeException.class,()->HandlerResultDispositionService.requireReplay(f.row,missingRemote,request()));
  for(String required:List.of("handler_id","execution_subject_id","result_digest","execution_active")){
   var missingRequired=productionJson.readTree(originalReceipt);
   ((tools.jackson.databind.node.ObjectNode)missingRequired.path("original")).remove(required);
   var missingCurrent=new HashMap<>(f.row);missingCurrent.remove(required);
   assertThrows(RuntimeException.class,()->HandlerResultDispositionService.requireReplay(missingCurrent,missingRequired,request()),required);
  }
  f.sourceMissing=true;assertThrows(org.springframework.security.access.AccessDeniedException.class,()->f.service.discard(916L,null,request()));
  assertEquals(writes,f.committed.size());assertEquals(originalReceipt,f.receipt);
 }
 @Test void replayCannotFollowReplacementAttemptOrAlteredIntent(){var f=new Fixture(new Constant(true));f.service.discard(916L,null,request());f.prepareReplay();f.row.put("execution_epoch",3L);assertThrows(RuntimeException.class,()->f.service.discard(916L,null,request()));f.row.put("execution_epoch",2L);var altered=new HandlerResultDispositionService.Request(COMMAND,"DISCARD_RESULT",HandlerResultDispositionService.MODE,"0","different reason","1","2","3",DIGEST);assertThrows(RuntimeException.class,()->f.service.discard(916L,null,altered));}
 @Test void enclosingTransactionIsRejectedBeforeReadingOrWriting(){var f=new Fixture(new Constant(true));TransactionSynchronizationManager.setActualTransactionActive(true);try{assertThrows(IllegalStateException.class,()->f.service.discard(916L,null,request()));verifyNoInteractions(f.jdbc);}finally{TransactionSynchronizationManager.setActualTransactionActive(false);}}
 private final class Fixture {
  final Map<String,Object> row=row();final ArrayList<String> pending=new ArrayList<>(),committed=new ArrayList<>();
  final List<PlatformRoleGrantReader.GrantView> grants=new ArrayList<>();
  final MutableClock clock=new MutableClock();final Manager manager=new Manager();final AuthorizationAuditService audit=mock(AuthorizationAuditService.class);
  final HandlerResultDispositionService service;final JdbcTemplate jdbc;
  boolean sourceMissing,expireBeforeCommit,replay;int cas=1;String receipt,preparedReceipt,requestDigest;
  Fixture(Condition condition){this(condition,operation.action());}
  Fixture(Condition condition,String sourceAction){
   var user=new SecurityUser(7L,null,"test-actor",null,List.of(),Set.of(),true,true,true,true,"v1");SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user,null,List.of()));TenantContext.setActiveTenantId(null);TenantContext.setActiveScopeType("PLATFORM");TenantContext.setActiveScopeId(null);
   var releases=mock(JdbcPolicyReleaseStore.class);when(releases.readActiveForExecution()).thenReturn(new PolicyRelease(17,List.of(new Policy("permit",scope,operation.action(),operation.resourceType(),Effect.ALLOW,new Constant(true),Set.of())),List.of()));
   service=new HandlerResultDispositionService(mock(DataSource.class),manager,releases,registry,AuthenticationFreshnessPolicy.defaults(),audit,json,"UTC");
   jdbc=mock(JdbcTemplate.class,invocation->{String method=invocation.getMethod().getName();Object[] args=invocation.getArguments();String sql=args.length>0 && args[0] instanceof String value?value:"";
    if(method.equals("queryForList")){
     if(sql.contains("OCTET_LENGTH"))return List.of(Map.of("bytes",100));if(sql.contains("SELECT h.*"))return List.of(row);
     if(sql.contains("SELECT c.id"))return replay?List.of(Map.of("id",77L,"control_action","DISCARD_RESULT","control_phase","RESULT_DISCARDED","control_target","RESULT_DISCARDED_ISOLATED","request_digest",requestDigest,"receipt_document",receipt,"receipt_sha256",HandlerResultDispositionService.hash(receipt))):List.of();return List.of();
    }
    if(method.equals("queryForObject")){if(sql.contains("MAX(id)"))return 0L;if(sql.contains("SELECT id"))return 77L;}
    if(method.equals("update")){
     pending.add(sql);if(sql.startsWith("INSERT INTO scheduling_handler_result_disposition")){preparedReceipt=args[8].toString();requestDigest=args[6].toString();if(expireBeforeCommit)clock.now=clock.now.plusSeconds(120);}
     return sql.startsWith("UPDATE scheduling_handler_execution")?cas:1;
    }
    return org.mockito.Answers.RETURNS_DEFAULTS.answer(invocation);
   });ReflectionTestUtils.setField(service,"jdbc",jdbc);ReflectionTestUtils.setField(service,"clock",clock);
   var sources=mock(JdbcPlatformRoleGrantFence.class);ReflectionTestUtils.setField(service,"platformSources",sources);
   var codec=new PolicyReleaseCodec();String document=new String(codec.encodeCondition(condition),StandardCharsets.UTF_8);
   grants.add(new PlatformRoleGrantReader.GrantView(11,12,13,sourceAction,clock.now.minusSeconds(1),clock.now.plusSeconds(60),14,document));
   doAnswer(call->{if(sourceMissing)throw new JdbcPlatformRoleGrantFence.SourceRejected("revoked");return ((Function<JdbcPlatformRoleGrantFence.Sources,?>)call.getArgument(2)).apply(new JdbcPlatformRoleGrantFence.Sources(grants,clock.now,clock.now.plusSeconds(60)));}).when(sources).execute(eq(7L),eq(operation.action()),any());
  }
  void prepareReplay(){replay=true;row.put("reconcile_revision",4L);row.put("reconcile_state","BLOCKED");row.put("reconcile_reason","RESULT_DISCARDED_OCCUPANCY_RETAINED");}
  final class Manager extends AbstractPlatformTransactionManager {
   int commits,rollbacks;protected Object doGetTransaction(){return new Object();}protected void doBegin(Object tx,TransactionDefinition definition){}
   protected void doCommit(DefaultTransactionStatus status){commits++;committed.addAll(pending);pending.clear();if(preparedReceipt!=null)receipt=preparedReceipt;}
   protected void doRollback(DefaultTransactionStatus status){rollbacks++;pending.clear();preparedReceipt=null;}
  }
 }
 private static final class MutableClock extends Clock {Instant now=Instant.parse("2026-11-09T00:00:00Z");public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId zone){return this;}public Instant instant(){return now;}}
}
