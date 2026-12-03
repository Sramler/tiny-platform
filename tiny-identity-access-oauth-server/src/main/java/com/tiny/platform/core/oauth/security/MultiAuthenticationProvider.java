package com.tiny.platform.core.oauth.security;

import com.tiny.platform.core.oauth.config.CustomWebAuthenticationDetailsSource;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.ActiveTenantResponseSupport;
import com.tiny.platform.identityaccess.application.port.*;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.infrastructure.auth.user.repository.UserRepository;
import java.time.*;
import java.util.*;
import org.springframework.security.authentication.*;
import org.springframework.security.core.*;
import org.springframework.security.core.userdetails.UserDetailsService;

/** Every factor is verified against current locked realm material before an immutable original login snapshot is created. */
public final class MultiAuthenticationProvider implements AuthenticationProvider {
    private final AuthUserResolutionService users;private final UserDetailsService details;
    private final CredentialRealmVerifier password;private final CredentialTotpVerifier totp;
    private final CredentialAuthenticationAcceptance admission;private final LoginFailurePolicy failures;
    private final UserRepository userRepository;private final Clock clock;private final Duration loginLifetime;
    public MultiAuthenticationProvider(AuthUserResolutionService users,UserDetailsService details,CredentialRealmVerifier password,
            CredentialTotpVerifier totp,CredentialAuthenticationAcceptance admission,LoginFailurePolicy failures,
            UserRepository userRepository,Clock clock,Duration loginLifetime){
        this.users=Objects.requireNonNull(users);this.details=Objects.requireNonNull(details);this.password=Objects.requireNonNull(password);
        this.totp=Objects.requireNonNull(totp);this.admission=Objects.requireNonNull(admission);this.failures=Objects.requireNonNull(failures);
        this.userRepository=Objects.requireNonNull(userRepository);this.clock=Objects.requireNonNull(clock);this.loginLifetime=Objects.requireNonNull(loginLifetime);
        if(loginLifetime.isZero()||loginLifetime.isNegative()||loginLifetime.compareTo(Duration.ofHours(24))>0)throw new IllegalArgumentException("Explicit bounded original login lifetime required");
    }
    @Override public Authentication authenticate(Authentication request){
        if(VerifiedCredentialContext.current()!=null)throw new BadCredentialsException("Fresh login cannot reuse an admitted request");
        String username=request.getName();if(username==null||!username.matches("[A-Za-z0-9_.@-]{1,50}"))throw new BadCredentialsException("Canonical login identity required");
        String type=ActiveTenantResponseSupport.resolveActiveScopeTypeFromRequestContext();Long tenant=ActiveTenantResponseSupport.resolveActiveTenantIdFromRequestContext();
        final ActiveScopeCredentialAcceptance.Target target;
        try{target=new ActiveScopeCredentialAcceptance.Target(type,tenant,ActiveTenantResponseSupport.resolveActiveScopeIdFromRequestContext());}
        catch(IllegalArgumentException invalid){throw new BadCredentialsException("Explicit native login scope required",invalid);}
        var found="PLATFORM".equals(type)?users.resolveUserRecordInPlatform(username):users.resolveUserRecordInActiveTenant(username,tenant);
        var user=found.orElseThrow(()->new BadCredentialsException("Native scope login rejected"));
        var now=LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC);
        if(failures.isManuallyLocked(user))throw new LockedException(failures.buildManualLockMessage());
        String provider="LOCAL",factor="PASSWORD";
        if(request instanceof MultiFactorAuthenticationToken token){provider=token.getAuthenticationProvider();factor=token.getAuthenticationType();}
        else if(request.getDetails() instanceof CustomWebAuthenticationDetailsSource.CustomWebAuthenticationDetails web){provider=web.getAuthenticationProvider();factor=web.getAuthenticationType();}
        if(provider!=null&&!provider.equals("LOCAL")||factor!=null&&!Set.of("PASSWORD","MFA").contains(factor))throw new BadCredentialsException("Native login starts with local password verification");
        String rawPassword;String rawTotp=null;Object credentials=request.getCredentials();
        if(credentials instanceof String value)rawPassword=value;
        else if(credentials instanceof Map<?,?> values){
            if(values.keySet().stream().anyMatch(key->!(key instanceof String text)||!Set.of("password","totp").contains(text))||!(values.get("password") instanceof String value))throw new BadCredentialsException("Strict native factor input required");
            rawPassword=value;Object code=values.get("totp");if(code!=null&&!(code instanceof String))throw new BadCredentialsException("Strict native factor input required");rawTotp=(String)code;
        }else throw new BadCredentialsException("Password required");
        Instant until=clock.instant().plus(loginLifetime);var proofs=new ArrayList<CredentialRealmProof>();
        try{
            var originalPassword=password.verifyFreshPassword(user.getId(),target,rawPassword,until);proofs.add(originalPassword);
            if(rawTotp!=null)proofs.add(totp.verify(originalPassword,target,rawTotp,until));
            var original=admission.acceptFresh(proofs,target,until);
            if(original==null||original.kind()!=VerifiedCredentialContext.Kind.REQUEST||original.subjectId()!=user.getId()||!Objects.equals(original.tenantId(),target.tenantId())||!original.scopeType().equals(target.scopeType())||!Objects.equals(original.scopeId(),target.scopeId())||!original.originalFactors().equals(proofs)||original.authenticationUntil().isAfter(until)||!clock.instant().isBefore(original.authorityUntil()))throw new BadCredentialsException("Native login acceptance must preserve the original verified factors and finite scope deadline");
            var loaded=details.loadUserByUsername(username);if(!(loaded instanceof SecurityUser principal)||!Objects.equals(principal.getUserId(),user.getId())||!Objects.equals(principal.getActiveTenantId(),target.tenantId())||!username.equals(principal.getUsername()))throw new BadCredentialsException("Current native login principal required");
            var completed=EnumSet.of(MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD);if(proofs.size()==2)completed.add(MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP);
            var result=new MultiFactorAuthenticationToken(username,null,MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,completed,AuthenticationFactorAuthorities.recordVerifiedFactors(principal.getAuthorities(),proofs));
            result.setDetails(NativeAuthenticatedPrincipal.withoutMaterial(principal));result.setOriginalAuthentication(original);return result;
        }catch(VerifiedCredentialContext.Rejected|ActiveScopeCredentialAcceptance.TargetReauthenticationRequired rejected){throw new BadCredentialsException("Native scope authentication rejected",rejected);}
    }
    @Override public boolean supports(Class<?> type){return MultiFactorAuthenticationToken.class.isAssignableFrom(type)||UsernamePasswordAuthenticationToken.class.isAssignableFrom(type);}
}
