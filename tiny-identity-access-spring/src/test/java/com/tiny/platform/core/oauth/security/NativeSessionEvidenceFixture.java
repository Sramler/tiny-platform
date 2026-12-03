package com.tiny.platform.core.oauth.security;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.time.*;
import java.util.*;
/** Explicit immutable issuer evidence for session unit contracts; not a database material verifier. */
final class NativeSessionEvidenceFixture {
 static final Instant NOW=Instant.parse("2026-10-08T00:00:00Z");
 static CredentialRealmProof proof(Long tenant,String factor){return new CredentialRealmProof(7L,"FACTOR_PASSWORD".equals(factor)?71L:72L,1L,new CredentialRealmProof.Realm(tenant==null?CredentialRealmProof.Kind.PLATFORM:CredentialRealmProof.Kind.TENANT,tenant),factor,NOW.minusSeconds(20),new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,tenant==null?"PLATFORM":"TENANT",tenant,tenant,"1",Instant.EPOCH));}
 static VerifiedCredentialContext.Snapshot snapshot(Long tenant,List<CredentialRealmProof> factors){return new VerifiedCredentialContext.Snapshot(7L,tenant,tenant==null?"PLATFORM":"TENANT",tenant,"a".repeat(64),Instant.EPOCH,NOW.plusSeconds(300),NOW.plusSeconds(300),factors,VerifiedCredentialContext.Kind.REQUEST);}
 static MultiFactorAuthenticationToken token(VerifiedCredentialContext.Snapshot original){var factors=EnumSet.noneOf(MultiFactorAuthenticationToken.AuthenticationFactorType.class);for(var proof:original.originalFactors())factors.add(MultiFactorAuthenticationToken.AuthenticationFactorType.from(proof.factorAuthority().substring(7)));var token=new MultiFactorAuthenticationToken("actor7",null,MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,factors,AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),original.originalFactors()));token.setOriginalAuthentication(original);return token;}
}
