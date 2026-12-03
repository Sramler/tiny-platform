package com.tiny.platform.infrastructure.auth.user.pbac;
import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Uses the actual identity Context PEP; does not claim JDBC mutation or credential protocol coverage. */
class NativeIdentityActionBoundaryTest {
 @ParameterizedTest @ValueSource(strings={"platform:identity:update","platform:identity:create","platform:self:credential:read","platform:self:profile:read","platform:self:profile:update","platform:self:totp:read","system:self:credential:change","system:self:credential:read","system:self:profile:update","system:self:totp:read"})
 void objectSourceExplicitDenyAndRevocationAreEvaluatedByIdentityPep(String action) {
  var now=Instant.parse("2026-11-05T00:00:00Z");var until=now.plusSeconds(60);
  var registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
  boolean platform=action.startsWith("platform:");var scope=new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":"11");
  var owner=new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId"),new PolicyModel.Text("7"));
  var grant=new PolicyModel.Grant("g","s","7",scope,action,"native-identity",owner,now.minusSeconds(1),until,new PolicyModel.SourceAuthorization("proof",scope,action,"native-identity",List.of()));
  var original=mock(VerifiedCredentialContext.Snapshot.class);when(original.authorityUntil()).thenReturn(until);
  var authority=new NativeIdentityAuthority(mock(DataSource.class),mock(PlatformTransactionManager.class),mock(JdbcPolicyReleaseStore.class),registry,Clock.fixed(now,ZoneOffset.UTC),ZoneOffset.UTC,Duration.ofMinutes(5),ignored->{});
  var risk=mock(TrustedRiskFactsPort.class);when(risk.verifyOperation(any(),any())).thenReturn(until);
  TransactionSynchronizationManager.initSynchronization();
  try(var bound=VerifiedCredentialContext.bind(original);var verification=TrustedRiskFactsPip.bind(risk)) {
   var release=new PolicyRelease(1,List.of(),List.of());
   var context=authority.new Context(7,platform?null:11L,platform?"PLATFORM":"TENANT",scope,release,release.compile(registry,Set.of()),List.of(grant),until);
   assertDoesNotThrow(()->context.decide(action,"7",Map.of(owner.attribute(),new PolicyModel.Text("7"))));
   assertThrows(PbacExecutionService.AuthorizationRejected.class,()->context.decide(action,"8",Map.of(owner.attribute(),new PolicyModel.Text("8"))));
   if(action.equals(registry.requireExecutionPoint("identity.global.edit-read").action())){
    var proposed=new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedDefinitionSha256"),new PolicyModel.Text("future-definition"));
    var mutationOnly=new PolicyModel.Grant("m","s","7",scope,action,"native-identity",new PolicyModel.All(List.of(owner,proposed)),now.minusSeconds(1),until,new PolicyModel.SourceAuthorization("proof",scope,action,"native-identity",List.of()));
    var mutationContext=authority.new Context(7,null,"PLATFORM",scope,release,release.compile(registry,Set.of()),List.of(mutationOnly),until);
    assertThrows(PbacExecutionService.AuthorizationRejected.class,()->mutationContext.decide(action,"7",Map.of(owner.attribute(),new PolicyModel.Text("7")),"identity.global.edit-read"),"No proposed definition exists when opening the editor");
   }
   var revoked=authority.new Context(7,platform?null:11L,platform?"PLATFORM":"TENANT",scope,release,release.compile(registry,Set.of()),List.of(),until);
   assertThrows(PbacExecutionService.AuthorizationRejected.class,()->revoked.decide(action,"7",Map.of(owner.attribute(),new PolicyModel.Text("7"))));
   var denied=new PolicyRelease(2,List.of(new PolicyModel.Policy("deny",scope,action,"native-identity",PolicyModel.Effect.DENY,new PolicyModel.Constant(true),Set.of())),List.of());
   var blocked=authority.new Context(7,platform?null:11L,platform?"PLATFORM":"TENANT",scope,denied,denied.compile(registry,Set.of()),List.of(grant),until);
   assertThrows(PbacExecutionService.AuthorizationRejected.class,()->blocked.decide(action,"7",Map.of(owner.attribute(),new PolicyModel.Text("7"))));
  } finally {TransactionSynchronizationManager.clearSynchronization();VerifiedCredentialContext.clear();}
 }
}
