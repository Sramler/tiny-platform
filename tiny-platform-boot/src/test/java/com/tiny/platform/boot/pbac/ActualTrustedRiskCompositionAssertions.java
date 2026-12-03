package com.tiny.platform.boot.pbac;
import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.identityaccess.application.port.*;
import java.time.*;import java.util.*;
import org.springframework.context.ApplicationContext;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
/** Actual App assembly assertions. Positive credential/current-source behavior remains the separate owned SQL gate. */
public final class ActualTrustedRiskCompositionAssertions {
 private ActualTrustedRiskCompositionAssertions(){}
 public static Map<String,Object> verify(ApplicationContext app,List<SecurityFilterChain> chains,OperationRegistry registry,boolean grpcEnabled){
  var providers=app.getBeansOfType(TrustedRiskFactsPort.class);require(providers.size()==1,"One reviewed native provider required");var provider=providers.values().iterator().next();
  require(provider instanceof com.tiny.platform.accesscontrol.spring.pbac.NativeOriginalAuthenticationRiskProvider,"Actual native provider required");
  require(app.getBean(OriginalCredentialTransactionFence.class) instanceof com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcOriginalCredentialTransactionFence,"Actual original credential JDBC fence required");
  for(var operation:registry.operations())for(var entry:TrustedRiskAttributes.TYPES.entrySet())require(operation.attributeSchema().attributes().get(entry.getKey())==entry.getValue(),"Registered risk schema must agree for every actual action");
  var request=new MockHttpServletRequest("GET","/sys/roles");request.setServletPath("/sys/roles");var chain=chains.stream().filter(c->c.matches(request)).findFirst().orElseThrow();
  int tenant=-1,risk=-1;for(int i=0;i<chain.getFilters().size();i++){var filter=chain.getFilters().get(i);if(filter instanceof com.tiny.platform.core.oauth.tenant.TenantContextFilter)tenant=i;if(filter instanceof com.tiny.platform.core.oauth.security.TrustedRiskRequestFilter){require(risk<0,"Risk filter must be registered once");risk=i;}}
  require(tenant>=0&&risk>tenant,"Actual risk filter must follow original credential/scope admission");
  var old=VerifiedCredentialContext.current();VerifiedCredentialContext.clear();
  try(var binding=TrustedRiskFactsPip.bind(provider)){
   var tx=new TransactionTemplate(app.getBean(PlatformTransactionManager.class));tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
   tx.executeWithoutResult(status->{var now=Instant.now();var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21");var input=new PolicyModel.Request("7",scope,scope,"risk:test:read","test",true,Map.of(TrustedRiskAttributes.AUTHENTICATION,new PolicyModel.Text("RECENT")),now);
    var subject=new TrustedRiskFactsPort.SubjectBinding(input.subjectId(),scope);
    require(!provider.supports(subject),"Missing original admission must not support this actor/scope");
    var enriched=TrustedRiskFactsPip.enrich(input,now.plusSeconds(1),Set.of(TrustedRiskAttributes.AUTHENTICATION));
    require(TrustedRiskAttributes.TYPES.keySet().stream().noneMatch(enriched.request().facts()::containsKey),"Unsupported proof must strip every client risk attribute");
    var required=new PolicyModel.Equal(TrustedRiskAttributes.AUTHENTICATION,new PolicyModel.Text("RECENT"));
    require(required.evaluate(enriched.request().facts())==PolicyModel.Match.UNKNOWN,"Missing trusted recency remains UNKNOWN");
    var grant=new PolicyModel.Grant("probe-grant","probe-source","7",scope,input.action(),input.resourceType(),new PolicyModel.Constant(true),now.minusSeconds(1),now.plusSeconds(60));
    var policy=new PolicyModel.Policy("probe-policy",scope,input.action(),input.resourceType(),PolicyModel.Effect.ALLOW,required,Set.of());
    require(new PolicyDecisionPoint().evaluate(enriched.request(),List.of(grant),List.of(policy),List.of(),Set.of()).outcome()!=PolicyModel.Outcome.ALLOW,"Risk-required policy cannot accept unsupported client RECENT");
    try{provider.capture(subject);throw new AssertionError("Direct capture must reject missing original admission");}catch(VerifiedCredentialContext.Rejected expected){}
   });
  }finally{if(old!=null)VerifiedCredentialContext.bind(old);}
  var device=new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"deviceRisk"),new PolicyModel.Text("TRUSTED"));
  for(var operation:registry.operations()){try{operation.attributeSchema().validate(device);throw new AssertionError("Unregistered external device attribute cannot activate");}catch(IllegalArgumentException expected){}}
  if(grpcEnabled){var admission=app.getBean(com.tiny.platform.numbering.grpc.server.NumberingGrpcCredentialAdmission.class);require(admission instanceof com.tiny.platform.core.oauth.security.pbac.JdbcNumberingGrpcCredentialAdmission,"Actual platform gRPC adapter required");try{var field=admission.getClass().getDeclaredField("riskFacts");field.setAccessible(true);require(field.get(admission)==provider,"Actual gRPC callback must bind the same reviewed provider");}catch(ReflectiveOperationException failure){throw new IllegalStateException(failure);}}
  return Map.of("provider",provider.getClass().getName(),"riskAttributeCount",TrustedRiskAttributes.TYPES.size(),"actualActionsValidated",registry.operations().size(),"actualHttpRiskAfterOriginalAdmission",true,"actualGrpcProviderBound",grpcEnabled,"actualUnsupportedProofStripsClientRisk",true,"actualMissingOriginalProofRejected",true,"externalDeviceCapability","NOT_CONFIGURED_ACTIVATION_REJECTED","evidenceBoundary","Actual assembly and missing-proof rejection; no claim of positive business decision or external device integration");
 }
 private static void require(boolean condition,String reason){if(!condition)throw new AssertionError(reason);}
}
