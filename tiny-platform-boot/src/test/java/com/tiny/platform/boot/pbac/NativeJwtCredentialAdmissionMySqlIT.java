package com.tiny.platform.boot.pbac;

import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import java.time.*;import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import static org.junit.jupiter.api.Assertions.*;

/** Real material verifier and native JWT current admission over the complete owned migration chain. */
class NativeJwtCredentialAdmissionMySqlIT extends OwnedNativeIdentityCommandFixture {
 JdbcCredentialRealmVerifier verifier;JdbcCredentialAuthenticationAcceptance acceptance;NativeJwtCredentialAdmission admission;CredentialRealmProof originalPassword;
 @BeforeEach @Override void prepare()throws Exception{
  clock=Clock.fixed(Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).plusMillis(900),ZoneOffset.UTC);super.prepare();
  originalGlobalPassword();requestScope.close();requestScope=null;VerifiedCredentialContext.clear();TenantContext.clear();SecurityContextHolder.clearContext();
  verifier=new JdbcCredentialRealmVerifier(source,clock,ZoneOffset.UTC,encoder::matches,3,Duration.ofMinutes(1));acceptance=new JdbcCredentialAuthenticationAcceptance(source,clock,ZoneOffset.UTC);admission=new NativeJwtCredentialAdmission(source,clock,"https://owned-grpc.example",acceptance);
  originalPassword=verifier.verifyFreshPassword(7L,target(),"original-password",clock.instant().plusSeconds(300));
 }
 @Test void currentMaterialAdmissionKeepsActualVerifierProofAndFiniteDeadline(){var token=token(originalPassword);try(var boundary=admission.bind(token)){var actual=VerifiedCredentialContext.current();assertEquals(List.of(originalPassword),actual.originalFactors());assertEquals(11L,actual.tenantId());assertEquals(token.getExpiresAt(),actual.authenticationUntil());assertEquals(token.getExpiresAt(),actual.authorityUntil());}assertCleared();}
 @Test void materialGenerationAndPolicyWithdrawalRejectSignedOriginalEvidence(){var token=token(originalPassword);jdbc.update("UPDATE user_auth_credential SET credential_generation=credential_generation+1 WHERE id=?",originalPassword.credentialId());assertThrows(VerifiedCredentialContext.Rejected.class,()->admission.bind(token));assertCleared();jdbc.update("UPDATE user_auth_credential SET credential_generation=credential_generation-1 WHERE id=?",originalPassword.credentialId());jdbc.update("UPDATE user_auth_scope_policy SET is_method_enabled=FALSE WHERE credential_id=? AND scope_key='TENANT:11'",originalPassword.credentialId());assertThrows(VerifiedCredentialContext.Rejected.class,()->admission.bind(token));assertCleared();}
 @Test void sameSecondStrongResetRejectsOldProofButAllowsActuallyReverifiedNewOrigin(){var old=token(originalPassword);Instant cutoff=clock.instant().minusMillis(100);jdbc.update("UPDATE user_token_security_state SET token_version=token_version+1,token_not_before=? WHERE user_id=7 AND scope_type='TENANT' AND normalized_tenant_id=11 AND normalized_scope_id=11",LocalDateTime.ofInstant(cutoff,ZoneOffset.UTC));assertThrows(VerifiedCredentialContext.Rejected.class,()->admission.bind(old));assertCleared();var fresh=verifier.verifyFreshPassword(7L,target(),"original-password",clock.instant().plusSeconds(300));var reissued=token(fresh);assertEquals(reissued.getIssuedAt().getEpochSecond(),cutoff.getEpochSecond());assertTrue(reissued.getIssuedAt().isBefore(cutoff));try(var boundary=admission.bind(reissued)){assertEquals(fresh,VerifiedCredentialContext.current().originalFactors().getFirst());assertEquals(cutoff,VerifiedCredentialContext.current().tokenNotBefore());}assertCleared();}
 private Jwt token(CredentialRealmProof proof){var canonical=acceptance.acceptFresh(List.of(proof),target(),clock.instant().plusSeconds(300));var factor=new LinkedHashMap<String,Object>();factor.put("authority",proof.factorAuthority());factor.put("verifiedAt",proof.verifiedAt().toString());factor.put("credentialId",Long.toString(proof.credentialId()));factor.put("credentialGeneration",Long.toString(proof.credentialGeneration()));factor.put("realmKey",proof.realm().key());factor.put("verificationOrigin",VerifiedJwtFactorClaims.encodeOrigin(proof.verificationOrigin()));return Jwt.withTokenValue("verified-decoder-output-fixture").header("alg","RS256").header("typ",NativeAccessTokenAudience.JWT_TYPE).issuer("https://owned-grpc.example").audience(List.of(NativeAccessTokenAudience.NUMBERING)).subject("7").issuedAt(clock.instant().truncatedTo(java.time.temporal.ChronoUnit.SECONDS)).expiresAt(canonical.authenticationUntil()).claim("userId","7").claim("activeScopeType","TENANT").claim("activeTenantId","11").claim("activeScopeId","11").claim("tokenSecurityVersion",canonical.tokenSecurityVersion()).claim("tokenNotBefore",canonical.tokenNotBefore().toString()).claim("verified_factors",List.of(factor)).build();}
 private static ActiveScopeCredentialAcceptance.Target target(){return new ActiveScopeCredentialAcceptance.Target("TENANT",11L,11L);}
 private static void assertCleared(){assertNull(VerifiedCredentialContext.current());assertNull(SecurityContextHolder.getContext().getAuthentication());assertNull(TenantContext.getActiveTenantId());assertNull(TenantContext.getActiveScopeType());}
}
