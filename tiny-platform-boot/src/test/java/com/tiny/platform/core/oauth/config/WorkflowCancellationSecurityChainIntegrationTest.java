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
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.MOCK,classes=WorkflowCancellationSecurityChainIntegrationTest.SecurityTestApp.class)
@AutoConfigureMockMvc
class WorkflowCancellationSecurityChainIntegrationTest {
 @Autowired com.tiny.platform.workflow.api.ProcessEngineService workflow;
 @Autowired MockMvc mvc;@Autowired UserService users;@Autowired UserDetailsService details;
 @Autowired ActiveScopeCredentialAcceptance targets;@Autowired CredentialRealmVerifier verifier;
 @Autowired PermissionVersionService versions;@Autowired TokenSecurityStateService strong;
 @Autowired AuthUserResolutionService identityResolver;@Autowired JwtEncoder encoder;@Autowired CredentialAuthenticationAcceptance originalAdmission;
 static final Clock CLOCK=Clock.systemUTC();
 @BeforeEach void setup(){reset(workflow);reset(users,details,targets,verifier,versions,strong,originalAdmission,identityResolver);when(originalAdmission.validateOriginal(anyList(),any())).thenAnswer(call->((VerifiedCredentialContext.Snapshot)call.getArgument(1)).authorityUntil());var account=new User();account.setId(7L);account.setUsername("alice");account.setUserCode("owned-7");account.setEnabled(true);account.setAccountNonExpired(true);account.setAccountNonLocked(true);account.setCredentialsNonExpired(true);when(users.findByUsername("alice")).thenReturn(Optional.of(account));when(identityResolver.resolveUserRecordInPlatform("alice")).thenReturn(Optional.of(account));when(identityResolver.resolveUserRecordInActiveTenant(eq("alice"),anyLong())).thenReturn(Optional.of(account));doAnswer(call->{var target=(ActiveScopeCredentialAcceptance.Target)call.getArgument(1);return NativeAuthenticationUnitFixture.proof(7L,target.tenantId(),"FACTOR_PASSWORD");}).when(verifier).verifyFreshPassword(eq(7L),any(),eq("native-login"),any());when(originalAdmission.acceptFresh(anyList(),any(),any())).thenAnswer(call->{List<CredentialRealmProof> proofs=call.getArgument(0);var target=(ActiveScopeCredentialAcceptance.Target)call.getArgument(1);Instant until=call.getArgument(2);return new VerifiedCredentialContext.Snapshot(7L,target.tenantId(),target.scopeType(),target.scopeId(),version(target.tenantId()),Instant.EPOCH,until,until,proofs,VerifiedCredentialContext.Kind.REQUEST);});when(versions.resolvePermissionsVersion(anyLong(),nullable(Long.class),anyString(),nullable(Long.class))).thenReturn("perm-v1");when(strong.resolveEffectiveState(anyLong(),nullable(Long.class),anyString(),nullable(Long.class))).thenAnswer(call->new TokenSecurityState(call.getArgument(0),call.getArgument(1),call.getArgument(2),call.getArgument(3),version(call.getArgument(1)),LocalDateTime.of(1970,1,1,0,0),1,1));when(details.loadUserByUsername("alice")).thenAnswer(call->new SecurityUser(7L,TenantContext.getActiveTenantId(),"alice",null,List.of(),Set.of(),true,true,true,true,"perm-v1"));when(targets.accept(any(),anyList())).thenAnswer(call->{var target=(ActiveScopeCredentialAcceptance.Target)call.getArgument(0);List<CredentialRealmProof> factors=call.getArgument(1);var original=VerifiedCredentialContext.current();if(factors.stream().noneMatch(p->p.realm().key().equals(target.tenantId()==null?"PLATFORM":"TENANT:"+target.tenantId())))throw new ActiveScopeCredentialAcceptance.TargetReauthenticationRequired(target);var next=new VerifiedCredentialContext.Snapshot(7L,target.tenantId(),target.scopeType(),target.scopeId(),version(target.tenantId()),Instant.EPOCH,original.authenticationUntil(),original.authenticationUntil(),factors,VerifiedCredentialContext.Kind.REQUEST);return new ActiveScopeCredentialAcceptance.AcceptedScope(next,factors);});when(verifier.verifyPassword(anyLong(),any(),anyString())).thenAnswer(call->{if(!"correct-b".equals(call.getArgument(2)))throw new VerifiedCredentialContext.Rejected("Wrong password");var target=(ActiveScopeCredentialAcceptance.Target)call.getArgument(1);return NativeAuthenticationUnitFixture.proof(7L,target.tenantId(),"FACTOR_PASSWORD");});}
 @AfterEach void cleanup(){VerifiedCredentialContext.clear();TenantContext.clear();SecurityContextHolder.clearContext();}












 @Test void unscopedAnonymousBusinessRequestsUseActualAuthenticationEntryPoint() throws Exception {
  for(String path:List.of("/sys/users?size=10","/sys/users/current","/process/instance/native-instance/cancellation-preview")) {
   mvc.perform(get(path).accept(MediaType.APPLICATION_JSON)).andExpect(status().isUnauthorized());
  }
  mvc.perform(delete("/process/instance/native-instance").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(cancelBody())).andExpect(status().isUnauthorized());
  verifyNoInteractions(workflow,users);
 }
 @Test void cancellationAnonymousPreviewAndCommandRemainUnauthorized() throws Exception {
  mvc.perform(get("/process/instance/native-instance/cancellation-preview").session(anonymousScopedSession()).accept(MediaType.APPLICATION_JSON)).andExpect(status().isUnauthorized());
  mvc.perform(delete("/process/instance/native-instance").session(anonymousScopedSession()).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(cancelBody())).andExpect(status().isUnauthorized());
  verifyNoInteractions(workflow);
 }
 @Test void cancellationExactPlatformAndTenantCanReachFinalPepButWriteRequiresCsrf() throws Exception {
  for(Long tenant:java.util.Arrays.asList(null,1L)){
   var session=session(tenant);
   mvc.perform(get("/process/instance/native-instance/cancellation-preview").session(session)).andExpect(status().isOk());
   mvc.perform(delete("/process/instance/native-instance").session(session).contentType(MediaType.APPLICATION_JSON).content(cancelBody())).andExpect(status().isForbidden());
   mvc.perform(delete("/process/instance/native-instance").session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(cancelBody())).andExpect(status().isOk());
  }
  verify(workflow,times(2)).cancellationPreview("native-instance");verify(workflow,times(2)).cancelInstance(eq("native-instance"),any());
 }
 @Test void cancellationUnknownSessionCannotReachFinalPep() throws Exception {
  var session=session(null);SessionTokenSecurityState.clear(session);
  mvc.perform(get("/process/instance/native-instance/cancellation-preview").session(session)).andExpect(status().isUnauthorized());
  var secondOriginalUnknown=session(null);SessionTokenSecurityState.clear(secondOriginalUnknown);
  mvc.perform(delete("/process/instance/native-instance").session(secondOriginalUnknown).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(cancelBody())).andExpect(status().isUnauthorized());
  verifyNoInteractions(workflow);
 }
 @Test void cancellationBodylessAndForeignActorInputsCannotReachFinalPep() throws Exception {
  mvc.perform(delete("/process/instance/native-instance").session(session(null)).with(csrf()).contentType(MediaType.APPLICATION_JSON)).andExpect(status().isBadRequest());
  mvc.perform(delete("/process/instance/native-instance").session(session(null)).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(cancelBody().replace("{","{\"subjectId\":7,"))).andExpect(status().isBadRequest());
  verifyNoInteractions(workflow);
 }

 @Test void cancellationActualHttpCommitsEngineRequestReceiptAuditAndCurrentAuthorityReplay() throws Exception {
  try(var fixture=new com.tiny.platform.boot.pbac.WorkflowCancellationNativeHttpFixture()){
   var session=nativeSession(fixture);String body=nativeCancellationBody(fixture,session);
   mvc.perform(delete("/process/instance/"+fixture.instance()).session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk()).andExpect(jsonPath("$.businessStatus").value("CANCELLED"));
   assertThat(fixture.engineCount()).isZero();assertThat(fixture.status()).isEqualTo("CANCELLED");assertThat(fixture.receipts()).isEqualTo(1);assertThat(fixture.audits()).isEqualTo(1);
   mvc.perform(delete("/process/instance/"+fixture.instance()).session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
   assertThat(fixture.receipts()).isEqualTo(1);assertThat(fixture.audits()).isEqualTo(1);
  }
 }
 @Test void cancellationActualHttpRevocationAfterPreviewRejectsBeforeEngineWrite() throws Exception {
  try(var fixture=new com.tiny.platform.boot.pbac.WorkflowCancellationNativeHttpFixture()){
   var session=nativeSession(fixture);String body=nativeCancellationBody(fixture,session);fixture.revoke();
   mvc.perform(delete("/process/instance/"+fixture.instance()).session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
   assertThat(fixture.engineCount()).isEqualTo(1);assertThat(fixture.status()).isEqualTo("SUBMITTED");assertThat(fixture.receipts()).isZero();assertThat(fixture.audits()).isZero();
  }
 }
 @Test void cancellationActualHttpAuditFailureRollsBackThenExactCommandRetryCommits() throws Exception {
  try(var fixture=new com.tiny.platform.boot.pbac.WorkflowCancellationNativeHttpFixture()){
   var session=nativeSession(fixture);String body=nativeCancellationBody(fixture,session);fixture.failAudit();
   assertThatThrownBy(()->mvc.perform(delete("/process/instance/"+fixture.instance()).session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body))).isInstanceOf(jakarta.servlet.ServletException.class);
   assertThat(fixture.engineCount()).isEqualTo(1);assertThat(fixture.status()).isEqualTo("SUBMITTED");assertThat(fixture.receipts()).isZero();fixture.restoreAudit();
   mvc.perform(delete("/process/instance/"+fixture.instance()).session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
   assertThat(fixture.engineCount()).isZero();assertThat(fixture.receipts()).isEqualTo(1);assertThat(fixture.audits()).isEqualTo(1);
  }
 }
 private MockHttpSession nativeSession(com.tiny.platform.boot.pbac.WorkflowCancellationNativeHttpFixture fixture){
  var original=VerifiedCredentialContext.current();var credential=new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcCredentialAuthenticationAcceptance(fixture.source(),fixture.clock(),java.time.ZoneOffset.UTC);
  doAnswer(call->credential.validateOriginal(call.getArgument(0),call.getArgument(1))).when(originalAdmission).validateOriginal(anyList(),any());
  var actualStrong=new TokenSecurityStateService(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(fixture.source()));
  doAnswer(call->actualStrong.resolveEffectiveState(call.getArgument(0),call.getArgument(1),call.getArgument(2),call.getArgument(3))).when(strong).resolveEffectiveState(anyLong(),nullable(Long.class),anyString(),nullable(Long.class));
  var authorities=AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),original.originalFactors());
  var auth=new MultiFactorAuthenticationToken("alice",null,MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,Set.of(MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP),authorities);
  auth.setDetails(new SecurityUser(7L,null,"alice",null,List.of(),Set.of(),true,true,true,true,"perm-v1"));auth.setOriginalAuthentication(original);
  var session=new MockHttpSession();NativeAuthenticationUnitFixture.stamp(session,auth);session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,new SecurityContextImpl(auth));
  doAnswer(call->fixture.states().cancellationPreview(call.getArgument(0))).when(workflow).cancellationPreview(anyString());
  doAnswer(call->fixture.states().cancel(call.getArgument(0),call.getArgument(1))).when(workflow).cancelInstance(anyString(),any());
  VerifiedCredentialContext.clear();SecurityContextHolder.clearContext();TenantContext.clear();return session;
 }
 private String nativeCancellationBody(com.tiny.platform.boot.pbac.WorkflowCancellationNativeHttpFixture fixture,MockHttpSession session) throws Exception {
  var response=mvc.perform(get("/process/instance/"+fixture.instance()+"/cancellation-preview").session(session)).andExpect(status().isOk()).andReturn();
  var mapper=new tools.jackson.databind.ObjectMapper();var preview=mapper.readValue(response.getResponse().getContentAsString(),com.tiny.platform.workflow.api.WorkflowCancellationPreview.class);
  return mapper.writeValueAsString(Map.of("commandId",java.util.UUID.randomUUID().toString(),"expectedDefinitionId",preview.definitionId(),"expectedEngineRevision",preview.engineRevision(),"expectedRequestRevision",preview.requestRevision(),"expectedAuthorityStamp",preview.authorityStamp(),"reason","Actual HTTP confirmation"));
 }
 private MockHttpSession anonymousScopedSession(){var session=new MockHttpSession();session.setAttribute(TenantContextContract.SESSION_ACTIVE_TENANT_ID_KEY,1L);session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY,"TENANT");session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_ID_KEY,1L);return session;}
 private String cancelBody(){return "{\"commandId\":\"8d178b30-6eee-4204-9fdd-0425738c900e\",\"expectedDefinitionId\":\"native-definition\",\"expectedEngineRevision\":\"1\",\"expectedRequestRevision\":\"0\",\"expectedAuthorityStamp\":\""+"a".repeat(64)+"\",\"reason\":\"Confirmed cancellation\"}";}
 private static String version(Long tenant){return (tenant==null?"c":tenant==1L?"a":"b").repeat(64);}
 private MultiFactorAuthenticationToken authentication(Long tenant){var proof=NativeAuthenticationUnitFixture.proof(7L,tenant,"FACTOR_PASSWORD");var authorities=AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),List.of(proof));var token=new MultiFactorAuthenticationToken("alice",null,MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,Set.of(MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD),authorities);token.setDetails(new SecurityUser(7L,tenant,"alice",null,List.of(),Set.of(),true,true,true,true,"perm-v1"));var until=CLOCK.instant().plusSeconds(300);token.setOriginalAuthentication(new VerifiedCredentialContext.Snapshot(7L,tenant,tenant==null?"PLATFORM":"TENANT",tenant,version(tenant),Instant.EPOCH,until,until,List.of(proof),VerifiedCredentialContext.Kind.REQUEST));return token;}
 private MockHttpSession session(Long tenant){var session=new MockHttpSession();var auth=authentication(tenant);NativeAuthenticationUnitFixture.stamp(session,auth);session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,new SecurityContextImpl(auth));return session;}
 private String signed(VerifiedCredentialContext.Snapshot original){return signed(original,original.scopeId());}
 private String signed(VerifiedCredentialContext.Snapshot original,Long declaredScopeId){var factors=original.originalFactors().stream().map(proof->Map.<String,Object>of("authority",proof.factorAuthority(),"verifiedAt",proof.verifiedAt().toString(),"credentialId",Long.toString(proof.credentialId()),"credentialGeneration",Long.toString(proof.credentialGeneration()),"realmKey",proof.realm().key(),"verificationOrigin",VerifiedJwtFactorClaims.encodeOrigin(proof.verificationOrigin()))).toList();var claims=JwtClaimsSet.builder().issuer("https://owned-http.example").subject("alice").issuedAt(CLOCK.instant().truncatedTo(java.time.temporal.ChronoUnit.SECONDS)).expiresAt(original.authenticationUntil()).claim("userId",7L).claim("username","alice").claim("activeScopeType",original.scopeType()).claim("activeTenantId",original.tenantId()).claim("activeScopeId",declaredScopeId).claim("permissionsVersion","perm-v1").claim("tokenSecurityVersion",original.tokenSecurityVersion()).claim("tokenNotBefore",original.tokenNotBefore().toString()).claim("verified_factors",factors).build();return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).keyId("owned-http-key").build(),claims)).getTokenValue();}
 @SpringBootConfiguration @org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
 @Import({DefaultSecurityConfig.class,com.tiny.platform.application.oauth.workflow.ProcessController.class,UserController.class,SecurityController.class,NativeIdentityExceptionHandler.class,org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration.class,org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration.class})
 static class SecurityTestApp {
  @Bean com.tiny.platform.workflow.api.ProcessEngineService workflow(){return mock(com.tiny.platform.workflow.api.ProcessEngineService.class);}
  @Bean com.tiny.platform.workflow.api.WorkflowPublicationRuntime workflowPublications(){return mock(com.tiny.platform.workflow.api.WorkflowPublicationRuntime.class);}
  @Bean com.tiny.platform.identityaccess.application.port.DelegationAuthority workflowDelegations(){return mock(com.tiny.platform.identityaccess.application.port.DelegationAuthority.class);}
  @Bean com.tiny.platform.workflow.api.WorkflowContentOperations workflowContent(){return mock(com.tiny.platform.workflow.api.WorkflowContentOperations.class);}
  @Bean com.tiny.platform.infrastructure.workflow.service.WorkflowBusinessRequestService workflowRequests(){return mock(com.tiny.platform.infrastructure.workflow.service.WorkflowBusinessRequestService.class);}
  @Bean com.tiny.platform.infrastructure.workflow.service.PlatformWorkflowBusinessDataValidationService workflowValidation(){return mock(com.tiny.platform.infrastructure.workflow.service.PlatformWorkflowBusinessDataValidationService.class);}
  @Bean com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPort trustedRiskFacts(){return AuthenticationOnlyRiskFixture.unavailable();}
  @Bean("nativeCredentialClock") Clock clock(){return CLOCK;}
  @Bean com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager tinyAuthorizationManager(){return com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.persistent(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture::routes,CLOCK);}
  @Bean("corsConfigurationSource") CorsConfigurationSource cors(){var cfg=new CorsConfiguration();cfg.addAllowedOriginPattern("*");cfg.addAllowedHeader("*");cfg.addAllowedMethod("*");var source=new UrlBasedCorsConfigurationSource();source.registerCorsConfiguration("/**",cfg);return source;}
  @Bean AuthenticationProvider provider(AuthUserResolutionService users,UserDetailsService details,CredentialRealmVerifier password,CredentialTotpVerifier totp,CredentialAuthenticationAcceptance admission,UserRepository repository){return new MultiAuthenticationProvider(users,details,password,totp,admission,mock(LoginFailurePolicy.class),repository,CLOCK,Duration.ofMinutes(5));}
  @Bean UserService users(){return mock(UserService.class);}@Bean UserRepository usersRepository(){return mock(UserRepository.class);}
  @Bean UserDetailsService details(){return mock(UserDetailsService.class);}@Bean NativeAvatarCommands avatars(){var commands=mock(NativeAvatarCommands.class);when(commands.readOwn()).thenThrow(new org.springframework.security.access.AccessDeniedException("No native avatar source in cancellation fixture"));when(commands.hasOwnAvatar()).thenThrow(new org.springframework.security.access.AccessDeniedException("No native avatar source in cancellation fixture"));return commands;}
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
  @Bean JwtDecoder decoder(RSAKey key)throws Exception{return NimbusJwtDecoder.withPublicKey(key.toRSAPublicKey()).signatureAlgorithm(SignatureAlgorithm.RS256).build();}
  @Bean JwtEncoder encoder(RSAKey key){return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key)));}
 }
}
