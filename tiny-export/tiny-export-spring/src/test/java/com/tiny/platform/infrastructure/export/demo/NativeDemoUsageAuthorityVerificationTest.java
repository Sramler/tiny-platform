package com.tiny.platform.infrastructure.export.demo;
import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class NativeDemoUsageAuthorityVerificationTest {
 @Test void locallyBoundProviderEnforcesConfiguredGateBeforeFinalCallback() throws Exception {
  Instant now=Instant.parse("2026-10-31T00:00:00Z");Clock clock=Clock.fixed(now,ZoneOffset.UTC);
  var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");String action="test:resource:update";
  var registry=new OperationRegistry(List.of(new OperationRegistry.Operation(action,"resource",Set.of("test.update"),new AttributeSchema(Map.of()))));
  var source=mock(DataSource.class);var manager=mock(PlatformTransactionManager.class);var releases=mock(JdbcPolicyReleaseStore.class);var freshness=AuthenticationFreshnessPolicy.defaults();
  var required=new AtomicBoolean(true);var gateCalls=new AtomicInteger();
  OperationVerification.Gate gate=(request,until)->{assertEquals(action,request.action());gateCalls.incrementAndGet();if(required.get())throw new OperationVerification.Required(new OperationVerification.Requirement(action,"1",true,Set.of(OperationVerification.Method.PASSWORD),60));return until;};
  var authority=new NativeDemoUsageAuthority(freshness,source,manager,releases,registry,clock,ZoneOffset.UTC,ignored->{},gate);
  var field=NativeDemoUsageAuthority.class.getDeclaredField("riskFacts");field.setAccessible(true);var local=(TrustedRiskFactsPort)field.get(authority);
  var policy=new PolicyModel.Policy("p",scope,action,"resource",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of());
  var bundle=new PolicyBundle(1,List.of(policy),registry,Set.of(),List.of());
  var grant=new PolicyModel.Grant("g","s","1481",scope,action,"resource",new PolicyModel.Constant(true),now.minusSeconds(1),now.plusSeconds(60));
  var request=new PolicyModel.Request("1481",scope,scope,action,"resource",true,Map.of(),now);
  var callback=new AtomicInteger();var invocation=new PbacExecutionService.Invocation("test.update","1");
  try(var bound=TrustedRiskFactsPip.bind(local)) {
   var allowed=new PbacExecutionService.Snapshot("1",request,List.of(grant),bundle,1,now,now.plusSeconds(30));
   var pep=new PbacExecutionService(registry,i->allowed,clock,audit->{},Map.of());
   assertThrows(OperationVerification.Required.class,()->pep.execute(invocation,callback::incrementAndGet));assertEquals(0,callback.get());
   required.set(false);assertEquals(1,pep.execute(invocation,callback::incrementAndGet));
   int verifiedCalls=gateCalls.get();assertTrue(verifiedCalls>=2);
   var denied=new PbacExecutionService.Snapshot("1",request,List.of(),bundle,1,now,now.plusSeconds(30));
   assertThrows(PbacExecutionService.AuthorizationRejected.class,()->new PbacExecutionService(registry,i->denied,clock,audit->{},Map.of()).execute(invocation,callback::incrementAndGet));
   assertEquals(1,callback.get());assertEquals(verifiedCalls,gateCalls.get());
  }
  verifyNoInteractions(source);
 }
 @Test void delegatedClaimKeepsItsValidatedAuthorityWithoutSendingAnEmptyDuplicateAudit()throws Exception {
  var now=Instant.parse("2026-10-31T00:00:00Z");var clock=Clock.fixed(now,ZoneOffset.UTC);var source=mock(DataSource.class);
  var registry=new OperationRegistry(ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-demo-usage"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations());
  var release=new PolicyRelease(15,List.of(),List.of());var releases=mock(JdbcPolicyReleaseStore.class);when(releases.readActiveForExecution()).thenReturn(release);
  var factor=new com.tiny.platform.identityaccess.application.model.CredentialRealmProof(3297,1,1,new com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Realm(com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Kind.GLOBAL,null),"FACTOR_PASSWORD",now,new com.tiny.platform.identityaccess.application.model.CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,"PLATFORM",null,null,"1",Instant.EPOCH));
  var proof=new com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader.Proof(1,4186,22033,"platform:demo:usage:generate",List.of(new com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader.Revision("ROLE_PERMISSION","1",1)),"{\"kind\":\"constant\",\"value\":true}",now.minusSeconds(1),now.plusSeconds(100));
  var mapper=tools.jackson.databind.json.JsonMapper.builder().findAndAddModules().build();
  var workloadProof=new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcWorkloadSourceStore.Proof(
      "12345678-1234-1234-1234-123456789abd","demo-generator",1,"b".repeat(64),"c".repeat(64),
      now.minusSeconds(1),now.plusSeconds(90),"12345678-1234-1234-1234-123456789abe");
  var original=new com.tiny.platform.core.oauth.security.pbac.JdbcDelegationCurrentAuthority.Document(4,
      List.of(new com.tiny.platform.core.oauth.security.pbac.JdbcDelegationCurrentAuthority.ActionProof(proof.action(),List.of(proof))),
      "UNKNOWN",null,"demo-generator",List.of(factor),Map.of(),workloadProof);
  String document=mapper.writeValueAsString(original);
  var binding=new com.tiny.platform.identityaccess.application.port.DelegationAuthority.Binding(3297,"PLATFORM",null,proof.action(),("native-demo-usage-dataset"),"generation/12345678-1234-1234-1234-123456789abc","1","a".repeat(64));
  var evidence=new com.tiny.platform.identityaccess.application.port.DelegationAuthority.Evidence(document,"a".repeat(64),Instant.EPOCH,now.plusSeconds(100),now.plusSeconds(90));var id=UUID.fromString("12345678-1234-1234-1234-123456789abc");
  var store=mock(com.tiny.platform.identityaccess.application.port.DelegationAuthority.class);
  when(store.revalidateAndReadFacts(id,List.of(binding),"demo-generator",com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.CLAIM)).thenReturn(new com.tiny.platform.identityaccess.application.port.DelegationAuthority.Verified(new com.tiny.platform.identityaccess.application.port.DelegationAuthority.Delegation(id,List.of(binding),evidence),new com.tiny.platform.identityaccess.application.port.DelegatedExecutionFacts.Facts(3297,"PLATFORM",null,"UNKNOWN",now.plusSeconds(100),now.plusSeconds(90),List.of(factor))));
  var authority=new NativeDemoUsageAuthority(AuthenticationFreshnessPolicy.defaults(),source,mock(PlatformTransactionManager.class),releases,registry,clock,ZoneOffset.UTC,records->{fail("Claim must not send an empty duplicate audit");},(request,until)->until);
  org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
  try { assertEquals("claimed",authority.heldDelegated(store,id,List.of(binding),"demo-generator",com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.CLAIM,Set.of("generate"),context->"claimed")); }
  finally {org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);}
  verify(store).revalidateAndReadFacts(id,List.of(binding),"demo-generator",com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.CLAIM);verifyNoInteractions(source);
 }
}
