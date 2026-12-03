package com.tiny.platform.infrastructure.auth.user.pbac;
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
class NativeAvatarAuthorityVerificationTest {
 @Test void locallyBoundProviderEnforcesConfiguredGateBeforeFinalCallback() throws Exception {
  Instant now=Instant.parse("2026-10-31T00:00:00Z");Clock clock=Clock.fixed(now,ZoneOffset.UTC);
  var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");String action="test:resource:update";
  var registry=new OperationRegistry(List.of(new OperationRegistry.Operation(action,"resource",Set.of("test.update"),new AttributeSchema(Map.of()))));
  var source=mock(DataSource.class);var manager=mock(PlatformTransactionManager.class);var releases=mock(JdbcPolicyReleaseStore.class);var freshness=AuthenticationFreshnessPolicy.defaults();
  var required=new AtomicBoolean(true);var gateCalls=new AtomicInteger();
  OperationVerification.Gate gate=(request,until)->{assertEquals(action,request.action());gateCalls.incrementAndGet();if(required.get())throw new OperationVerification.Required(new OperationVerification.Requirement(action,"1",true,Set.of(OperationVerification.Method.PASSWORD),60));return until;};
  var authority=new NativeAvatarAuthority(freshness,source,manager,releases,registry,clock,ZoneOffset.UTC,Duration.ofMinutes(5),ignored->{},gate);
  var field=NativeAvatarAuthority.class.getDeclaredField("riskFacts");field.setAccessible(true);var local=(TrustedRiskFactsPort)field.get(authority);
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
}
