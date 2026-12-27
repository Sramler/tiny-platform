package com.tiny.platform.core.oauth.config;
import com.tiny.platform.application.controller.user.*;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.controller.SecurityController;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.session.*;
import com.tiny.platform.core.oauth.service.*;
import com.tiny.platform.core.oauth.tenant.*;
import com.tiny.platform.core.oauth.testing.NativeAuthenticationUnitFixture;
import com.tiny.platform.identityaccess.application.port.*;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.domain.security.TokenSecurityState;
import com.tiny.platform.infrastructure.auth.user.domain.User;
import com.tiny.platform.infrastructure.auth.user.repository.UserRepository;
import com.tiny.platform.infrastructure.auth.user.service.*;
import com.tiny.platform.accesscontrol.domain.model.ApiEndpointRequirementDecision;
import com.tiny.platform.tenantmanagement.infrastructure.jpa.repository.TenantRepository;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.*;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.context.*;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.cors.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
/** Actual DefaultSecurityConfig chain+RSA decoder+controllers+typed advice. Native material/source/PDP ports are explicit mock boundaries, separately proven by owned SQL ITs. */
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.MOCK,classes=DefaultSecurityConfigUserEndpointIntegrationTest.SecurityTestApp.class)
@AutoConfigureMockMvc
class DefaultSecurityConfigUserEndpointIntegrationTest {
 @Autowired com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries auditQueries;
 @Autowired MockMvc mvc;@Autowired UserService users;@Autowired UserDetailsService details;
 @Autowired ActiveScopeCredentialAcceptance targets;@Autowired CredentialRealmVerifier verifier;
 @Autowired PermissionVersionService versions;@Autowired TokenSecurityStateService strong;
 @Autowired AuthUserResolutionService identityResolver;@Autowired JwtEncoder encoder;@Autowired CredentialAuthenticationAcceptance originalAdmission;
 static final Clock CLOCK=Clock.systemUTC();
 @BeforeEach void setup(){reset(users,details,targets,verifier,versions,strong,originalAdmission,identityResolver);when(originalAdmission.validateOriginal(anyList(),any())).thenAnswer(call->((VerifiedCredentialContext.Snapshot)call.getArgument(1)).authorityUntil());var account=new User();account.setId(7L);account.setUsername("alice");account.setUserCode("owned-7");account.setEnabled(true);account.setAccountNonExpired(true);account.setAccountNonLocked(true);account.setCredentialsNonExpired(true);when(users.findByUsername("alice")).thenReturn(Optional.of(account));when(identityResolver.resolveUserRecordByIdInScope(eq(7L),nullable(Long.class),anyString())).thenReturn(Optional.of(account));when(identityResolver.resolveUserRecordInPlatform("alice")).thenReturn(Optional.of(account));when(identityResolver.resolveUserRecordInActiveTenant(eq("alice"),anyLong())).thenReturn(Optional.of(account));doAnswer(call->{var target=(ActiveScopeCredentialAcceptance.Target)call.getArgument(1);return NativeAuthenticationUnitFixture.proof(7L,target.tenantId(),"FACTOR_PASSWORD");}).when(verifier).verifyFreshPassword(eq(7L),any(),eq("native-login"),any());when(originalAdmission.acceptFresh(anyList(),any(),any())).thenAnswer(call->{List<CredentialRealmProof> proofs=call.getArgument(0);var target=(ActiveScopeCredentialAcceptance.Target)call.getArgument(1);Instant until=call.getArgument(2);return new VerifiedCredentialContext.Snapshot(7L,target.tenantId(),target.scopeType(),target.scopeId(),version(target.tenantId()),Instant.EPOCH,until,until,proofs,VerifiedCredentialContext.Kind.REQUEST);});when(versions.resolvePermissionsVersion(anyLong(),nullable(Long.class),anyString(),nullable(Long.class))).thenReturn("perm-v1");when(strong.resolveEffectiveState(anyLong(),nullable(Long.class),anyString(),nullable(Long.class))).thenAnswer(call->new TokenSecurityState(call.getArgument(0),call.getArgument(1),call.getArgument(2),call.getArgument(3),version(call.getArgument(1)),LocalDateTime.of(1970,1,1,0,0),1,1));when(details.loadUserByUsername("alice")).thenAnswer(call->new SecurityUser(7L,TenantContext.getActiveTenantId(),"alice",null,List.of(),Set.of(),true,true,true,true,"perm-v1"));when(targets.accept(any(),anyList())).thenAnswer(call->{var target=(ActiveScopeCredentialAcceptance.Target)call.getArgument(0);List<CredentialRealmProof> factors=call.getArgument(1);var original=VerifiedCredentialContext.current();if(factors.stream().noneMatch(p->p.realm().key().equals(target.tenantId()==null?"PLATFORM":"TENANT:"+target.tenantId())))throw new ActiveScopeCredentialAcceptance.TargetReauthenticationRequired(target);var next=new VerifiedCredentialContext.Snapshot(7L,target.tenantId(),target.scopeType(),target.scopeId(),version(target.tenantId()),Instant.EPOCH,original.authenticationUntil(),original.authenticationUntil(),factors,VerifiedCredentialContext.Kind.REQUEST);return new ActiveScopeCredentialAcceptance.AcceptedScope(next,factors);});when(verifier.verifyPassword(anyLong(),any(),anyString())).thenAnswer(call->{if(!"correct-b".equals(call.getArgument(2)))throw new ActiveScopeCredentialAcceptance.TargetVerificationFailed();var target=(ActiveScopeCredentialAcceptance.Target)call.getArgument(1);return NativeAuthenticationUnitFixture.proof(7L,target.tenantId(),"FACTOR_PASSWORD");});}
 @Test void nativeTargetAcceptanceDoesNotConsultLegacyManagementRequirements()throws Exception{
  
  var session=session(1L);
  mvc.perform(post("/sys/users/current/active-scope").session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"scopeType\":\"TENANT\",\"scopeId\":\"2\"}")).andExpect(status().isConflict());
  mvc.perform(post("/sys/users/current/active-scope/reauthenticate").session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"scopeType\":\"TENANT\",\"scopeId\":\"2\",\"password\":\"correct-b\"}")).andExpect(status().isOk());
 }
 @AfterEach void cleanup(){VerifiedCredentialContext.clear();TenantContext.clear();SecurityContextHolder.clearContext();}
 @Test void anonymousCurrentUserAndActiveScopeRemainAuthenticationFailures()throws Exception{mvc.perform(get("/sys/users/current").accept(MediaType.APPLICATION_JSON)).andExpect(status().isUnauthorized());var anonymousScope=new MockHttpSession();anonymousScope.setAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY,1L);anonymousScope.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY,"TENANT");anonymousScope.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY,1L);mvc.perform(post("/sys/users/current/active-scope").session(anonymousScope).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"scopeType\":\"TENANT\",\"scopeId\":\"2\"}").accept(MediaType.APPLICATION_JSON)).andExpect(status().isUnauthorized());verifyNoInteractions(targets,verifier);}
 @Test void originalSessionCurrentReadNeedsNoCsrfButScopeWriteDoes()throws Exception{var session=session(1L);mvc.perform(get("/sys/users/current").session(session).accept(MediaType.APPLICATION_JSON)).andExpect(status().isOk()).andExpect(jsonPath("$.username").value("alice")).andExpect(jsonPath("$.failedLoginCount").doesNotExist()).andExpect(jsonPath("$.lastFailedLoginAt").doesNotExist()).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("VERIFIED_CREDENTIAL:")))).andExpect(jsonPath("$.activeScopeType").value("TENANT"));mvc.perform(post("/sys/users/current/active-scope").session(session).contentType(MediaType.APPLICATION_JSON).content("{\"scopeType\":\"TENANT\",\"scopeId\":\"2\"}")).andExpect(status().isForbidden());verifyNoInteractions(targets);}
 @Test void unknownSessionCannotAdoptCurrentDatabaseStrongState()throws Exception{var session=session(1L);SessionTokenSecurityState.clear(session);mvc.perform(get("/sys/users/current").session(session).accept(MediaType.APPLICATION_JSON)).andExpect(status().isUnauthorized()).andExpect(content().string(org.hamcrest.Matchers.containsString("token_revoked")));verifyNoInteractions(targets);}
 @Test void targetSwitchRequiresActualTargetProofAndDoesNotExtendLogin()throws Exception{var session=session(1L);var original=SessionTokenSecurityState.readOriginal(session,7L,"TENANT",1L,1L);mvc.perform(post("/sys/users/current/active-scope").session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"scopeType\":\"TENANT\",\"scopeId\":\"2\"}")).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TARGET_REAUTHENTICATION_REQUIRED"));assertThat(SessionTokenSecurityState.readOriginal(session,7L,"TENANT",1L,1L)).isEqualTo(original);mvc.perform(post("/sys/users/current/active-scope/reauthenticate").session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"scopeType\":\"TENANT\",\"scopeId\":\"2\",\"password\":\"correct-b\"}")).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.bearerAuthorizationRequired").value(false));var accepted=SessionTokenSecurityState.readOriginal(session,7L,"TENANT",2L,2L);assertThat(accepted.authenticationUntil()).isEqualTo(original.authenticationUntil());assertThat(SessionTokenSecurityState.readOriginal(session,7L,"TENANT",1L,1L)).isNull();var persisted=(SecurityContext)session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);assertThat(((SecurityUser)persisted.getAuthentication().getDetails()).getPassword()).isNull();mvc.perform(get("/sys/users/current").session(session).accept(MediaType.APPLICATION_JSON)).andExpect(status().isOk()).andExpect(jsonPath("$.activeScopeId").value(2));}
 @Test void wrongTargetPasswordIsTyped403AndIllegalRetiredScopeIsTyped400()throws Exception{var session=session(1L);mvc.perform(post("/sys/users/current/active-scope/reauthenticate").session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"scopeType\":\"TENANT\",\"scopeId\":\"2\",\"password\":\"wrong\"}")).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("TARGET_VERIFICATION_FAILED"));mvc.perform(post("/sys/users/current/active-scope").session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"scopeType\":\"ORG\",\"scopeId\":\"2\"}")).andExpect(status().isBadRequest());assertThat(SessionTokenSecurityState.readOriginal(session,7L,"TENANT",1L,1L)).isNotNull();}
 @Test void rejectedTargetPreservesSourceIdentityThroughFilters() throws Exception {
  var held = session(1L);
  var source = SessionTokenSecurityState.readOriginal(held,7L,"TENANT",1L,1L);
  doThrow(new ActiveScopeCredentialAcceptance.TargetUnavailable()).when(targets).accept(eq(new ActiveScopeCredentialAcceptance.Target("TENANT",2L,2L)),anyList());
  mvc.perform(post("/sys/users/current/active-scope").session(held).with(csrf()).contentType(MediaType.APPLICATION_JSON)
      .content("{\"scopeType\":\"TENANT\",\"scopeId\":\"2\"}")).andExpect(status().isForbidden())
      .andExpect(header().string("Cache-Control", "no-store")).andExpect(jsonPath("$.code").value("TARGET_SCOPE_UNAVAILABLE"));
  assertThat(SessionTokenSecurityState.readOriginal(held,7L,"TENANT",1L,1L)).isEqualTo(source);
  mvc.perform(get("/sys/users/current").session(held)).andExpect(status().isOk()).andExpect(jsonPath("$.activeScopeId").value(1));
 }
 @Test void signedBearerReadAndWriteUseOriginalScopeAndRequireNewAuthorizationForB()throws Exception{var original=authentication(1L).getOriginalAuthentication();String signed=signed(original);mvc.perform(get("/sys/users/current").header("Authorization","Bearer "+signed).accept(MediaType.APPLICATION_JSON)).andExpect(status().isOk()).andExpect(jsonPath("$.activeScopeId").value(1));mvc.perform(post("/sys/users/current/active-scope/reauthenticate").header("Authorization","Bearer "+signed).contentType(MediaType.APPLICATION_JSON).content("{\"scopeType\":\"TENANT\",\"scopeId\":\"2\",\"password\":\"correct-b\"}")).andExpect(status().isOk()).andExpect(jsonPath("$.bearerAuthorizationRequired").value(true));}
 @Test void m4WrongTenantSessionCannotOverrideSignedBearerScopeOrWrite()throws Exception{String signed=signed(authentication(1L).getOriginalAuthentication());var other=session(2L);mvc.perform(get("/sys/users/current").session(other).header("Authorization","Bearer "+signed).accept(MediaType.APPLICATION_JSON)).andExpect(status().isForbidden());mvc.perform(post("/sys/users/current/active-scope").session(other).with(csrf()).header("Authorization","Bearer "+signed).contentType(MediaType.APPLICATION_JSON).content("{\"scopeType\":\"TENANT\",\"scopeId\":\"1\"}")).andExpect(status().isForbidden());verifyNoInteractions(targets);}
 @Test void retiredTotpAndSharedIdentityWritersHaveNoHandlerWithValidOriginalSession()throws Exception{var session=session(1L);for(String path:List.of("/self/security/totp/pre-bind","/self/security/totp/bind-form","/self/security/totp/skip","/self/security/skip-mfa-remind"))mvc.perform(get(path).session(session).accept(MediaType.APPLICATION_JSON)).andExpect(status().isForbidden());mvc.perform(post("/sys/users").session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());mvc.perform(put("/sys/users/7").session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());}
 @Test void unknownBusinessAndWrongMethodAuthenticationEnvelopeDenyDespiteValidOriginalSession()throws Exception{
  var held=session(1L);mvc.perform(get("/owned-unregistered-business").session(held).accept(MediaType.APPLICATION_JSON)).andExpect(status().isForbidden());
  mvc.perform(post("/csrf").session(held).with(csrf())).andExpect(status().isForbidden());
  mvc.perform(post("/sys/users/current").session(held).with(csrf())).andExpect(status().isForbidden());
  mvc.perform(get("/self/security/sessions/owned-session/extra").session(held)).andExpect(status().isForbidden());
 }
 @Test void originalStrongResetRejectsBeforeTargetCommandAndNeverAdoptsNewCounter()throws Exception{var session=session(1L);when(strong.resolveEffectiveState(7L,1L,"TENANT",1L)).thenReturn(new TokenSecurityState(7L,1L,"TENANT",1L,"f".repeat(64),LocalDateTime.of(1970,1,1,0,0),1,2));mvc.perform(post("/sys/users/current/active-scope").session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"scopeType\":\"TENANT\",\"scopeId\":\"2\"}")).andExpect(status().isUnauthorized()).andExpect(content().string(org.hamcrest.Matchers.containsString("token_revoked")));verifyNoInteractions(targets,verifier);}
 @Test void revokedMaterialIsAuthenticationFailureBeforeTargetAndInfrastructureIsNotTokenRevoked()throws Exception{var session=session(1L);doThrow(new VerifiedCredentialContext.Rejected("Original credential generation revoked")).when(originalAdmission).validateOriginal(anyList(),any());mvc.perform(post("/sys/users/current/active-scope").session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"scopeType\":\"TENANT\",\"scopeId\":\"2\"}")).andExpect(status().isUnauthorized()).andExpect(content().string(org.hamcrest.Matchers.containsString("token_revoked")));verifyNoInteractions(targets,verifier);var available=session(1L);doThrow(new org.springframework.dao.DataAccessResourceFailureException("Owned infrastructure unavailable")).when(originalAdmission).validateOriginal(anyList(),any());assertThatThrownBy(()->mvc.perform(get("/sys/users/current").session(available))).isInstanceOf(org.springframework.dao.DataAccessResourceFailureException.class);verifyNoInteractions(targets,verifier);}
 @Test void earlyFormLoginKeepsExplicitTenantAndPlatformScopeForRealProvider()throws Exception{var loginTenant=new MockHttpSession();loginTenant.setMaxInactiveInterval(300);loginTenant.setAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY,1L);loginTenant.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY,"TENANT");loginTenant.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY,1L);mvc.perform(post("/login").session(loginTenant).with(csrf()).param("username","alice").param("password","native-login").param("tenantCode","owned")).andExpect(status().is3xxRedirection());verify(verifier).verifyFreshPassword(eq(7L),eq(new ActiveScopeCredentialAcceptance.Target("TENANT",1L,1L)),eq("native-login"),any());var loginPlatform=new MockHttpSession();loginPlatform.setMaxInactiveInterval(300);mvc.perform(post("/login").session(loginPlatform).with(csrf()).param("username","alice").param("password","native-login")).andExpect(status().is3xxRedirection());verify(verifier).verifyFreshPassword(eq(7L),eq(new ActiveScopeCredentialAcceptance.Target("PLATFORM",null,null)),eq("native-login"),any());}
 @Test void signedJwtInconsistentNativePairIs401ForReadAndWrite()throws Exception{var token=signed(authentication(1L).getOriginalAuthentication(),2L);mvc.perform(get("/sys/users/current").header("Authorization","Bearer "+token)).andExpect(status().isUnauthorized());mvc.perform(post("/sys/users/current/active-scope").header("Authorization","Bearer "+token).contentType(MediaType.APPLICATION_JSON).content("{\"scopeType\":\"TENANT\",\"scopeId\":\"2\"}")).andExpect(status().isUnauthorized());verifyNoInteractions(targets,verifier);}
 /** Runs actual security filters with original Session authentication; probe handlers isolate admission
  * from object PBAC, which remains covered by the business controller tests. Expectations are fixed,
  * deliberately not computed from the binding catalog under test. */
 @Test void unifiedBindingRegistrationPreservesScopeMatrixThroughRealFilters() throws Exception {
  when(auditQueries.currentLoginHistory(0,20)).thenReturn(new com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries.LoginResult(List.of(),0,0,20));
  var platform = session(null);
  var tenant = session(1L);
  for (var held : List.of(platform, tenant)) {
   mvc.perform(get("/sys/roles").session(held)).andExpect(status().isOk())
      .andExpect(content().string("admitted"));
   mvc.perform(get("/sys/roles/1").session(held)).andExpect(status().isOk());
   mvc.perform(get("/sys/users/current/login-history").session(held)).andExpect(status().isOk());
   mvc.perform(post("/sys/roles").session(held).with(csrf())).andExpect(status().isOk());
   mvc.perform(post("/sys/roles").session(held)).andExpect(status().isForbidden());
   mvc.perform(get("/owned-unregistered-business").session(held)).andExpect(status().isForbidden());
   mvc.perform(get("/sys/roles/0/members").session(held)).andExpect(status().isForbidden());
   mvc.perform(post("/platform/roles/options").session(held).with(csrf())).andExpect(status().isForbidden());
  }
  for (String path : List.of("/platform/users", "/platform/audit/authentication")) {
   mvc.perform(get(path).session(platform)).andExpect(status().isOk());
   mvc.perform(get(path).session(tenant)).andExpect(status().isForbidden());
  }
  mvc.perform(post("/platform/role-assignment-requests/1/approve").session(platform).with(csrf())).andExpect(status().isOk());
  mvc.perform(post("/platform/role-assignment-requests/1/approve").session(tenant).with(csrf())).andExpect(status().isForbidden());
  mvc.perform(get("/sys/audit/authentication").session(tenant)).andExpect(status().isOk());
  mvc.perform(get("/sys/audit/authentication").session(platform)).andExpect(status().isForbidden());
  mvc.perform(get("/platform/roles/options").session(platform)).andExpect(status().isOk());
  mvc.perform(get("/platform/roles/options").session(tenant)).andExpect(status().isForbidden());
  mvc.perform(get("/sys/roles/7/members").session(tenant)).andExpect(status().isOk());
  mvc.perform(get("/sys/roles/7/members").session(platform)).andExpect(status().isForbidden());
  mvc.perform(get("/sys/roles/7/workflow-snapshot").session(platform)).andExpect(status().isOk());
  mvc.perform(get("/sys/roles/7/workflow-snapshot").session(tenant)).andExpect(status().isForbidden());
  mvc.perform(get("/sys/roles").accept(MediaType.APPLICATION_JSON)).andExpect(status().isUnauthorized());
 }
 @Test void currentUserSeparatesSignedBusinessActionsFromScopesAndAuthenticationMethods() throws Exception {
  var original = authentication(1L).getOriginalAuthentication();
  var claims = new HashMap<String, Object>();
  claims.put("authorities", List.of("system:user:list", "system:user:view", "ROLE_ADMIN", "FACTOR_EMAIL", "scope:invalid"));
  claims.put("scope", "openid");
  claims.put("amr", List.of("email"));
  claims.put("roles", List.of("SELF_ACCOUNT", "ROLE_MEMBER"));
  var expectedRoles = List.of("ROLE_MEMBER", "SELF_ACCOUNT");
  assertCurrentBearerProjection(signed(original, original.scopeId(), claims), List.of("system:user:list", "system:user:view"), expectedRoles);
  claims.remove("roles");
  claims.put("roleCodes", expectedRoles);
  claims.put("permissions", List.of("system:user:view"));
  assertCurrentBearerProjection(signed(original, original.scopeId(), claims), List.of("system:user:view"), expectedRoles);
  claims.put("roles", List.of());
  claims.put("permissions", List.of());
  assertCurrentBearerProjection(signed(original, original.scopeId(), claims), List.of(), List.of());
 }

 private void assertCurrentBearerProjection(String token, List<String> authorities, List<String> roles) throws Exception {
  mvc.perform(get("/sys/users/current").header("Authorization", "Bearer " + token))
     .andExpect(status().isOk())
     .andExpect(jsonPath("$.authorities", org.hamcrest.Matchers.equalTo(authorities)))
     .andExpect(jsonPath("$.roles", org.hamcrest.Matchers.equalTo(roles)))
     .andExpect(jsonPath("$.authenticationMethods", org.hamcrest.Matchers.contains("password")))
     .andExpect(jsonPath("$.permissions").doesNotExist())
     .andExpect(jsonPath("$.roleCodes").doesNotExist())
     .andExpect(jsonPath("$.verifiedFactors").doesNotExist());
 }

 @Test void signedBearerUsesTheSameBindingCatalogAndScopeBoundary() throws Exception {
  String platform = signed(authentication(null).getOriginalAuthentication());
  String tenant = signed(authentication(1L).getOriginalAuthentication());
  for (String token : List.of(platform, tenant)) {
   mvc.perform(get("/sys/roles").header("Authorization", "Bearer " + token))
      .andExpect(status().isOk()).andExpect(content().string("admitted"));
   mvc.perform(get("/owned-unregistered-business").header("Authorization", "Bearer " + token))
      .andExpect(status().isForbidden());
  }
  mvc.perform(get("/platform/roles/options").header("Authorization", "Bearer " + platform)).andExpect(status().isOk());
  mvc.perform(get("/platform/roles/options").header("Authorization", "Bearer " + tenant)).andExpect(status().isForbidden());
  mvc.perform(get("/sys/roles/7/members").header("Authorization", "Bearer " + tenant)).andExpect(status().isOk());
  mvc.perform(get("/sys/roles/7/members").header("Authorization", "Bearer " + platform)).andExpect(status().isForbidden());
 }
 @Test void normalizesRedundantSessionScopeWithoutAdoptingOtherTenant() throws Exception {
  var invalidSessions = new LinkedHashMap<String, MockHttpSession>();
  var unknown = session(1L);
  unknown.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY, "ORG");
  invalidSessions.put("unsupported ORG scope", unknown);
  var missingTenant = session(1L);
  missingTenant.removeAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY);
  // Missing redundant Session tenant is restored from the authenticated principal plus original
  // credential proof; this is not an untrusted or missing effective tenant context.
  mvc.perform(get("/sys/roles").session(missingTenant)).andExpect(status().isOk())
     .andExpect(header().string("X-Test-Scope", "TENANT"))
     .andExpect(header().string("X-Test-Tenant", "1"))
     .andExpect(header().string("X-Test-Scope-Id", "1"));
  assertThat(missingTenant.getAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY)).isEqualTo(1L);
  assertThat(missingTenant.getAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY)).isEqualTo("TENANT");
  assertThat(missingTenant.getAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY)).isEqualTo(1L);
  mvc.perform(get("/platform/roles/options").session(missingTenant)).andExpect(status().isForbidden());
  var nonPositive = session(1L);
  nonPositive.setAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY, 0L);
  nonPositive.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY, 0L);
  invalidSessions.put("non-positive tenant and scope IDs", nonPositive);
  var mismatch = session(1L);
  mismatch.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY, 2L);
  // TENANT's effective scope ID is derived from the authenticated tenant, not this redundant
  // Session field. Assert the actual context seen by the handler cannot become tenant 2.
  mvc.perform(get("/sys/roles").session(mismatch)).andExpect(status().isOk())
     .andExpect(header().string("X-Test-Scope", "TENANT"))
     .andExpect(header().string("X-Test-Tenant", "1"))
     .andExpect(header().string("X-Test-Scope-Id", "1"));
  mvc.perform(get("/platform/roles/options").session(mismatch)).andExpect(status().isForbidden());
  var platformWithTenant = session(null);
  platformWithTenant.setAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY, 1L);
  platformWithTenant.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY, 1L);
  invalidSessions.put("platform scope with tenant ID", platformWithTenant);
  for (var entry : invalidSessions.entrySet()) {
   var result = mvc.perform(get("/sys/roles").session(entry.getValue()).accept(MediaType.APPLICATION_JSON)).andReturn();
   assertThat(result.getResponse().getStatus()).as("Invalid scope case: %s; response: %s", entry.getKey(),
       result.getResponse().getContentAsString()).isBetween(400, 499);
  }
 }
 @org.springframework.web.bind.annotation.RestController
 static class AdmissionProbeController {
  @org.springframework.web.bind.annotation.GetMapping({"/sys/roles", "/sys/roles/1", "/platform/users",
    "/platform/audit/authentication", "/sys/audit/authentication", "/platform/roles/options",
    "/sys/roles/7/members", "/sys/roles/0/members", "/sys/roles/7/workflow-snapshot",
    "/owned-unregistered-business"})
  String read(jakarta.servlet.http.HttpServletResponse response) {
   response.setHeader("X-Test-Scope", TenantContext.getActiveScopeType());
   response.setHeader("X-Test-Tenant", String.valueOf(TenantContext.getActiveTenantId()));
   response.setHeader("X-Test-Scope-Id", String.valueOf(TenantContext.getActiveScopeId()));
   return "admitted";
  }
  @org.springframework.web.bind.annotation.PostMapping({"/sys/roles", "/platform/roles/options",
    "/platform/role-assignment-requests/1/approve"})
  String write() { return "admitted"; }
 }
 private static String version(Long tenant){return (tenant==null?"c":tenant==1L?"a":"b").repeat(64);}
 private MultiFactorAuthenticationToken authentication(Long tenant){var proof=NativeAuthenticationUnitFixture.proof(7L,tenant,"FACTOR_PASSWORD");var authorities=AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),List.of(proof));var token=new MultiFactorAuthenticationToken("alice",null,MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,Set.of(MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD),authorities);token.setDetails(new SecurityUser(7L,tenant,"alice",null,List.of(),Set.of(),true,true,true,true,"perm-v1"));var until=CLOCK.instant().plusSeconds(300);token.setOriginalAuthentication(new VerifiedCredentialContext.Snapshot(7L,tenant,tenant==null?"PLATFORM":"TENANT",tenant,version(tenant),Instant.EPOCH,until,until,List.of(proof),VerifiedCredentialContext.Kind.REQUEST));return token;}
 private MockHttpSession session(Long tenant){var session=new MockHttpSession();var auth=authentication(tenant);NativeAuthenticationUnitFixture.stamp(session,auth);session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,new SecurityContextImpl(auth));return session;}
 @Test void numberingAccessTokenCannotReadPlatformUser() throws Exception {
  var original = authentication(1L).getOriginalAuthentication();
  String token = signed(original, original.scopeId(), Map.of("aud", List.of(NativeAccessTokenAudience.NUMBERING)));
  mvc.perform(get("/sys/users/current").header("Authorization", "Bearer " + token))
      .andExpect(status().isUnauthorized());
 }
 @Test void genericJwtCannotActAsPlatformAccessToken() throws Exception {
  var original = authentication(1L).getOriginalAuthentication();
  String token = signed(original, original.scopeId(), Map.of(), "JWT");
  mvc.perform(get("/sys/users/current").header("Authorization", "Bearer " + token))
      .andExpect(status().isUnauthorized());
 }
 private String signed(VerifiedCredentialContext.Snapshot original){return signed(original,original.scopeId());}
 private String signed(VerifiedCredentialContext.Snapshot original,Long declaredScopeId){return signed(original,declaredScopeId,Map.of());}
 private String signed(VerifiedCredentialContext.Snapshot original, Long declaredScopeId, Map<String,Object> accessClaims) {
  return signed(original, declaredScopeId, accessClaims, NativeAccessTokenAudience.JWT_TYPE);
 }
 private String signed(VerifiedCredentialContext.Snapshot original, Long declaredScopeId, Map<String,Object> accessClaims, String type) {
  var factors = original.originalFactors().stream().map(proof -> Map.<String,Object>of(
      "authority", proof.factorAuthority(), "verifiedAt", proof.verifiedAt().toString(),
      "credentialId", Long.toString(proof.credentialId()),
      "credentialGeneration", Long.toString(proof.credentialGeneration()),
      "realmKey", proof.realm().key(),
      "verificationOrigin", VerifiedJwtFactorClaims.encodeOrigin(proof.verificationOrigin()))).toList();
  var claims = JwtClaimsSet.builder().audience(List.of(NativeAccessTokenAudience.PLATFORM))
      .issuer("https://owned-http.example").subject("opaque-public-sub-for-7")
      .issuedAt(CLOCK.instant().truncatedTo(java.time.temporal.ChronoUnit.SECONDS))
      .expiresAt(original.authenticationUntil())
      .claim("userId", 7L).claim("username", "alice").claim("activeScopeType", original.scopeType())
      .claims(values -> {
       if (original.tenantId() != null) values.put("activeTenantId", original.tenantId());
       if (declaredScopeId != null) values.put("activeScopeId", declaredScopeId);
      })
      .claim("permissionsVersion", "perm-v1").claim("tokenSecurityVersion", original.tokenSecurityVersion())
      .claim("tokenNotBefore", original.tokenNotBefore().toString()).claim("verified_factors", factors)
      .claims(values -> values.putAll(accessClaims)).build();
  var header = JwsHeader.with(SignatureAlgorithm.RS256).type(type)
      .keyId("owned-http-key").build();
  return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
 }
 @SpringBootConfiguration @org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
 @Import({DefaultSecurityConfig.class,AdmissionProbeController.class,UserController.class,SecurityController.class,NativeIdentityExceptionHandler.class,org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration.class,org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration.class})
 static class SecurityTestApp {
  @Bean org.springframework.web.servlet.config.annotation.WebMvcConfigurer paging() {
   return new org.springframework.web.servlet.config.annotation.WebMvcConfigurer() {
    @Override public void addArgumentResolvers(List<org.springframework.web.method.support.HandlerMethodArgumentResolver> resolvers) {
     resolvers.add(new org.springframework.data.web.PageableHandlerMethodArgumentResolver());
    }
   };
  }
  @Bean com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPort trustedRiskFacts(){return AuthenticationOnlyRiskFixture.unavailable();}
  @Bean("nativeCredentialClock") Clock clock(){return CLOCK;}
  @Bean com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager tinyAuthorizationManager(){return com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.persistent(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture::routes,CLOCK);}
  @Bean("corsConfigurationSource") CorsConfigurationSource cors(){var cfg=new CorsConfiguration();cfg.addAllowedOriginPattern("*");cfg.addAllowedHeader("*");cfg.addAllowedMethod("*");var source=new UrlBasedCorsConfigurationSource();source.registerCorsConfiguration("/**",cfg);return source;}
  @Bean AuthenticationProvider provider(AuthUserResolutionService users,UserDetailsService details,CredentialRealmVerifier password,CredentialTotpVerifier totp,CredentialAuthenticationAcceptance admission,UserRepository repository){return new MultiAuthenticationProvider(users,details,password,totp,admission,mock(LoginFailurePolicy.class),repository,CLOCK,Duration.ofMinutes(5));}
  @Bean UserService users(){return mock(UserService.class);}@Bean UserRepository usersRepository(){return mock(UserRepository.class);}
  @Bean UserDetailsService details(){return mock(UserDetailsService.class);}@Bean com.tiny.platform.identityaccess.application.port.NativeAvatarCommands avatars(){var commands=mock(com.tiny.platform.identityaccess.application.port.NativeAvatarCommands.class);when(commands.readOwn()).thenThrow(new org.springframework.security.access.AccessDeniedException("No native avatar read source in authentication fixture"));when(commands.hasOwnAvatar()).thenThrow(new org.springframework.security.access.AccessDeniedException("No native avatar read source in authentication fixture"));return commands;}
  @Bean AuthUserResolutionService resolver(){return mock(AuthUserResolutionService.class);}
  @Bean PermissionVersionService versions(){return mock(PermissionVersionService.class);}
  @Bean TokenSecurityStateService strong(){return mock(TokenSecurityStateService.class);}
  @Bean TenantRepository tenants(){var repository=mock(TenantRepository.class);var tenant=new com.tiny.platform.tenantmanagement.infrastructure.jpa.entity.Tenant();tenant.setId(1L);tenant.setEnabled(true);tenant.setLifecycleStatus("ACTIVE");when(repository.findByCode("owned")).thenReturn(Optional.of(tenant));when(repository.findById(1L)).thenReturn(Optional.of(tenant));return repository;}
  @Bean AuthenticationAuditService audit(){return mock(AuthenticationAuditService.class);}
  @Bean com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries auditQueries(){return mock(com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries.class);}
  @Bean ScopedUserQueries queries(){return mock(ScopedUserQueries.class);}
  @Bean ActiveScopeCredentialAcceptance targets(){return mock(ActiveScopeCredentialAcceptance.class);}
  @Bean CredentialRealmVerifier verifier(){return mock(CredentialRealmVerifier.class);}
  @Bean CredentialAuthenticationAcceptance admission(){return NativeAuthenticationUnitFixture.admission();}
  @Bean CredentialTotpVerifier totp(){return NativeAuthenticationUnitFixture.totp();}
  @Bean MultiFactorAuthenticationSessionManager manager(UserDetailsService users,SecurityContextRepository contexts,CredentialAuthenticationAcceptance admission,CredentialTotpVerifier totp){return new MultiFactorAuthenticationSessionManager(users,contexts,admission,totp);}
  @Bean SecurityService security(){return mock(SecurityService.class);}
  @Bean FrontendProperties frontend(){return new FrontendProperties();}
  @Bean UserSessionService sessions(){var service=mock(UserSessionService.class);when(service.registerOrTouch(any())).thenReturn(UserSessionState.ACTIVE);return service;}
  @Bean UserSessionActivityFilter activity(UserSessionService sessions){return new UserSessionActivityFilter(sessions);}
  @Bean RSAKey ownedKey()throws Exception{var generator=java.security.KeyPairGenerator.getInstance("RSA");generator.initialize(2048);var pair=generator.generateKeyPair();return new RSAKey.Builder((java.security.interfaces.RSAPublicKey)pair.getPublic()).privateKey((java.security.interfaces.RSAPrivateKey)pair.getPrivate()).keyID("owned-http-key").build();}
  @Bean JwtDecoder decoder(RSAKey key) {
   return new AuthorizationServerConfig(new ClientProperties(), cors())
       .jwtDecoder(new ImmutableJWKSet<>(new JWKSet(key.toPublicJWK())));
  }
  @Bean JwtEncoder encoder(RSAKey key){return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key)));}
 }
}
