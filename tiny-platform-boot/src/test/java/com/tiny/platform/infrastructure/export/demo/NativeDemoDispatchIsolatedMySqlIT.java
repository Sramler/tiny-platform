package com.tiny.platform.infrastructure.export.demo;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.security.access.AccessDeniedException;
import static org.junit.jupiter.api.Assertions.*;

/** Real MySQL diagnostic transactions/CAS only; does not claim to verify PBAC or delegation issuance. */
class NativeDemoDispatchIsolatedMySqlIT {
 static final String PERMIT="ALLOW_ISOLATED_DEMO_DISPATCH_20261117";
 static final String SERVER="dc67ad14-9914-11f0-8286-9863279b9310";
 JdbcTemplate jdbc,admin;String database;boolean databaseCreated;NativeDemoDispatchDiagnostics diagnostics;
 final Clock clock=Clock.fixed(Instant.parse("2026-11-17T00:00:00Z"),ZoneOffset.UTC);
 final UUID id=UUID.randomUUID();
 @BeforeEach void prepare(){
  Assumptions.assumeTrue(PERMIT.equals(System.getenv("DEMO_DISPATCH_ISOLATED_PERMISSION")),"Explicit isolated database approval required");
  database=System.getenv("DEMO_DISPATCH_ISOLATED_DATABASE");validateTarget(database,System.getenv("DB_HOST"));
  String password=System.getenv("DB_PASSWORD");if(password==null||password.isBlank())throw new IllegalStateException("Explicit DB_PASSWORD required");
  String user=System.getenv("DB_USER");if(user==null||user.isBlank())throw new IllegalStateException("Explicit DB_USER required");
  String base="jdbc:mysql://127.0.0.1:3306/",options="?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC";
  admin=new JdbcTemplate(new DriverManagerDataSource(base+options,user,password));
  if(!SERVER.equals(admin.queryForObject("SELECT @@server_uuid",String.class)))throw new IllegalStateException("Reviewed local server required");
  if(admin.queryForObject("SELECT COUNT(*) FROM information_schema.schemata WHERE schema_name=?",Integer.class,database)!=0)throw new IllegalStateException("Database must not preexist");
  admin.execute("CREATE DATABASE `"+database+"`");
  databaseCreated=true;
  var source=new DriverManagerDataSource(base+database+options,user,password);jdbc=new JdbcTemplate(source);
  assertEquals(database,jdbc.queryForObject("SELECT DATABASE()",String.class));
  jdbc.execute("CREATE TABLE native_demo_usage_generation (id CHAR(36) PRIMARY KEY,scope_type VARCHAR(16),scope_id BIGINT NULL,subject_id BIGINT,command_id CHAR(36),delegation_id CHAR(36),input_hash CHAR(64),definition_hash CHAR(64),revision BIGINT,status VARCHAR(16),lease_owner CHAR(36) NULL,lease_token BIGINT,dispatch_state VARCHAR(16),dispatch_revision BIGINT,dispatch_attempts BIGINT,dispatch_next_at DATETIME(6) NULL,dispatch_reason VARCHAR(64) NULL,dispatch_last_failure_at DATETIME(6) NULL)");
  jdbc.update("INSERT INTO native_demo_usage_generation(id,scope_type,subject_id,command_id,delegation_id,input_hash,definition_hash,revision,status,lease_token,dispatch_state,dispatch_revision,dispatch_attempts) VALUES(?,'PLATFORM',1,?,?,?, ?,1,'PENDING',0,'READY',0,0)",id.toString(),UUID.randomUUID().toString(),UUID.randomUUID().toString(),"a".repeat(64),"b".repeat(64));
  diagnostics=new NativeDemoDispatchDiagnostics(source,new DataSourceTransactionManager(source),clock,ZoneOffset.UTC);
 }
 static void validateTarget(String database,String host){
  if(database==null||!database.matches("tp_demo_dispatch_[a-f0-9]{32}")||!(host==null||host.equals("127.0.0.1")))throw new IllegalArgumentException("Exact isolated local schema required; tiny_web forbidden");
 }
 @AfterEach void cleanup(){
  if(!databaseCreated)return;
  validateTarget(database,"127.0.0.1");
  assertEquals(SERVER,admin.queryForObject("SELECT @@server_uuid",String.class),"Refuse cleanup on changed server");
  admin.execute("DROP DATABASE `"+database+"`");
  assertEquals(0,admin.queryForObject("SELECT COUNT(*) FROM information_schema.schemata WHERE schema_name=?",Integer.class,database),"Cleanup must be verified");
  databaseCreated=false;
 }
 Map<String,Object> snapshot(){return jdbc.queryForMap("SELECT * FROM native_demo_usage_generation WHERE id=?",id.toString());}
 @Test void realDeniedDiagnosticBlocksScanWithoutChangingBusinessProof(){
  var before=snapshot();assertEquals(1,diagnostics.failed(before,new AccessDeniedException("Test rejection classification, not actual PBAC")));
  var after=snapshot();assertEquals("BLOCKED",after.get("dispatch_state"));
  for(String key:List.of("subject_id","delegation_id","input_hash","definition_hash","revision","status","lease_token"))assertEquals(before.get(key),after.get(key));
  assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM native_demo_usage_generation WHERE "+NativeDemoDispatchDiagnostics.candidate(),Integer.class,LocalDateTime.now(clock)));
 }
 @Test void concurrentOldFailureCannotLabelReplacementEpoch()throws Exception{
  var captured=new CountDownLatch(1);var resume=new CountDownLatch(1);var executor=Executors.newSingleThreadExecutor();
  try{
   var result=executor.submit(()->{var old=snapshot();captured.countDown();if(!resume.await(10,TimeUnit.SECONDS))throw new IllegalStateException("Barrier timeout");return diagnostics.failed(old,new AccessDeniedException("Stale failure"));});
   assertTrue(captured.await(10,TimeUnit.SECONDS));
   jdbc.update("UPDATE native_demo_usage_generation SET status='RUNNING',revision=revision+1,lease_owner=?,lease_token=1 WHERE id=?",UUID.randomUUID().toString(),id.toString());resume.countDown();
   assertEquals(0,result.get(10,TimeUnit.SECONDS));assertEquals("READY",snapshot().get("dispatch_state"));assertEquals(0L,((Number)snapshot().get("dispatch_revision")).longValue());
  }finally{resume.countDown();executor.shutdownNow();}
 }
 @Test void readyCandidateMustRecheckCommittedBlockInsidePhaseTransaction()throws Exception{
  var captured=new CountDownLatch(1);var resume=new CountDownLatch(1);var executor=Executors.newSingleThreadExecutor();
  try{
   var result=executor.submit(()->{
    var old=snapshot();assertEquals("READY",old.get("dispatch_state"));captured.countDown();
    if(!resume.await(10,TimeUnit.SECONDS))throw new IllegalStateException("Barrier timeout");
    var source=jdbc.getDataSource();
    var store=new JdbcNativeDemoGenerationStore(source,new tools.jackson.databind.ObjectMapper(),clock,ZoneOffset.UTC);
    var state=new JdbcNativeDemoGenerationStore.State(id,UUID.fromString(old.get("command_id").toString()),1,"PLATFORM",null,
      old.get("input_hash").toString(),old.get("definition_hash").toString(),null,0,"PENDING",1,
      UUID.fromString(old.get("delegation_id").toString()),clock.instant().plusSeconds(60),null,0,null);
    new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(source)).executeWithoutResult(tx->{
      store.requireDispatchReadyHeld(state);
      fail("Previously READY candidate must not execute after another connection committed BLOCKED");
    });return null;
   });
   assertTrue(captured.await(10,TimeUnit.SECONDS));
   assertEquals(1,diagnostics.failed(snapshot(),new AccessDeniedException("Controlled diagnostic rejection")));resume.countDown();
   var failure=assertThrows(ExecutionException.class,()->result.get(10,TimeUnit.SECONDS));
   assertInstanceOf(IllegalStateException.class,failure.getCause());
   assertEquals("BLOCKED",snapshot().get("dispatch_state"));assertEquals(1L,((Number)snapshot().get("revision")).longValue());
  }finally{resume.countDown();executor.shutdownNow();assertTrue(executor.awaitTermination(10,TimeUnit.SECONDS));}
 }
 @Test void diagnosticReplayCannotClearOrRelabelNewRevision(){
  var original=snapshot();assertEquals(1,diagnostics.failed(original,new AccessDeniedException("Blocked")));
  assertEquals(0,diagnostics.failed(original,new IllegalStateException("Late transient")));assertEquals("BLOCKED",snapshot().get("dispatch_state"));
 }
 @Test void recoveryReceiptAndReadinessCommitTogetherWithoutReplacingDelegation(){
  var before=snapshot();
  assertEquals(1,diagnostics.failed(before,new AccessDeniedException("Isolated rejection fixture")));
  jdbc.execute("CREATE TABLE native_demo_generation_retry_receipt (command_id CHAR(36) PRIMARY KEY,generation_id CHAR(36),actor_id BIGINT,scope_type VARCHAR(16),scope_id BIGINT NULL,generation_revision BIGINT,before_dispatch_revision BIGINT,after_dispatch_revision BIGINT,delegation_id CHAR(36),input_hash CHAR(64))");
  var delegation=UUID.fromString(before.get("delegation_id").toString());
  var state=new JdbcNativeDemoGenerationStore.State(id,UUID.fromString(before.get("command_id").toString()),1,"PLATFORM",null,"a".repeat(64),"b".repeat(64),null,0,"PENDING",1,delegation,clock.instant().plusSeconds(60),null,0,null);
  var command=new com.tiny.platform.infrastructure.export.core.NativeDemoGenerationRetry.Command(UUID.randomUUID(),"1","1");
  var tx=new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
  tx.executeWithoutResult(status->{
   assertEquals(2L,JdbcNativeDemoGenerationRetry.persistRetryHeld(jdbc,state,1,command));
  });
  var after=snapshot();
  assertEquals("READY",after.get("dispatch_state"));
  for(String key:List.of("subject_id","delegation_id","input_hash","definition_hash","revision","status","lease_token"))assertEquals(before.get(key),after.get(key));
  assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM native_demo_generation_retry_receipt WHERE command_id=? AND delegation_id=? AND before_dispatch_revision=1 AND after_dispatch_revision=2",Integer.class,command.commandId().toString(),delegation.toString()));
  assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM native_demo_usage_generation WHERE "+NativeDemoDispatchDiagnostics.candidate(),Integer.class,LocalDateTime.now(clock)));
 }

}
