package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;
import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import com.tiny.platform.accesscontrol.spring.pbac.NativeOriginalAuthenticationRiskProvider;
import com.tiny.platform.identityaccess.application.port.*;
import java.time.*;import java.util.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
/** Random owned DB, actual133/183/408. Proves credential/fact behavior only, not a full release/source/App acceptance. */
public final class NativeTrustedRiskOwnedProbe extends RiskNativeCredentialMySqlFixture {
 public static void main(String[] args)throws Exception{var probe=new NativeTrustedRiskOwnedProbe();try{probe.prepareNative();probe.run();}finally{probe.cleanupNative();}}
 void run(){
  var tx=new TransactionTemplate(new DataSourceTransactionManager(source));tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
  var provider=new NativeOriginalAuthenticationRiskProvider(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),new JdbcOriginalCredentialTransactionFence(source,clock,ZoneOffset.UTC),clock);
  var subject=new TrustedRiskFactsPort.SubjectBinding("7",new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"1"));
  try(var admitted=VerifiedCredentialContext.bind(original)){
   tx.executeWithoutResult(status->{var capture=provider.capture(subject);check(capture.facts().get(TrustedRiskAttributes.AUTHENTICATION).equals(new PolicyModel.Text("RECENT")),"actual original password recent");check(capture.facts().get(TrustedRiskAttributes.TOTP).equals(new PolicyModel.Text("UNKNOWN")),"missing TOTP not synthesized");provider.guardPhase(capture,capture.validUntil());});
   reject(()->tx.executeWithoutResult(status->provider.capture(new TrustedRiskFactsPort.SubjectBinding("7",new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"2")))));
  }
  var liveClock=Clock.systemUTC();var liveProvider=new NativeOriginalAuthenticationRiskProvider(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),new JdbcOriginalCredentialTransactionFence(source,liveClock,ZoneOffset.UTC),liveClock);
  try(var admitted=VerifiedCredentialContext.bind(original);var risk=TrustedRiskFactsPip.bind(liveProvider)){
   tx.executeWithoutResult(status->{var request=new PolicyModel.Request("7",subject.scope(),subject.scope(),"risk:test:read","test",true,Map.of(),liveClock.instant());var enriched=TrustedRiskFactsPip.enrich(request,original.authorityUntil(),Set.of(TrustedRiskAttributes.AUTHENTICATION));check(!enriched.request().now().isBefore(request.now()),"real clock capture advances evaluation time without false stale rejection");});
  }
  Clock later=Clock.fixed(issuedAt.plusSeconds(1900),ZoneOffset.UTC);
  var delegated=new VerifiedCredentialContext.Snapshot(original.subjectId(),original.tenantId(),original.scopeType(),original.scopeId(),original.tokenSecurityVersion(),original.tokenNotBefore(),original.authenticationUntil(),issuedAt.plusSeconds(3600),original.originalFactors(),VerifiedCredentialContext.Kind.DELEGATION);
  var ongoing=new NativeOriginalAuthenticationRiskProvider(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),new JdbcOriginalCredentialTransactionFence(source,later,ZoneOffset.UTC),later);
  try(var admitted=VerifiedCredentialContext.bind(delegated)){
   tx.executeWithoutResult(status->{var capture=ongoing.capture(subject);check(capture.validUntil().equals(delegated.authorityUntil()),"long consent preserves original authority despite expired authentication");check(capture.facts().get(TrustedRiskAttributes.AUTHENTICATION).equals(new PolicyModel.Text("EXPIRED")),"original recency expired without renewal");check(capture.futureTransitions().isEmpty(),"past transitions do not clamp current phase");});
  }
  jdbc.execute("CREATE TABLE risk_business_result(id BIGINT PRIMARY KEY)");
  pointQueryAgreement(tx,provider,subject);
  var time=new java.util.concurrent.atomic.AtomicReference<Instant>(clock.instant());
  Clock advancing=new Clock(){public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId z){if(!z.equals(ZoneOffset.UTC))throw new IllegalArgumentException();return this;}public Instant instant(){return time.get();}};
  var phaseProvider=new NativeOriginalAuthenticationRiskProvider(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),new JdbcOriginalCredentialTransactionFence(source,advancing,ZoneOffset.UTC),advancing);
  try(var admitted=VerifiedCredentialContext.bind(original)){
   reject(()->tx.executeWithoutResult(status->{var capture=phaseProvider.capture(subject);phaseProvider.guardPhase(capture,time.get().plusSeconds(1));jdbc.update("INSERT INTO risk_business_result VALUES(1)");time.set(time.get().plusSeconds(2));}));
  }
  check(jdbc.queryForObject("SELECT COUNT(*) FROM risk_business_result",Integer.class)==0,"phase deadline atomic rollback");
  jdbc.update("UPDATE user_token_security_state SET token_version=token_version+1 WHERE scope_type='GLOBAL'");
  try(var admitted=VerifiedCredentialContext.bind(original)){reject(()->tx.executeWithoutResult(status->provider.capture(subject)));}
  original=credentials.acceptFresh(List.of(verifier.verifyFreshPassword(7,target(1L),"password-a",clock.instant().plusSeconds(300))),target(1L),clock.instant().plusSeconds(300));
  jdbc.update("UPDATE user_auth_credential SET credential_generation=credential_generation+1 WHERE user_id=7 AND realm_key='TENANT:1'");
  try(var admitted=VerifiedCredentialContext.bind(original)){reject(()->tx.executeWithoutResult(status->provider.capture(subject)));}
  System.out.println("OWNED SQL PASS: actual original password; absent TOTP; exactscope rejection; expired optional recency preserves original delegated consent; official point/query same risk and absent-provider denial; unconfigured-device schema rejection; phase expiry rollback; original strong token revocation; original credential generation revocation. Actual133/183/408 only, not full App/source.");
 }
 void pointQueryAgreement(TransactionTemplate tx,TrustedRiskFactsPort provider,TrustedRiskFactsPort.SubjectBinding subject){
  String action="risk:test:read",point="risk.test.read";var schema=new AttributeSchema(Map.of());
  var registry=new OperationRegistry(List.of(new OperationRegistry.Operation(action,"test",Set.of(point),schema)));
  var condition=new PolicyModel.Equal(TrustedRiskAttributes.AUTHENTICATION,new PolicyModel.Text("RECENT"));
  var policy=new PolicyModel.Policy("risk-policy",subject.scope(),action,"test",PolicyModel.Effect.ALLOW,condition,Set.of());
  var bundle=new PolicyBundle(1,List.of(policy),registry,Set.of(),List.of());
  var grant=new PolicyModel.Grant("controlled-test-grant","controlled-test-source","7",subject.scope(),action,"test",new PolicyModel.Constant(true),issuedAt,issuedAt.plusSeconds(3600));
  jdbc.execute("CREATE TABLE risk_projection(id BIGINT PRIMARY KEY,tenant_id BIGINT)");jdbc.execute("INSERT INTO risk_projection VALUES(1,1),(2,2)");
  try(var admitted=VerifiedCredentialContext.bind(original);var risk=TrustedRiskFactsPip.bind(provider)){
   tx.executeWithoutResult(status->{var request=new PolicyModel.Request("7",subject.scope(),subject.scope(),action,"test",true,Map.of(),clock.instant());
    var pep=new PbacExecutionService(registry,ignored->new PbacExecutionService.Snapshot("1",request,List.of(grant),bundle,1,clock.instant(),original.authorityUntil()),clock,record->{},Map.of());
    check(pep.execute(new PbacExecutionService.Invocation(point,"1"),()->true),"actual provider point allows");
    var plan=new SqlPolicyQueryCompiler().compile(request,List.of(grant),List.of(policy),List.of(),new SqlPolicyQueryCompiler.Bindings("r.tenant_id",Map.of(),schema),original.authorityUntil());
    check(new NamedParameterJdbcTemplate(source).queryForObject("SELECT COUNT(*) FROM risk_projection r WHERE "+plan.predicate(),plan.parameters(),Integer.class)==1,"actual provider SQL same allow and scope");
   });
  }
  tx.executeWithoutResult(status->{var request=new PolicyModel.Request("7",subject.scope(),subject.scope(),action,"test",true,Map.of(TrustedRiskAttributes.AUTHENTICATION,new PolicyModel.Text("RECENT")),clock.instant());
   var pep=new PbacExecutionService(registry,ignored->new PbacExecutionService.Snapshot("1",request,List.of(grant),bundle,1,clock.instant(),original.authorityUntil()),clock,record->{},Map.of());
   try{pep.execute(new PbacExecutionService.Invocation(point,"1"),()->true);throw new AssertionError("No provider point must deny");}catch(PbacExecutionService.AuthorizationRejected expected){}
   var plan=new SqlPolicyQueryCompiler().compile(request,List.of(grant),List.of(policy),List.of(),new SqlPolicyQueryCompiler.Bindings("r.tenant_id",Map.of(),schema),original.authorityUntil());
   check(new NamedParameterJdbcTemplate(source).queryForObject("SELECT COUNT(*) FROM risk_projection r WHERE "+plan.predicate(),plan.parameters(),Integer.class)==0,"no provider SQL deny client spoof");
  });
  try{schema.validate(new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"deviceRisk"),new PolicyModel.Text("TRUSTED")));throw new AssertionError("Unconfigured device cannot activate");}catch(IllegalArgumentException expected){}
 }
 static void check(boolean valid,String reason){if(!valid)throw new AssertionError(reason);}
 static void reject(Runnable action){try{action.run();throw new AssertionError("Expected typed original credential rejection");}catch(VerifiedCredentialContext.Rejected expected){}}
}
