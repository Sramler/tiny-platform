package com.tiny.platform.core.oauth.security;

import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.infrastructure.auth.user.domain.User;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.*;
import jakarta.servlet.http.*;
import java.util.*;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.context.SecurityContextRepository;

/** Session promotion retains original provenance/deadline and adds only actually verified material evidence. */
public final class MultiFactorAuthenticationSessionManager {
    private final UserDetailsService users;private final SecurityContextRepository contexts;
    private final CredentialAuthenticationAcceptance admission;private final CredentialTotpVerifier totp;
    public MultiFactorAuthenticationSessionManager(UserDetailsService users,SecurityContextRepository contexts,CredentialAuthenticationAcceptance admission,CredentialTotpVerifier totp){this.users=Objects.requireNonNull(users);this.contexts=Objects.requireNonNull(contexts);this.admission=Objects.requireNonNull(admission);this.totp=Objects.requireNonNull(totp);}
    public void promoteToFullyAuthenticated(User user,HttpServletRequest request,HttpServletResponse response){if(!tryPromoteToFullyAuthenticated(user,request,response,null))throw rejected();}
    public boolean verifyAndPromoteTotp(User user,String code,HttpServletRequest request,HttpServletResponse response){
        var original=original(user,request,response);var passwords=original.originalFactors().stream().filter(p->p.factorAuthority().equals("FACTOR_PASSWORD")).toList();if(passwords.size()!=1)throw rejected();
        admission.validateOriginal(original.originalFactors(),admittedRequest(original));
        var verified=totp.verify(passwords.getFirst(),new ActiveScopeCredentialAcceptance.Target(original.scopeType(),original.tenantId(),original.scopeId()),code,admittedRequest(original).authorityUntil());
        return tryPromoteToFullyAuthenticated(user,request,response,verified);
    }
    public boolean tryPromoteToFullyAuthenticated(User user,HttpServletRequest request,HttpServletResponse response,CredentialRealmProof additional){
        var original=original(user,request,response);admission.validateOriginal(original.originalFactors(),admittedRequest(original));
        var factors=new ArrayList<>(original.originalFactors());if(additional!=null){if(additional.subjectId()!=original.subjectId()||!additional.factorAuthority().equals("FACTOR_TOTP"))throw rejected();factors.removeIf(p->p.factorAuthority().equals(additional.factorAuthority()));factors.add(additional);}
        var accepted=admission.acceptFresh(factors,new ActiveScopeCredentialAcceptance.Target(original.scopeType(),original.tenantId(),original.scopeId()),original.authenticationUntil());
        if(!accepted.tokenSecurityVersion().equals(original.tokenSecurityVersion())||!accepted.tokenNotBefore().equals(original.tokenNotBefore())||accepted.authenticationUntil().isAfter(original.authenticationUntil()))throw rejected();
        var details=users.loadUserByUsername(user.getUsername());if(!(details instanceof SecurityUser principal)||!Objects.equals(principal.getUserId(),user.getId())||!Objects.equals(principal.getActiveTenantId(),original.tenantId()))throw rejected();
        var complete=EnumSet.noneOf(MultiFactorAuthenticationToken.AuthenticationFactorType.class);for(var proof:factors)complete.add(MultiFactorAuthenticationToken.AuthenticationFactorType.from(proof.factorAuthority().substring("FACTOR_".length())));
        var next=new MultiFactorAuthenticationToken(user.getUsername(),null,MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,complete,AuthenticationFactorAuthorities.recordVerifiedFactors(principal.getAuthorities(),factors));next.setDetails(NativeAuthenticatedPrincipal.withoutMaterial(principal));next.setOriginalAuthentication(accepted);next.eraseCredentials();
        // The immutable absolute login marker remains unchanged. No fallback context/session implementation is installed.
        admission.validateOriginal(original.originalFactors(),admittedRequest(original));
        request.changeSessionId();var context=SecurityContextHolder.createEmptyContext();context.setAuthentication(next);
        contexts.saveContext(context,request,response);SessionTokenSecurityState.stampAcceptedScope(request.getSession(false),accepted);SecurityContextHolder.setContext(context);return true;
    }
    private VerifiedCredentialContext.Snapshot original(User user,HttpServletRequest request,HttpServletResponse response){
        if(user==null||request==null||response==null||request.getSession(false)==null||!(SecurityContextHolder.getContext().getAuthentication() instanceof MultiFactorAuthenticationToken token))throw rejected();
        var original=token.getOriginalAuthentication();if(original==null||original.subjectId()!=user.getId())throw rejected();
        var session=SessionTokenSecurityState.readOriginal(request.getSession(false),original.subjectId(),original.scopeType(),original.tenantId(),original.scopeId());if(session==null||!session.equals(original))throw rejected();return original;
    }
    private static VerifiedCredentialContext.Snapshot admittedRequest(VerifiedCredentialContext.Snapshot original){
        var request=VerifiedCredentialContext.current();
        if(request==null||request.kind()!=VerifiedCredentialContext.Kind.REQUEST||request.subjectId()!=original.subjectId()||!Objects.equals(request.tenantId(),original.tenantId())||!request.scopeType().equals(original.scopeType())||!Objects.equals(request.scopeId(),original.scopeId())||!request.tokenSecurityVersion().equals(original.tokenSecurityVersion())||!request.tokenNotBefore().equals(original.tokenNotBefore())||!request.originalFactors().equals(original.originalFactors())||!request.authenticationUntil().equals(original.authenticationUntil())||request.authorityUntil().isAfter(original.authorityUntil()))throw rejected();
        return request;
    }
    private static VerifiedCredentialContext.Rejected rejected(){return new VerifiedCredentialContext.Rejected("Original interactive Session evidence required for MFA promotion");}
}
