package com.tiny.platform.core.oauth.security;

import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.time.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PolicyPublicationRecentTotpTest {
 private static Instant recent(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy policy,VerifiedCredentialContext.Snapshot original,Instant now) {
  return new NativeOriginalAuthenticationProof(org.mockito.Mockito.mock(com.tiny.platform.identityaccess.application.port.CredentialAuthenticationAcceptance.class),policy).requireRecentTotp(original,now);
 }
 private static final Instant NOW=Instant.parse("2026-10-22T15:00:00Z");
 private VerifiedCredentialContext.Snapshot snapshot(Instant verified,boolean totp) {
  var origin=new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,"PLATFORM",null,null,"1",Instant.EPOCH);
  var proof=new CredentialRealmProof(1481,1,1,new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL,null),totp?"FACTOR_TOTP":"FACTOR_PASSWORD",verified,origin);
  return new VerifiedCredentialContext.Snapshot(1481,null,"PLATFORM",null,"a".repeat(64),Instant.EPOCH,NOW.plusSeconds(1800),NOW.plusSeconds(1800),List.of(proof),VerifiedCredentialContext.Kind.REQUEST);
 }
 @Test void originalVerificationTimeDefinesExactFiveMinuteDeadline() {
  var original=snapshot(NOW.minusSeconds(299),true);
  assertEquals(NOW.plusSeconds(1),recent(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),original,NOW));
  assertThrows(com.tiny.platform.identityaccess.application.port.OriginalAuthenticationProof.RecentTotpRequired.class,()->recent(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),original,NOW.plusSeconds(1)));
 }
 @Test void expiredProofIsNotRefreshedByCurrentRequestOrLongerSession() {
  var original=snapshot(NOW.minusSeconds(301),true);
  assertThrows(com.tiny.platform.identityaccess.application.port.OriginalAuthenticationProof.RecentTotpRequired.class,()->recent(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),original,NOW));
  assertEquals(NOW.minusSeconds(301),original.originalFactors().getFirst().verifiedAt());
 }
 @Test void passwordOrMissingTotpDoesNotSubstituteForTotp() {
  assertThrows(com.tiny.platform.identityaccess.application.port.OriginalAuthenticationProof.RecentTotpRequired.class,()->recent(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),snapshot(NOW,false),NOW));
 }
 @Test void futureProofRejectsClockRegression() {
  assertThrows(com.tiny.platform.identityaccess.application.port.OriginalAuthenticationProof.RecentTotpRequired.class,()->recent(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),snapshot(NOW.plusSeconds(1),true),NOW));
 }
 @Test void configuredOneMinuteBudgetUsesOriginalVerificationAndExactBoundary() {
  var policy=new com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy(Duration.ofMinutes(10),Duration.ofMinutes(1));
  var original=snapshot(NOW.minusSeconds(59),true);
  assertEquals(NOW.plusSeconds(1),recent(policy,original,NOW));
  assertThrows(com.tiny.platform.identityaccess.application.port.OriginalAuthenticationProof.RecentTotpRequired.class,
      ()->recent(policy,original,NOW.plusSeconds(1)));
  assertEquals(NOW.minusSeconds(59),original.originalFactors().getFirst().verifiedAt());
 }
 @Test void originalCredentialLockDelegatesWithoutExtendingDeadline() {
  var acceptance=org.mockito.Mockito.mock(com.tiny.platform.identityaccess.application.port.CredentialAuthenticationAcceptance.class);
  var original=snapshot(NOW.minusSeconds(59),true);
  var deadline=NOW.plusSeconds(7);
  org.mockito.Mockito.when(acceptance.lockOriginalWithinTransaction(original)).thenReturn(deadline);
  var proof=new NativeOriginalAuthenticationProof(acceptance,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults());
  assertEquals(deadline,proof.lockWithinTransaction(original));
  org.mockito.Mockito.verify(acceptance).lockOriginalWithinTransaction(original);
  org.mockito.Mockito.verifyNoMoreInteractions(acceptance);
 }
}
