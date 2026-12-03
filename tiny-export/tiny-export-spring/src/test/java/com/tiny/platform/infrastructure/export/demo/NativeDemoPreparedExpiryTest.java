package com.tiny.platform.infrastructure.export.demo;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class NativeDemoPreparedExpiryTest {
 private final Instant now=Instant.parse("2026-10-31T00:00:00Z");
 private VerifiedCredentialContext.Snapshot original(List<CredentialRealmProof> factors){var all=new ArrayList<>(factors);all.add(new CredentialRealmProof(1481,2,1,new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL,null),"FACTOR_PASSWORD",now.minusSeconds(600),new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,"PLATFORM",null,null,"1",Instant.EPOCH)));return new VerifiedCredentialContext.Snapshot(1481,null,"PLATFORM",null,"a".repeat(64),Instant.EPOCH,now.plusSeconds(1800),now.plusSeconds(1800),all,VerifiedCredentialContext.Kind.REQUEST);}
 private CredentialRealmProof totp(Instant at){return new CredentialRealmProof(1481,1,1,new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL,null),"FACTOR_TOTP",at,new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,"PLATFORM",null,null,"1",Instant.EPOCH));}
 @Test void ordinaryConfirmationNeedsNoTotpAndIgnoresIncidentalTotpExpiry(){
  for(var factors:List.of(List.<CredentialRealmProof>of(),List.of(totp(now.minusSeconds(299))),List.of(totp(now.minusSeconds(301)))))
   assertEquals(now.plusSeconds(300),JdbcNativeDemoPreparedCommands.expiresAt(now,original(factors),List.of(),now.plusSeconds(1000)));
 }
 @Test void originalSourceDeadlineStillBoundsOrdinaryConfirmation(){assertEquals(now.plusSeconds(1),JdbcNativeDemoPreparedCommands.expiresAt(now,original(List.of()),List.of(),now.plusSeconds(1)));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->JdbcNativeDemoPreparedCommands.expiresAt(now,original(List.of()),List.of(),now));}
 @Test void generatedConfirmationAlsoRetainsOnlyTheFiniteOriginalSourceAndInputLifetime(){
  assertEquals(now.plusSeconds(300),JdbcNativeDemoPreparedCommands.expiresAt(now,original(List.of()),List.of(),now.plusSeconds(1000)));
  assertEquals(now.plusSeconds(300),JdbcNativeDemoPreparedCommands.expiresAt(now,original(List.of(totp(now.minusSeconds(299)))),List.of(),now.plusSeconds(1000)));
 }
}
