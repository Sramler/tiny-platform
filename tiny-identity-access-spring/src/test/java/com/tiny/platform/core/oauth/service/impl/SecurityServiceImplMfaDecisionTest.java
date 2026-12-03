package com.tiny.platform.core.oauth.service.impl;
import com.tiny.platform.core.oauth.config.MfaProperties;
import com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.infrastructure.auth.user.domain.User;
import com.tiny.platform.infrastructure.auth.user.domain.UserAuthenticationMethod;
import com.tiny.platform.infrastructure.auth.user.service.UserAuthenticationMethodProfileService;
import com.tiny.platform.infrastructure.auth.user.support.UserAuthenticationMethodProfiles;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
/** Read-only challenge contract; SQL material validation is separately exercised by the native verifier. */
class SecurityServiceImplMfaDecisionTest {
 private final Clock clock=Clock.fixed(Instant.parse("2026-10-08T00:00:00Z"),ZoneOffset.UTC);
 private final UserAuthenticationMethodProfileService profiles=mock(UserAuthenticationMethodProfileService.class);
 @AfterEach void clear(){TenantContext.clear();SecurityContextHolder.clearContext();VerifiedCredentialContext.clear();}
 @Test void noneNeverRequiresTotpEvenWhenConfigured(){try(var original=authenticated(false)){assertThat(service("NONE",true,true,null).getSecurityStatus(user())).containsEntry("disableMfa",true).containsEntry("requireTotp",false);}}
 @Test void optionalUnboundAndPendingNeverForceEnrollmentOrInventFactors(){try(var original=authenticated(false)){for(boolean bound:List.of(false,true)){var status=service("OPTIONAL",bound,false,null).getSecurityStatus(user());assertThat(status).containsEntry("forceMfa",false).containsEntry("requireTotp",false);assertThat(status).doesNotContainKeys("skipMfaRemind","secret","otpauthUri");}assertThat(SecurityContextHolder.getContext().getAuthentication().getAuthorities()).extracting(org.springframework.security.core.GrantedAuthority::getAuthority).doesNotContain("FACTOR_TOTP");}}
 @Test void optionalActiveTotpRequiresChallengeUntilOriginalVerifiedFactorCompleted(){try(var original=authenticated(false)){assertThat(service("OPTIONAL",true,true,null).getSecurityStatus(user())).containsEntry("requireTotp",true);}try(var original=authenticated(true)){assertThat(service("OPTIONAL",true,true,null).getSecurityStatus(user())).containsEntry("requireTotp",false);}}
 @Test void requiredUnboundAndPendingRemainForcedWithoutPromotingAnything(){try(var original=authenticated(false)){for(boolean bound:List.of(false,true))assertThat(service("REQUIRED",bound,false,null).getSecurityStatus(user())).containsEntry("forceMfa",true).containsEntry("requireTotp",true);assertThat(SecurityContextHolder.getContext().getAuthentication().getAuthorities()).extracting(org.springframework.security.core.GrantedAuthority::getAuthority).doesNotContain("FACTOR_TOTP");}}
 @Test void configuredBusinessZoneExpiryIsExactAndStatusNeverContainsSecret(){try(var original=authenticated(false)){var expires=LocalDateTime.ofInstant(clock.instant(),ZoneId.of("Asia/Shanghai"));assertThat(service("OPTIONAL",true,true,expires).getSecurityStatus(user())).containsEntry("totpActivated",false).containsEntry("requireTotp",false);assertThat(service("OPTIONAL",true,true,expires.plusSeconds(1)).getSecurityStatus(user())).containsEntry("totpActivated",true).doesNotContainKeys("secret","authenticationConfiguration","password");}}
 @Test void missingOrMismatchedOriginalActorScopeCannotReadStatus(){assertThatThrownBy(()->service("NONE",false,false,null).getSecurityStatus(user())).isInstanceOf(NullPointerException.class);try(var original=authenticated(false)){TenantContext.setActiveTenantId(2L);assertThatThrownBy(()->service("NONE",false,false,null).getSecurityStatus(user())).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);}}
 private SecurityServiceImpl service(String mode,boolean bound,boolean activated,LocalDateTime expires){var p=new MfaProperties();p.setMode(mode);var method=new UserAuthenticationMethod();method.setUserId(7L);method.setTenantId(1L);method.setAuthenticationProvider("LOCAL");method.setAuthenticationType("TOTP");method.setIsMethodEnabled(true);method.setAuthenticationConfiguration(Map.of("activated",activated,"secret","fixture-private-not-returned"));method.setExpiresAt(expires);when(profiles.findEffectiveMethodProfile(7L,"TENANT",1L,"LOCAL","TOTP")).thenReturn(bound?Optional.of(UserAuthenticationMethodProfiles.from(method)):Optional.empty());return new SecurityServiceImpl(profiles,p,clock,"Asia/Shanghai");}
 private VerifiedCredentialContext.Scope authenticated(boolean totp){TenantContext.setActiveTenantId(1L);TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveScopeId(1L);var origin=new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,"TENANT",1L,1L,"1",Instant.EPOCH);var pw=new CredentialRealmProof(7L,71L,1L,new CredentialRealmProof.Realm(CredentialRealmProof.Kind.TENANT,1L),"FACTOR_PASSWORD",clock.instant(),origin);var factors=new ArrayList<CredentialRealmProof>();factors.add(pw);if(totp)factors.add(new CredentialRealmProof(7L,72L,1L,pw.realm(),"FACTOR_TOTP",clock.instant(),origin));SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated("owned-actor",null,AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),factors)));return VerifiedCredentialContext.bind(new VerifiedCredentialContext.Snapshot(7L,1L,"TENANT",1L,"a".repeat(64),Instant.EPOCH,clock.instant().plusSeconds(300),clock.instant().plusSeconds(300),factors,VerifiedCredentialContext.Kind.REQUEST));}
 private User user(){var user=new User();user.setId(7L);return user;}
}
