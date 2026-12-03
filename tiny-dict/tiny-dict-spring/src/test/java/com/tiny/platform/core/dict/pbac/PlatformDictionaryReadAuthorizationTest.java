package com.tiny.platform.core.dict.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PlatformDictionaryReadAuthorizationTest {
 @Test void actualReadExecutesConfiguredVerificationAndDeniesExplicitPolicy() {
  var now=Instant.parse("2026-11-05T00:00:00Z");var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
  String action="platform:dict:type:read",resource="platform-dict-type";
  var id=new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"id");
  var registry=new OperationRegistry(List.of(new OperationRegistry.Operation(action,resource,Set.of("platform-dict.type.code","platform-dict.type.detail","platform-dict.type.list"),new AttributeSchema(Map.of(id,AttributeSchema.Type.TEXT)))));
  var allow=new PolicyModel.Policy("allow",scope,action,resource,PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of());
  var grant=new PolicyModel.Grant("grant","source","1481",scope,action,resource,new PolicyModel.Constant(true),now.minusSeconds(1),now.plusSeconds(60));
  var audited=new AtomicInteger();var checks=new AtomicInteger();
  var transaction=new PlatformDictionaryTransaction(mock(DataSource.class),mock(PlatformTransactionManager.class),mock(JdbcPolicyReleaseStore.class),registry,Clock.fixed(now,ZoneOffset.UTC),ZoneOffset.UTC,Duration.ofMinutes(5),event->audited.incrementAndGet());
  var release=new PolicyRelease(1,List.of(allow),List.of());
  var context=new PlatformDictionaryTransaction.Context(registry,1481,"type","read",release,scope,List.of(grant),Map.of(),now.plusSeconds(60));
  var provider=new TrustedRiskFactsPort(){
   public boolean supports(SubjectBinding binding){return false;}
   public Capture capture(SubjectBinding binding){throw new AssertionError("No risk fact dependency");}
   public void guardPhase(Capture capture,Instant until){}
   public Instant verifyOperation(PolicyModel.Request request,Instant until){checks.incrementAndGet();throw new OperationVerification.Required(new OperationVerification.Requirement(action,"1",true,Set.of(OperationVerification.Method.PASSWORD),60));}
  };
  try(var bound=TrustedRiskFactsPip.bind(provider)){
   assertThrows(OperationVerification.Required.class,()->transaction.authorizeRead(context,"detail","7",Map.of(id,new PolicyModel.Text("7"))));
   assertEquals(1,checks.get());
   assertThrows(OperationVerification.Required.class,()->transaction.verifyReadConfiguration(context),"Empty results still require explicitly configured action authentication");
   assertEquals(2,checks.get());
   var deny=new PolicyModel.Policy("deny",scope,action,resource,PolicyModel.Effect.DENY,new PolicyModel.Constant(true),Set.of());
   var denied=new PlatformDictionaryTransaction.Context(registry,1481,"type","read",new PolicyRelease(2,List.of(allow,deny),List.of()),scope,List.of(grant),Map.of(),now.plusSeconds(60));
   assertThrows(PbacExecutionService.AuthorizationRejected.class,()->transaction.authorizeRead(denied,"detail","7",Map.of(id,new PolicyModel.Text("7"))));
   assertEquals(2,checks.get(),"Denied object never reaches verification");
  }
 }
}
