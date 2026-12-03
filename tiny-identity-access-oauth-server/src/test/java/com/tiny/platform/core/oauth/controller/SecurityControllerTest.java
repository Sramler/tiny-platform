package com.tiny.platform.core.oauth.controller;
import com.tiny.platform.core.oauth.config.FrontendProperties;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.service.*;
import com.tiny.platform.core.oauth.session.UserSessionService;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.*;
import com.tiny.platform.infrastructure.auth.user.domain.User;
import com.tiny.platform.infrastructure.auth.user.repository.UserRepository;
import java.time.*;import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.*;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
/** Actual HTTP factor verification with real SessionManager; database verifier has separate owned SQL coverage. */
class SecurityControllerTest {
 CredentialAuthenticationAcceptance admission;CredentialTotpVerifier verifier;AuthUserResolutionService users;SecurityService challenge;UserRepository repository;AuthenticationAuditService audit;UserSessionService sessions;MockHttpSession session;MockMvc mvc;User user;VerifiedCredentialContext.Snapshot original;CredentialRealmProof totp;
 @BeforeEach void prepare(){
  admission=mock(CredentialAuthenticationAcceptance.class);verifier=mock(CredentialTotpVerifier.class);users=mock(AuthUserResolutionService.class);challenge=mock(SecurityService.class);repository=mock(UserRepository.class);audit=mock(AuthenticationAuditService.class);sessions=mock(UserSessionService.class);
  Instant now=Instant.now();var origin=new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,"TENANT",11L,11L,"1",Instant.EPOCH);
  var password=new CredentialRealmProof(7L,21L,2L,new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL,null),"FACTOR_PASSWORD",now.minusSeconds(20),origin);
  totp=new CredentialRealmProof(7L,22L,3L,new CredentialRealmProof.Realm(CredentialRealmProof.Kind.TENANT,11L),"FACTOR_TOTP",now,origin);
  original=new VerifiedCredentialContext.Snapshot(7L,11L,"TENANT",11L,"a".repeat(64),Instant.EPOCH,now.plusSeconds(300),now.plusSeconds(300),List.of(password),VerifiedCredentialContext.Kind.REQUEST);
  user=new User();user.setId(7L);user.setUsername("actor");user.setEnabled(true);user.setAccountNonExpired(true);user.setAccountNonLocked(true);user.setCredentialsNonExpired(true);
  var principal=new SecurityUser(7L,11L,"actor",null,List.of(),Set.of(),true,true,true,true,"v1");
  var details=mock(org.springframework.security.core.userdetails.UserDetailsService.class);when(details.loadUserByUsername("actor")).thenReturn(principal);
  when(users.resolveUserRecordByIdInScope(7L,11L,"TENANT")).thenReturn(Optional.of(user));when(challenge.getSecurityStatus(user)).thenReturn(Map.of("totpBound",true,"totpActivated",true,"requireTotp",true));
  when(admission.validateOriginal(anyList(),any())).thenAnswer(call->((VerifiedCredentialContext.Snapshot)call.getArgument(1)).authorityUntil());
  when(admission.acceptFresh(anyList(),any(),any())).thenAnswer(call->new VerifiedCredentialContext.Snapshot(7L,11L,"TENANT",11L,original.tokenSecurityVersion(),original.tokenNotBefore(),call.getArgument(2),call.getArgument(2),call.getArgument(0),VerifiedCredentialContext.Kind.REQUEST));
  when(verifier.verify(password,new ActiveScopeCredentialAcceptance.Target("TENANT",11L,11L),"123456",original.authenticationUntil())).thenReturn(totp);
  var manager=new MultiFactorAuthenticationSessionManager(details,new HttpSessionSecurityContextRepository(),admission,verifier);
  var frontend=new FrontendProperties();frontend.setTotpVerifyUrl("redirect:/self/security/totp-verify");frontend.setTotpBindUrl("redirect:/self/security/totp-bind");
  mvc=MockMvcBuilders.standaloneSetup(new SecurityController(repository,challenge,frontend,manager,users,audit,sessions)).build();
  session=new MockHttpSession();session.setMaxInactiveInterval(1800);SessionTokenSecurityState.stampAcceptedScope(session,original);
  var token=new MultiFactorAuthenticationToken("actor",null,MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,Set.of(MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD),AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),original.originalFactors()));token.setOriginalAuthentication(original);token.setDetails(principal);SecurityContextHolder.getContext().setAuthentication(token);
  TenantContext.setActiveTenantId(11L);TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveScopeId(11L);VerifiedCredentialContext.bind(original);
 }
 @AfterEach void clear(){VerifiedCredentialContext.clear();SecurityContextHolder.clearContext();TenantContext.clear();}
 @Test void currentChallengeReadNeverReturnsCredentialMaterial()throws Exception{mvc.perform(get("/self/security/status").session(session)).andExpect(status().isOk()).andExpect(jsonPath("$.totpActivated").value(true)).andExpect(jsonPath("$.secretKey").doesNotExist()).andExpect(jsonPath("$.otpauthUri").doesNotExist());verifyNoInteractions(verifier);}
 @Test void jsonCheckUsesActualVerifierAndPersistsOnlyItsOriginalProof()throws Exception{
  mvc.perform(post("/self/security/totp/check").session(session).contentType("application/json").content("{\"totpCode\":\"123456\"}")).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"));
  var next=(MultiFactorAuthenticationToken)SecurityContextHolder.getContext().getAuthentication();assertEquals(original.originalFactors().getFirst(),next.getOriginalAuthentication().originalFactors().getFirst());assertEquals(totp,next.getOriginalAuthentication().originalFactors().getLast());assertEquals(original.authenticationUntil(),next.getOriginalAuthentication().authenticationUntil());assertNull(((SecurityUser)next.getDetails()).getPassword());assertEquals(next.getOriginalAuthentication(),SessionTokenSecurityState.readOriginal(session,7L,"TENANT",11L,11L));assertNotNull(session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY));
  verify(verifier).verify(original.originalFactors().getFirst(),new ActiveScopeCredentialAcceptance.Target("TENANT",11L,11L),"123456",original.authenticationUntil());
 }
 @Test void wrongCodeCannotPromoteAnyFactor()throws Exception{doThrow(new VerifiedCredentialContext.Rejected("wrong")).when(verifier).verify(any(),any(),anyString(),any());mvc.perform(post("/self/security/totp/check").session(session).contentType("application/json").content("{\"totpCode\":\"123456\"}")).andExpect(status().isUnauthorized());assertEquals(original,SessionTokenSecurityState.readOriginal(session,7L,"TENANT",11L,11L));assertNull(session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY));verify(admission,never()).acceptFresh(any(),any(),any());}
 @Test void strictCodeJsonRejectsNumericUnknownAndMalformedValues()throws Exception{for(String body:List.of("{\"totpCode\":123456}","{\"totpCode\":\"123456\",\"verifiedAt\":\"2030\"}","{\"totpCode\":\"12345\"}","{}"))mvc.perform(post("/self/security/totp/check").session(session).contentType("application/json").content(body)).andExpect(status().isBadRequest());verifyNoInteractions(verifier,admission);}
 @Test void oldOwnerWritesAndSkipCannotBeUsedAsAuthenticationBypass()throws Exception{for(String path:List.of("/totp/bind","/totp/unbind","/totp/bind-form","/totp/skip","/skip-mfa-remind"))mvc.perform(post("/self/security"+path).session(session).contentType("application/json").content("{}")).andExpect(status().isNotFound());mvc.perform(get("/self/security/totp/pre-bind").session(session)).andExpect(status().isNotFound());verifyNoInteractions(verifier,admission);}
 @Test void missingOriginalRequestDoesNotReachIdentityOrVerifier()throws Exception{VerifiedCredentialContext.clear();mvc.perform(post("/self/security/totp/check").session(session).contentType("application/json").content("{\"totpCode\":\"123456\"}")).andExpect(status().isUnauthorized());verifyNoInteractions(users,verifier,admission);}
 @Test void wrongSessionOriginalCannotBeRecreatedFromCurrentRequest()throws Exception{SessionTokenSecurityState.clear(session);mvc.perform(post("/self/security/totp/check").session(session).contentType("application/json").content("{\"totpCode\":\"123456\"}")).andExpect(status().isUnauthorized());verifyNoInteractions(verifier,admission);}
 @Test void shorterRequestAuthorityBoundsTotpVerificationWithoutShorteningCanonicalSession()throws Exception{
  var deadline=original.authenticationUntil().minusSeconds(180);VerifiedCredentialContext.clear();
  var held=new VerifiedCredentialContext.Snapshot(original.subjectId(),original.tenantId(),original.scopeType(),original.scopeId(),original.tokenSecurityVersion(),original.tokenNotBefore(),original.authenticationUntil(),deadline,original.originalFactors(),VerifiedCredentialContext.Kind.REQUEST);VerifiedCredentialContext.bind(held);
  when(verifier.verify(original.originalFactors().getFirst(),new ActiveScopeCredentialAcceptance.Target("TENANT",11L,11L),"123456",deadline)).thenReturn(totp);
  mvc.perform(post("/self/security/totp/check").session(session).contentType("application/json").content("{\"totpCode\":\"123456\"}")).andExpect(status().isOk());
  verify(verifier).verify(original.originalFactors().getFirst(),new ActiveScopeCredentialAcceptance.Target("TENANT",11L,11L),"123456",deadline);
  var stored=SessionTokenSecurityState.readOriginal(session,7L,"TENANT",11L,11L);assertEquals(original.authenticationUntil(),stored.authenticationUntil());assertEquals(original.authorityUntil(),stored.authorityUntil());assertEquals(totp,stored.originalFactors().getLast());
 }
 @Test void formCheckPreservesOriginalAbsoluteAndUsesRealTotpVerifier()throws Exception{mvc.perform(post("/self/security/totp/check-form").session(session).param("totpCode","123456").param("redirect","https://external.invalid/leak")).andExpect(status().is3xxRedirection());assertEquals(original.authenticationUntil(),((MultiFactorAuthenticationToken)SecurityContextHolder.getContext().getAuthentication()).getOriginalAuthentication().authenticationUntil());verify(verifier).verify(any(),any(),eq("123456"),eq(original.authenticationUntil()));verify(audit).recordLoginSuccess(eq("actor"),eq(7L),eq("LOCAL"),eq("MFA"),any());}
}
