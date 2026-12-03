package com.tiny.platform.boot.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.accesscontrol.spring.pbac.NativeOriginalAuthenticationRiskProvider;
import com.tiny.platform.application.controller.user.*;
import com.tiny.platform.core.oauth.controller.SecurityController;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.*;
import com.tiny.platform.identityaccess.application.port.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import com.tiny.platform.accesscontrol.spring.publication.JdbcPolicyPublicationService;
import com.tiny.platform.infrastructure.auth.user.domain.User;
import com.tiny.platform.infrastructure.auth.user.repository.UserRepository;
import com.tiny.platform.tenantmanagement.infrastructure.jpa.repository.TenantRepository;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.*;
import org.springframework.security.web.csrf.*;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Full actual master; governed native publication; real MVC TOTP route, native Session admission and same business PEP.
 * Explicit filters here are production components, not the complete App SecurityFilterChain (verified separately).
 */
class NativeRiskStepUpGovernedMySqlIT extends OwnedNativeIdentityCommandFixture {
 static final String SECRET="JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP";
 NativeOriginalAuthenticationRiskProvider provider;
 JdbcCredentialAuthenticationAcceptance admission;
 MockMvc mvc;MockHttpSession session;final HttpSessionCsrfTokenRepository csrfRepository=new HttpSessionCsrfTokenRepository();
 VerifiedCredentialContext.Snapshot login;
 JdbcPolicyPublicationService publisher;
 final PolicyModel.Scope tenantScope=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"11");
 final java.util.concurrent.atomic.AtomicLong offsetSeconds=new java.util.concurrent.atomic.AtomicLong();
 final Clock advancingClock=new Clock(){public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId z){if(!z.equals(ZoneOffset.UTC))throw new IllegalArgumentException();return this;}public Instant instant(){return Instant.now().plusSeconds(offsetSeconds.get());}};
 @BeforeEach void setupRisk()throws Exception {
  clock=advancingClock;
  super.prepare();
  provider=new NativeOriginalAuthenticationRiskProvider(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),new JdbcOriginalCredentialTransactionFence(source,clock,ZoneOffset.UTC),clock);
  admission=new JdbcCredentialAuthenticationAcceptance(source,clock,ZoneOffset.UTC);
  installGovernance();
  governedRiskActivation(new PolicyModel.Equal(TrustedRiskAttributes.TOTP,new PolicyModel.Text("RECENT")));
  installPasswordSession();
  mvc=buildMvc(provider);
 }
 PolicyRelease currentRelease(){var tx=new TransactionTemplate(new DataSourceTransactionManager(source));tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);return tx.execute(status->policies.readActiveForExecution());}
 void installGovernance(){
  assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='pbac_policy_proposal_original_proof'",Integer.class),"427 must be included in the actual master");
  jdbc.update("INSERT INTO platform_user_profile(user_id,status,display_name) VALUES(8,'ACTIVE','Owned independent approver')");
  jdbc.update("INSERT INTO user_scope_profile(user_id,scope_type,display_name,revision) VALUES(8,'PLATFORM','Owned independent approver',1)");
  jdbc.update("INSERT INTO role(id,role_level,code,name,enabled,builtin,risk_level,approval_mode,created_at) VALUES(900003,'PLATFORM','PBAC_RISK_APPROVER','Owned approver',TRUE,FALSE,'NORMAL','NONE',NOW())");
  jdbc.update("INSERT INTO role_assignment(principal_type,principal_id,role_id,scope_type,status,start_time,end_time,granted_at,updated_at) VALUES('USER',8,900003,'PLATFORM','ACTIVE','2000-01-01','2099-01-01',NOW(),NOW())");
  for(long role:List.of(900002L,900003L))for(String action:PolicyPublication.ACTIONS(com.tiny.platform.testsupport.OperationConfigurationFixture.load())){
   var ids=jdbc.queryForList("SELECT id FROM permission WHERE permission_code=? AND normalized_tenant_id=0",Long.class,action);
   if(ids.size()!=1)throw new IllegalStateException("Full master code-owned policy capability required");
   jdbc.update("INSERT INTO role_permission(role_id,permission_id) VALUES(?,?)",role,ids.getFirst());
   long rp=jdbc.queryForObject("SELECT id FROM role_permission WHERE role_id=? AND permission_id=?",Long.class,role,ids.getFirst());
   jdbc.update("INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) VALUES(?,'{\"kind\":\"constant\",\"value\":true}',1)",rp);
  }
  var current=currentRelease();var rules=new ArrayList<>(current.policies());
  for(String action:PolicyPublication.ACTIONS(com.tiny.platform.testsupport.OperationConfigurationFixture.load()))rules.add(new PolicyModel.Policy("owned-control-"+action.replace(':','-'),PolicyPublication.PLATFORM,action,PolicyPublication.RESOURCE,PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
  policies.bootstrapIsolatedValidation(current.epoch(),new PolicyRelease(current.epoch()+1,rules,current.platformConstraints()),"explicit-owned-control-initialization");
  publisher=new JdbcPolicyPublicationService(new com.tiny.platform.core.oauth.security.NativeOriginalAuthenticationProof(new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcCredentialAuthenticationAcceptance(source,clock,ZoneOffset.UTC),com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults()), new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(source,ZoneOffset.UTC), new com.tiny.platform.accesscontrol.spring.pbac.NativeOriginalAuthenticationRiskProvider(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcOriginalCredentialTransactionFence(source,clock,ZoneOffset.UTC),clock), source, new DataSourceTransactionManager(source), policies, com.tiny.platform.testsupport.OperationConfigurationFixture.load(), clock, ZoneOffset.UTC, Duration.ofMinutes(5), record->{if(record.decision().outcome()==PolicyModel.Outcome.ALLOW)assertTrue(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());else assertEquals(PolicyModel.Outcome.DENY,record.decision().outcome());}, new tools.jackson.databind.ObjectMapper());
 }
 void controlActor(long actor){
  if(requestScope!=null){requestScope.close();requestScope=null;}
  var stamp=OwnedNativeAuthenticationFixture.originalIssuer(jdbc,actor,null,clock,Set.of("FACTOR_PASSWORD"),clock.instant().plusSeconds(300));
  requestScope=VerifiedCredentialContext.bind(stamp);TenantContext.setActiveTenantId(null);TenantContext.setActiveScopeId(null);TenantContext.setActiveScopeType("PLATFORM");
  SecurityContextHolder.getContext().setAuthentication(org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(new SecurityUser(actor,null,actor==7?"owned_actor":"owned_target","",List.of(),true,true,true,true),null,AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),stamp.originalFactors())));
 }
 void governedRiskActivation(PolicyModel.Condition condition){
  var active=currentRelease();var rules=active.policies().stream().map(p->p.action().equals(((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.self.profile.read")).action()))?new PolicyModel.Policy(p.id(),p.scope(),p.action(),p.resourceType(),p.effect(),condition,p.obligations()):p).toList();
  var candidate=new PolicyRelease(active.epoch()+1,rules,active.platformConstraints());
  controlActor(7);var proposal=publisher.propose(active.epoch(),new String(new PolicyReleaseCodec().encode(candidate),java.nio.charset.StandardCharsets.UTF_8));
  controlActor(8);publisher.approve(proposal.id(),proposal.digest());
  assertEquals(candidate.epoch(),currentRelease().epoch());
 }
 void installPasswordSession(){
  if(requestScope!=null){requestScope.close();requestScope=null;}
  var password=jdbc.queryForObject("SELECT id FROM user_auth_credential WHERE user_id=7 AND realm_key='TENANT:11' AND authentication_type='PASSWORD'",Long.class);
  jdbc.update("UPDATE user_auth_credential SET authentication_configuration=JSON_OBJECT('password',?) WHERE id=?",encoder.encode("owned-password"),password);
  jdbc.update("UPDATE user_auth_credential SET authentication_configuration=JSON_OBJECT('activated',true,'secretKey',?) WHERE user_id=7 AND realm_key='TENANT:11' AND authentication_type='TOTP'",SECRET);
  var verifier=new JdbcCredentialRealmVerifier(source,clock,ZoneOffset.UTC,encoder::matches,3,Duration.ofMinutes(1));
  var target=new ActiveScopeCredentialAcceptance.Target("TENANT",11L,11L);
  var proof=verifier.verifyFreshPassword(7,target,"owned-password",clock.instant().plusSeconds(900));
  login=admission.acceptFresh(List.of(proof),target,clock.instant().plusSeconds(900));
  session=new MockHttpSession();session.setMaxInactiveInterval(600);
  SessionAuthenticationLifetime.installVerifiedLogin(session,proof.verifiedAt(),login.authenticationUntil(),clock.instant());SessionTokenSecurityState.stampAcceptedScope(session,login);
  var token=new MultiFactorAuthenticationToken("owned_actor",null,MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,Set.of(MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD),AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),login.originalFactors()));
  token.setDetails(new SecurityUser(7L,11L,"owned_actor","",List.of(),true,true,true,true));token.setOriginalAuthentication(login);
  var context=SecurityContextHolder.createEmptyContext();context.setAuthentication(token);session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,context);
  SecurityContextHolder.clearContext();TenantContext.clear();
 }
 MockMvc buildMvc(TrustedRiskFactsPort risk){
  var contexts=new HttpSessionSecurityContextRepository();
  var verifier=new JdbcCredentialTotpVerifier(source,clock,ZoneOffset.UTC,new TotpService()::verify,3,Duration.ofMinutes(1),Duration.ofMinutes(1));
  var sessions=new MultiFactorAuthenticationSessionManager(username->new SecurityUser(7L,11L,"owned_actor","",List.of(),true,true,true,true),contexts,admission,verifier);
  var actor=new User();actor.setId(7L);actor.setUsername("owned_actor");
  var resolution=mock(AuthUserResolutionService.class);when(resolution.resolveUserRecordInActiveTenant("owned_actor",11L)).thenAnswer(call->{assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM tenant_user WHERE tenant_id=11 AND user_id=7 AND status='ACTIVE'",Integer.class));return Optional.of(actor);});
  var securityController=new SecurityController(mock(UserRepository.class),mock(com.tiny.platform.core.oauth.service.SecurityService.class),new com.tiny.platform.core.oauth.config.FrontendProperties(),sessions,resolution,mock(com.tiny.platform.core.oauth.service.AuthenticationAuditService.class),mock(com.tiny.platform.core.oauth.session.UserSessionService.class));
  var versions=mock(PermissionVersionService.class);when(versions.resolvePermissionsVersion(7L,11L,"TENANT",11L)).thenReturn("owned-current-native-source");
  var tenants=mock(TenantRepository.class);when(tenants.findLoginBlockedLifecycleStatus(11L)).thenAnswer(call->{assertEquals("ACTIVE",jdbc.queryForObject("SELECT lifecycle_status FROM tenant WHERE id=11",String.class));return Optional.empty();});
  return MockMvcBuilders.standaloneSetup(securityController,new NativeIdentityController(commands,versions))
   .setControllerAdvice(new NativeIdentityExceptionHandler(),new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler())
   .addFilters(new SecurityContextHolderFilter(contexts),new CsrfFilter(csrfRepository),new TenantContextFilter(tenants,versions,security,clock,admission),new TrustedRiskRequestFilter(risk)).build();
 }
 String actualCode()throws Exception{var generator=new com.eatthepath.otp.TimeBasedOneTimePasswordGenerator();var code=generator.generateOneTimePassword(new javax.crypto.spec.SecretKeySpec(new org.apache.commons.codec.binary.Base32().decode(SECRET),generator.getAlgorithm()),Instant.now());return String.format(java.util.Locale.ROOT,"%06d",code);}
 void stepUp()throws Exception{var request=new org.springframework.mock.web.MockHttpServletRequest();request.setSession(session);var csrfToken=csrfRepository.generateToken(request);csrfRepository.saveToken(csrfToken,request,new org.springframework.mock.web.MockHttpServletResponse());new XorCsrfTokenRequestAttributeHandler().handle(request,new org.springframework.mock.web.MockHttpServletResponse(),()->csrfToken);var submittedToken=(CsrfToken)request.getAttribute(CsrfToken.class.getName());mvc.perform(post("/self/security/totp/check").session(session).header(submittedToken.getHeaderName(),submittedToken.getToken()).contentType("application/json").content("{\"totpCode\":\""+actualCode()+"\"}")).andDo(result->{if(result.getResponse().getStatus()!=200)System.out.println("OWNED stepup response "+result.getResponse().getStatus()+" "+result.getResponse().getContentAsString());}).andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true));}
 VerifiedCredentialContext.Snapshot sessionProof(){return SessionTokenSecurityState.readOriginal(session,7,"TENANT",11L,11L);}
 int filteredRows(TrustedRiskFactsPort activeProvider){
  var original=sessionProof();var tx=new TransactionTemplate(new DataSourceTransactionManager(source));tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
  try(var proof=VerifiedCredentialContext.bind(original);var risk=TrustedRiskFactsPip.bind(activeProvider)){
   return tx.execute(status->{var release=currentRelease();return new JdbcTenantRoleGrantFence(source,ZoneOffset.UTC,clock).execute(7,11,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.self.profile.read")).action()),sources->{
    var grants=sources.grants().stream().map(g->new PolicyModel.Grant("source:"+g.rolePermissionId(),"assignment:"+g.assignmentId(),"7",tenantScope,g.action(),("native-identity"),GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt())).toList();
    var request=new PolicyModel.Request("7",tenantScope,tenantScope,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.self.profile.read")).action()),("native-identity"),true,Map.of(),clock.instant());
    var plan=new SqlPolicyQueryCompiler().compile(request,grants,release.policies(),release.platformConstraints(),new SqlPolicyQueryCompiler.Bindings("p.tenant_id",Map.of(),com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("identity.global.password.read").attributeSchema()),sources.validUntil());
    int count=new NamedParameterJdbcTemplate(source).queryForObject("SELECT COUNT(*) FROM user_scope_profile p WHERE p.scope_type='TENANT' AND p.user_id=7 AND "+plan.predicate(),plan.parameters(),Integer.class);
    var point=TrustedRiskDecisions.evaluate(request,grants,release.policies(),release.platformConstraints(),Set.of(),sources.validUntil());assertEquals(point.outcome()==PolicyModel.Outcome.ALLOW?1:0,count,"same actual current sources and risk point/query");return count;
   });});
  }
 }
 @Test void governedActivationRealHttpStepUpReevaluatesSameBusinessAndQuery()throws Exception{
  long epoch=currentRelease().epoch();mvc.perform(get("/self/identity/profile").session(session)).andExpect(status().isForbidden());assertEquals(0,filteredRows(provider));
  stepUp();var accepted=sessionProof();assertEquals(login.authenticationUntil(),accepted.authenticationUntil());assertEquals(login.tokenSecurityVersion(),accepted.tokenSecurityVersion());
  assertEquals(login.originalFactors().getFirst(),accepted.originalFactors().stream().filter(p->p.factorAuthority().equals("FACTOR_PASSWORD")).findFirst().orElseThrow());
  assertEquals(1,accepted.originalFactors().stream().filter(p->p.factorAuthority().equals("FACTOR_TOTP")).count());
  mvc.perform(get("/self/identity/profile").session(session)).andExpect(status().isOk());assertEquals(1,filteredRows(provider));assertEquals(epoch,currentRelease().epoch());
 }
 @Test void revokedBusinessSourceCannotBeRestoredBySupplementaryAuthentication()throws Exception{
  revoke(((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.self.profile.read")).action()));stepUp();mvc.perform(get("/self/identity/profile").session(session)).andExpect(status().isForbidden());
  var proof=sessionProof();assertTrue(proof.originalFactors().stream().anyMatch(p->p.factorAuthority().equals("FACTOR_TOTP")));assertEquals(login.authenticationUntil(),proof.authenticationUntil());
 }
 @Test void absentProviderAfterRealStepUpStillDeniesPointAndQuery()throws Exception{
  stepUp();TrustedRiskFactsPort unavailable=new TrustedRiskFactsPort(){public boolean supports(SubjectBinding binding){return false;}public Capture capture(SubjectBinding binding){throw new AssertionError("Missing provider cannot synthesize risk");}public void guardPhase(Capture capture,Instant until){throw new AssertionError();}};
  buildMvc(unavailable).perform(get("/self/identity/profile").session(session)).andExpect(status().isForbidden());assertEquals(0,filteredRows(unavailable));
 }

 @Test void riskRecencyExpiryOnlyRejectsDependentBusinessAndProviderFaultFailsClosed()throws Exception{
  stepUp();mvc.perform(get("/self/identity/profile").session(session)).andExpect(status().isOk());
  offsetSeconds.set(301);mvc.perform(get("/self/identity/profile").session(session)).andExpect(status().isForbidden());assertEquals(0,filteredRows(provider));
  mvc.perform(get("/sys/users/8/profile").session(session)).andExpect(status().isOk());
  offsetSeconds.set(0);TrustedRiskFactsPort fault=new TrustedRiskFactsPort(){public boolean supports(SubjectBinding binding){return provider.supports(binding);}public Capture capture(SubjectBinding binding){throw new IllegalStateException("Owned provider failure");}public void guardPhase(Capture capture,Instant until){throw new AssertionError();}};
  assertThrows(jakarta.servlet.ServletException.class,()->buildMvc(fault).perform(get("/self/identity/profile").session(session)));assertThrows(IllegalStateException.class,()->filteredRows(fault));
  assertEquals(login.authenticationUntil(),sessionProof().authenticationUntil());
 }
 @Test void unsupportedIndependentControlRiskCannotActivateAndForeignSubjectCannotBorrowFacts(){
  var active=currentRelease();var rules=active.policies().stream().map(p->p.action().equals(PolicyPublication.PROPOSE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()))?new PolicyModel.Policy(p.id(),p.scope(),p.action(),p.resourceType(),p.effect(),new PolicyModel.Equal(TrustedRiskAttributes.TOTP,new PolicyModel.Text("RECENT")),p.obligations()):p).toList();
  controlActor(7);try(var risk=TrustedRiskFactsPip.bind(provider)){
   assertThrows(org.springframework.security.access.AccessDeniedException.class,()->publisher.propose(active.epoch(),new String(new PolicyReleaseCodec().encode(new PolicyRelease(active.epoch()+1,rules,active.platformConstraints())),java.nio.charset.StandardCharsets.UTF_8)));
   assertEquals(active.epoch(),currentRelease().epoch());
   var request=new PolicyModel.Request("8",PolicyPublication.PLATFORM,PolicyPublication.PLATFORM,PolicyPublication.PROPOSE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()),PolicyPublication.RESOURCE,true,Map.of(TrustedRiskAttributes.TOTP,new PolicyModel.Text("RECENT")),clock.instant());
   var tx=new TransactionTemplate(new DataSourceTransactionManager(source));tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
   tx.executeWithoutResult(status->{var enriched=TrustedRiskFactsPip.enrich(request,clock.instant().plusSeconds(1),Set.of(TrustedRiskAttributes.TOTP));assertFalse(enriched.request().facts().containsKey(TrustedRiskAttributes.TOTP));});
  }
 }
 @Test void platformControlRiskRealHttpStepUpPreservesIndependentProposerAndDoesNotRestoreRevokedSource()throws Exception {
  if(requestScope!=null){requestScope.close();requestScope=null;}
  var active=currentRelease();var controlRules=active.policies().stream().map(p->p.action().equals(PolicyPublication.PROPOSE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()))?new PolicyModel.Policy(p.id(),p.scope(),p.action(),p.resourceType(),p.effect(),new PolicyModel.Equal(TrustedRiskAttributes.TOTP,new PolicyModel.Text("RECENT")),p.obligations()):p).toList();
  policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,controlRules,active.platformConstraints()),"explicit-owned-initial-control-risk");
  jdbc.update("UPDATE user_auth_credential SET authentication_configuration=JSON_OBJECT('password',?) WHERE user_id=7 AND realm_key='PLATFORM' AND authentication_type='PASSWORD'",encoder.encode("owned-platform-password"));
  jdbc.update("INSERT INTO user_auth_credential(user_id,authentication_provider,authentication_type,authentication_configuration,realm_type,realm_scope_id,credential_generation,last_verified_at) VALUES(7,'LOCAL','TOTP',JSON_OBJECT('activated',true,'secretKey',?),'PLATFORM',NULL,1,NOW(6))",SECRET);
  jdbc.update("INSERT INTO user_auth_scope_policy(credential_id,scope_type,scope_id,scope_key,is_method_enabled) SELECT id,'PLATFORM',NULL,'PLATFORM',TRUE FROM user_auth_credential WHERE user_id=7 AND realm_key='PLATFORM' AND authentication_type='TOTP'");
  var target=new ActiveScopeCredentialAcceptance.Target("PLATFORM",null,null);
  var password=new JdbcCredentialRealmVerifier(source,clock,ZoneOffset.UTC,encoder::matches,3,Duration.ofMinutes(1)).verifyFreshPassword(7,target,"owned-platform-password",clock.instant().plusSeconds(900));
  var original=admission.acceptFresh(List.of(password),target,clock.instant().plusSeconds(900));
  session=new MockHttpSession();session.setAttribute(TenantContextContract.SESSION_ACTIVE_SCOPE_TYPE_KEY,"PLATFORM");session.setMaxInactiveInterval(600);SessionAuthenticationLifetime.installVerifiedLogin(session,password.verifiedAt(),original.authenticationUntil(),clock.instant());SessionTokenSecurityState.stampAcceptedScope(session,original);
  var token=new MultiFactorAuthenticationToken("owned_actor",null,MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,Set.of(MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD),AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),original.originalFactors()));token.setDetails(new SecurityUser(7L,null,"owned_actor","",List.of(),true,true,true,true));token.setOriginalAuthentication(original);
  var ctx=SecurityContextHolder.createEmptyContext();ctx.setAuthentication(token);session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,ctx);SecurityContextHolder.clearContext();TenantContext.clear();
  var contexts=new HttpSessionSecurityContextRepository();var totp=new JdbcCredentialTotpVerifier(source,clock,ZoneOffset.UTC,new TotpService()::verify,3,Duration.ofMinutes(1),Duration.ofMinutes(1));
  var sessions=new MultiFactorAuthenticationSessionManager(username->new SecurityUser(7L,null,"owned_actor","",List.of(),true,true,true,true),contexts,admission,totp);
  var actor=new User();actor.setId(7L);actor.setUsername("owned_actor");var resolution=mock(AuthUserResolutionService.class);when(resolution.resolveUserRecordInPlatform("owned_actor")).thenAnswer(call->{assertEquals("ACTIVE",jdbc.queryForObject("SELECT status FROM platform_user_profile WHERE user_id=7",String.class));return Optional.of(actor);});
  var controller=new SecurityController(mock(UserRepository.class),mock(com.tiny.platform.core.oauth.service.SecurityService.class),new com.tiny.platform.core.oauth.config.FrontendProperties(),sessions,resolution,mock(com.tiny.platform.core.oauth.service.AuthenticationAuditService.class),mock(com.tiny.platform.core.oauth.session.UserSessionService.class));
  var versions=mock(PermissionVersionService.class);when(versions.resolvePermissionsVersion(7L,null,"PLATFORM",null)).thenReturn("owned-platform-current-native");
  mvc=MockMvcBuilders.standaloneSetup(controller,new com.tiny.platform.application.controller.pbac.PolicyPublicationController(publisher)).setControllerAdvice(new com.tiny.platform.accesscontrol.adapter.web.pbac.PolicyPublicationExceptionHandler()).addFilters(new SecurityContextHolderFilter(contexts),new CsrfFilter(csrfRepository),new TenantContextFilter(mock(TenantRepository.class),versions,security,clock,admission),new TrustedRiskRequestFilter(provider)).build();
  var current=currentRelease();var candidate=new PolicyRelease(current.epoch()+1,current.policies(),current.platformConstraints());var body=new tools.jackson.databind.ObjectMapper().writeValueAsString(Map.of("expectedEpoch",current.epoch(),"document",new String(new PolicyReleaseCodec().encode(candidate),java.nio.charset.StandardCharsets.UTF_8)));
  platformProposal(body).andExpect(status().isForbidden());stepUp();
  var accepted=SessionTokenSecurityState.readOriginal(session,7,"PLATFORM",null,null);assertEquals(original.authenticationUntil(),accepted.authenticationUntil());assertTrue(accepted.originalFactors().contains(password));
  var submitted=platformProposal(body).andExpect(status().isCreated()).andReturn();var result=new tools.jackson.databind.ObjectMapper().readTree(submitted.getResponse().getContentAsString());
  controlActor(8);publisher.approve(result.get("id").asText(),result.get("digest").asText());assertEquals(candidate.epoch(),currentRelease().epoch());
  if(requestScope!=null){requestScope.close();requestScope=null;}SecurityContextHolder.clearContext();TenantContext.clear();
  jdbc.update("DELETE FROM role_permission WHERE role_id=900002 AND permission_id=(SELECT id FROM permission WHERE permission_code=? AND normalized_tenant_id=0)",PolicyPublication.PROPOSE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()));
  stepUp();var after=currentRelease();var next=new PolicyRelease(after.epoch()+1,after.policies(),after.platformConstraints());var nextBody=new tools.jackson.databind.ObjectMapper().writeValueAsString(Map.of("expectedEpoch",after.epoch(),"document",new String(new PolicyReleaseCodec().encode(next),java.nio.charset.StandardCharsets.UTF_8)));platformProposal(nextBody).andExpect(status().isForbidden());assertEquals(after.epoch(),currentRelease().epoch());
 }
 ResultActions platformProposal(String body)throws Exception {
  var request=new org.springframework.mock.web.MockHttpServletRequest();request.setSession(session);var csrf=csrfRepository.generateToken(request);csrfRepository.saveToken(csrf,request,new org.springframework.mock.web.MockHttpServletResponse());new XorCsrfTokenRequestAttributeHandler().handle(request,new org.springframework.mock.web.MockHttpServletResponse(),()->csrf);var submitted=(CsrfToken)request.getAttribute(CsrfToken.class.getName());return mvc.perform(post("/platform/policies/proposals").session(session).header(submitted.getHeaderName(),submitted.getToken()).contentType("application/json").content(body));
 }

}
