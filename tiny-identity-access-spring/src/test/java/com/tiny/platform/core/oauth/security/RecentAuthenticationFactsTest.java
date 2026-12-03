package com.tiny.platform.core.oauth.security;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.*;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import com.tiny.platform.core.oauth.model.SecurityUser;
import static org.assertj.core.api.Assertions.assertThat;
class RecentAuthenticationFactsTest {
 static final Instant NOW=Instant.parse("2026-09-20T00:00:00Z");static final Duration AGE=Duration.ofMinutes(5);
 CredentialRealmProof proof(long actor,Instant at){return new CredentialRealmProof(actor,17,1,new CredentialRealmProof.Realm(CredentialRealmProof.Kind.TENANT,11L),"FACTOR_TOTP",at,new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,"TENANT",11L,11L,"1",Instant.EPOCH));}
 UsernamePasswordAuthenticationToken token(Collection<? extends org.springframework.security.core.GrantedAuthority> authorities){var token=UsernamePasswordAuthenticationToken.authenticated("owned",null,authorities);token.setDetails(new SecurityUser(7L,11L,"owned",null,List.of(),Set.of(),true,true,true,true,"owned-pv"));return token;}
 @Test void expiryIsExclusiveAndNeverDependsOnReadingTheTokenAgain(){var token=token(AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),List.of(proof(7,NOW))));assertThat(RecentAuthenticationFacts.evaluate(token,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,NOW.plusSeconds(299),AGE).state()).isEqualTo(RecentAuthenticationFacts.State.RECENT);assertThat(RecentAuthenticationFacts.evaluate(token,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,NOW.plus(AGE),AGE).state()).isEqualTo(RecentAuthenticationFacts.State.EXPIRED);}
 @Test void unverifiedUntimedBareAndFutureFactorsAreUnknown(){var bare=token(List.of(FactorGrantedAuthority.withAuthority("FACTOR_TOTP").issuedAt(NOW).build()));var untimed=token(List.of(new SimpleGrantedAuthority("FACTOR_TOTP")));var future=token(AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),List.of(proof(7,NOW.plusSeconds(1)))));for(var token:List.of(bare,untimed,future,UsernamePasswordAuthenticationToken.unauthenticated("owned",null)))assertThat(RecentAuthenticationFacts.evaluate(token,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,NOW,AGE).state()).isEqualTo(RecentAuthenticationFacts.State.UNKNOWN);}
 @Test void wrongActorMismatchedTimestampAndDifferentAdmittedOriginalAreUnknown(){var other=token(AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),List.of(proof(8,NOW))));assertThat(RecentAuthenticationFacts.evaluate(other,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,NOW,AGE).state()).isEqualTo(RecentAuthenticationFacts.State.UNKNOWN);var mismatched=token(List.of(FactorGrantedAuthority.withAuthority("FACTOR_TOTP").issuedAt(NOW.minusSeconds(1)).build(),new RealmVerifiedFactorAuthority(proof(7,NOW))));assertThat(RecentAuthenticationFacts.evaluate(mismatched,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,NOW,AGE).state()).isEqualTo(RecentAuthenticationFacts.State.UNKNOWN);var token=token(AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),List.of(proof(7,NOW))));var admitted=new VerifiedCredentialContext.Snapshot(7L,11L,"TENANT",11L,"a".repeat(64),Instant.EPOCH,NOW.plusSeconds(300),NOW.plusSeconds(300),List.of(proof(7,NOW.minusSeconds(1))),VerifiedCredentialContext.Kind.REQUEST);try(var bound=VerifiedCredentialContext.bind(admitted)){assertThat(RecentAuthenticationFacts.evaluate(token,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,NOW,AGE).state()).isEqualTo(RecentAuthenticationFacts.State.UNKNOWN);}}
 @Test void recencyCalculatorHasNoDefaultAndUsesExclusiveConfiguredBoundary(){
  assertThat(RecentAuthenticationFacts.evaluateVerifiedAt(NOW,NOW.plusSeconds(44),Duration.ofSeconds(45)).state()).isEqualTo(RecentAuthenticationFacts.State.RECENT);
  assertThat(RecentAuthenticationFacts.evaluateVerifiedAt(NOW,NOW.plusSeconds(45),Duration.ofSeconds(45)).state()).isEqualTo(RecentAuthenticationFacts.State.EXPIRED);
  assertThat(RecentAuthenticationFacts.evaluateVerifiedAt(null,NOW,AGE).state()).isEqualTo(RecentAuthenticationFacts.State.UNKNOWN);
  assertThat(RecentAuthenticationFacts.evaluateVerifiedAt(NOW.plusSeconds(1),NOW,AGE).state()).isEqualTo(RecentAuthenticationFacts.State.UNKNOWN);
  org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,()->RecentAuthenticationFacts.evaluateVerifiedAt(NOW,NOW,Duration.ZERO));
 }
}
