package com.tiny.platform.core.oauth.testing;

import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.TenantContextContract;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.*;
import com.tiny.platform.identityaccess.domain.security.TokenSecurityState;
import java.time.*;
import java.util.*;
import org.springframework.mock.web.MockHttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

/** Explicit provider-port fixtures. Does not claim cryptographic, database or production-chain verification. */
public final class NativeAuthenticationUnitFixture {
    public static final Clock CLOCK=Clock.systemUTC();
    public static final String VERSION="a".repeat(64);
    private NativeAuthenticationUnitFixture(){}
    public static CredentialRealmProof proof(long user,Long tenant,String factor){
        String scope=tenant==null?"PLATFORM":"TENANT";
        return new CredentialRealmProof(user,factor.equals("FACTOR_PASSWORD")?17:18,1,new CredentialRealmProof.Realm(tenant==null?CredentialRealmProof.Kind.PLATFORM:CredentialRealmProof.Kind.TENANT,tenant),factor,CLOCK.instant().minusSeconds(1).truncatedTo(java.time.temporal.ChronoUnit.SECONDS),new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,scope,tenant,tenant,"1",Instant.EPOCH));
    }
    public static VerifiedCredentialContext.Snapshot snapshot(List<CredentialRealmProof> proofs,ActiveScopeCredentialAcceptance.Target target,Instant until){return new VerifiedCredentialContext.Snapshot(proofs.getFirst().subjectId(),target.tenantId(),target.scopeType(),target.scopeId(),VERSION,Instant.EPOCH,until,until,proofs,VerifiedCredentialContext.Kind.REQUEST);}
    public static MultiFactorAuthenticationToken authentication(long user,Long tenant,String name,Set<MultiFactorAuthenticationToken.AuthenticationFactorType> factors){
        var proofs=factors.stream().map(f->proof(user,tenant,"FACTOR_"+f.name())).toList();
        var authorities=AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(new SimpleGrantedAuthority("ROLE_USER")),proofs);
        var token=new MultiFactorAuthenticationToken(name,null,MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,factors,authorities);
        token.setDetails(new SecurityUser(user,tenant,name,null,List.of(new SimpleGrantedAuthority("ROLE_USER")),true,true,true,true,"perm-v1"));
        token.setOriginalAuthentication(snapshot(proofs,new ActiveScopeCredentialAcceptance.Target(tenant==null?"PLATFORM":"TENANT",tenant,tenant),CLOCK.instant().plusSeconds(300)));return token;
    }
    public static void stamp(HttpSession session,MultiFactorAuthenticationToken token){
        var original=token.getOriginalAuthentication();session.setMaxInactiveInterval(300);
        session.setAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY,original.tenantId());session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY,original.scopeType());session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY,original.scopeId());
        SessionTokenSecurityState.stampAcceptedScope(session,original);SessionAuthenticationLifetime.installVerifiedLogin(session,original.originalFactors().getFirst().verifiedAt(),original.authenticationUntil(),CLOCK.instant());
    }
    public static TokenSecurityStateService strongStates(){var state=mock(TokenSecurityStateService.class);lenient().when(state.resolveEffectiveState(anyLong(),nullable(Long.class),anyString(),nullable(Long.class))).thenAnswer(i->new TokenSecurityState(i.getArgument(0),i.getArgument(1),i.getArgument(2),i.getArgument(3),VERSION,LocalDateTime.of(1970,1,1,0,0),1,1));return state;}
    public static CredentialAuthenticationAcceptance admission(){
        var admission=mock(CredentialAuthenticationAcceptance.class);
        lenient().when(admission.validateOriginal(anyList(),any())).thenAnswer(i->{VerifiedCredentialContext.Snapshot value=i.getArgument(1);if(!CLOCK.instant().isBefore(value.authorityUntil()))throw new VerifiedCredentialContext.Rejected("Expired fixture original evidence");return value.authorityUntil();});
        lenient().when(admission.acceptFresh(anyList(),any(),any())).thenAnswer(i->snapshot(i.getArgument(0),i.getArgument(1),i.getArgument(2)));
        return admission;
    }
    public static CredentialTotpVerifier totp(){var verifier=mock(CredentialTotpVerifier.class);lenient().when(verifier.verify(any(),any(),anyString(),any())).thenAnswer(i->{CredentialRealmProof password=i.getArgument(0);ActiveScopeCredentialAcceptance.Target target=i.getArgument(1);if(!"123456".equals(i.getArgument(2)))throw new VerifiedCredentialContext.Rejected("Wrong fixture TOTP");return proof(password.subjectId(),target.tenantId(),"FACTOR_TOTP");});return verifier;}
}
