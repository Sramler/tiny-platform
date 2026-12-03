package com.tiny.platform.application.controller.user;
import com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;

import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.security.PermissionVersionService;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.*;
import com.tiny.platform.accesscontrol.adapter.web.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.*;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.assertThat;

/** Actual standalone MVC and independent metadata/manager admission; real DB/final PEP remain separate. */
class NativeTotpControllerTest {
    static final String UUID_TEXT="12345678-1234-1234-1234-123456789abc";
    static final String URI="otpauth://totp/Owned:alice?secret=JBSWY3DPEHPK3PXP&issuer=Owned";
    NativeTotpCommands commands;PermissionVersionService versions;MockMvc mvc;
    @BeforeEach void setup(){commands=mock(NativeTotpCommands.class);versions=mock(PermissionVersionService.class);mvc=MockMvcBuilders.standaloneSetup(new NativeTotpController(commands,versions)).setControllerAdvice(new com.tiny.platform.identityaccess.adapter.web.security.VerifiedCredentialExceptionHandler(),new NativeIdentityExceptionHandler(),new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();original(11L);when(versions.resolvePermissionsVersion(7L,11L,"TENANT",11L)).thenReturn("current-pv");}
    @AfterEach void clear(){VerifiedCredentialContext.clear();SecurityContextHolder.clearContext();TenantContext.clear();}
    NativeTotpCommands.View pending(){return new NativeTotpCommands.View(new NativeIdentityCommands.CredentialView("7","91","2","GLOBAL","ACTIVE",true),new NativeTotpCommands.Enrollment(UUID_TEXT,"1","PENDING",Instant.parse("2026-10-08T00:15:00Z"),null,"0"));}
@Test void wrongEnrollmentCodeDoesNotMasqueradeAsRevokedLogin()throws Exception{
    doThrow(new NativeTotpCommands.EnrollmentCodeRejected()).when(commands).activate(any());
    mvc.perform(post("/self/identity/totp/enrollments/"+UUID_TEXT+"/activate").contentType("application/json").content(activateJson()))
      .andExpect(status().is(422)).andExpect(header().string("Cache-Control","no-store"))
      .andExpect(jsonPath("$.code").value("TOTP_ENROLLMENT_CODE_REJECTED")).andExpect(jsonPath("$.error").doesNotExist());
    doThrow(new VerifiedCredentialContext.Rejected("revoked")).when(commands).activate(any());
    mvc.perform(post("/self/identity/totp/enrollments/"+UUID_TEXT+"/activate").contentType("application/json").content(activateJson()))
      .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error").value("token_revoked"));
}
    @Test void readNeverDisclosesSecretOrSetupUriAndSetupIsSeparateNoStoreCommand()throws Exception{
        when(commands.read()).thenReturn(pending());when(commands.setup(any())).thenReturn(new NativeTotpCommands.SetupResult(pending(),URI));
        var read=mvc.perform(get("/self/identity/totp")).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.credential.realmKey").value("GLOBAL")).andExpect(jsonPath("$.enrollment.baseCredentialGeneration").value("0")).andExpect(jsonPath("$.otpauthUri").doesNotExist()).andExpect(jsonPath("$.secretKey").doesNotExist()).andReturn();
        assertThat(read.getResponse().getContentAsString()).doesNotContain("JBSWY3DPEHPK3PXP");
        mvc.perform(post("/self/identity/totp/enrollments").contentType("application/json").content(setupJson())).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.otpauthUri").value(URI)).andExpect(jsonPath("$.permissionsVersion").value("current-pv"));
        verify(commands).read();verify(commands).setup(new NativeTotpCommands.Setup(UUID.fromString(UUID_TEXT),"2",null,"0"));verifyNoMoreInteractions(commands);
    }
    @Test void activateUsesExactPendingGenerationZeroDespiteSelectedGlobalGenerationTwo()throws Exception{
        mvc.perform(post("/self/identity/totp/enrollments/"+UUID_TEXT+"/activate").contentType("application/json").content(activateJson())).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.requiresRelogin").value(true));
        verify(commands).activate(new NativeTotpCommands.Activate(UUID.fromString(UUID_TEXT),UUID_TEXT,"1","0","123456"));verifyNoMoreInteractions(commands);
    }
    @Test void revokeStrongInvalidationReturnsReceiptWithoutReenteringSourceOrMaterialReaders()throws Exception{
        var invalidated=new AtomicBoolean();doAnswer(call->{invalidated.set(true);return null;}).when(commands).revoke(any());
        mvc.perform(post("/self/identity/totp/revoke").contentType("application/json").content(revokeJson())).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.requiresRelogin").value(true)).andExpect(jsonPath("$.subjectId").value("7")).andExpect(jsonPath("$.permissionsVersion").value("current-pv"));
        assertThat(invalidated.get()).isTrue();verify(commands).revoke(new NativeTotpCommands.Revoke(UUID.fromString(UUID_TEXT),"91","2",true));verifyNoMoreInteractions(commands);
    }
    @Test void actualHttpStrictJsonRejectsNumbersBooleanCoercionAndUnknownAuthorityFields()throws Exception{
        for(String body:List.of(setupJson().replace("\""+UUID_TEXT+"\"","7"),setupJson().replace("\"2\"","2"),setupJson().replace("\"0\"","0"),setupJson().replace("null","7"),setupJson().replace("\"0\"}","\"0\",\"roles\":[\"admin\"]}")))
            mvc.perform(post("/self/identity/totp/enrollments").contentType("application/json").content(body)).andExpect(status().isBadRequest());
        for(String body:List.of(activateJson().replace("\"123456\"","123456"),activateJson().replace("\"123456\"","\"12345\""),activateJson().replace("\"1\"","1"),activateJson().replace("\"0\"","0"),activateJson().replace("\"123456\"}","\"123456\",\"verifiedAt\":\"2026-10-08T00:00:00Z\"}")))
            mvc.perform(post("/self/identity/totp/enrollments/"+UUID_TEXT+"/activate").contentType("application/json").content(body)).andExpect(status().isBadRequest());
        for(String body:List.of(revokeJson().replace("\"91\"","91"),revokeJson().replace("\"2\"","2"),revokeJson().replace("true","\"true\""),revokeJson().replace("true","1"),revokeJson().replace("true}","true,\"sharedAcrossScopes\":false}")))
            mvc.perform(post("/self/identity/totp/revoke").contentType("application/json").content(body)).andExpect(status().isBadRequest());
        verifyNoInteractions(commands,versions);
    }
    @Test void missingOriginalActorWrongSubjectAndWrongScopeNeverReachNativePort()throws Exception{
        VerifiedCredentialContext.clear();mvc.perform(get("/self/identity/totp")).andExpect(status().isUnauthorized());
        original(11L);SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(new SecurityUser(8L,11L,"other","",List.of(),true,true,true,true),null,List.of()));mvc.perform(get("/self/identity/totp")).andExpect(status().isUnauthorized());
        original(11L);TenantContext.setActiveScopeId(12L);mvc.perform(post("/self/identity/totp/enrollments").contentType("application/json").content(setupJson())).andExpect(status().isUnauthorized());verifyNoInteractions(commands,versions);
    }
    @Test void allFourMetadataBindingsHaveDistinctNativeActionsInBothExactScopes(){
        var registry=OperationRegistry.aggregate(List.of(ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-totp"),com.tiny.platform.testsupport.OperationConfigurationFixture.load())));
        for(Long tenant:new Long[]{11L,null}){
            original(tenant);String prefix=tenant==null?"identity.platform.self.totp.":"identity.self.totp.";
            for(String[] route:routes()){
                var request=new MockHttpServletRequest(route[0],route[1]);var binding=com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("NativeIdentity").resolveBinding(request).orElseThrow();
                assertThat(binding.invocation().executionPoint()).isEqualTo(prefix+route[2]);assertThat(binding.scope()).isEqualTo(TinyAuthorizationManager.Scope.PLATFORM_OR_TENANT);
                assertThat(registry.requireExecutionPoint(binding.invocation().executionPoint()).action()).isEqualTo((tenant==null?"platform":"system")+":self:totp:"+route[2]);
                assertThat(admitted(request)).isTrue();
            }
        }
        assertThat(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("NativeIdentity").resolve(new MockHttpServletRequest("GET","/self/identity/totp/enrollments"))).isEmpty();
        assertThat(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("NativeIdentity").resolve(new MockHttpServletRequest("POST","/self/security/totp/bind-form"))).isEmpty();
    }
    @Test void independentHttpAdmissionRejectsUnstampedWrongScopeAndAnotherSubject(){
        for(String[] route:routes()){
            original(11L);var request=new MockHttpServletRequest(route[0],route[1]);assertThat(admitted(request)).isTrue();
            VerifiedCredentialContext.clear();assertThat(admitted(request)).isFalse();
            original(11L);TenantContext.setActiveScopeId(12L);assertThat(admitted(request)).isFalse();
            original(11L);SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(new SecurityUser(8L,11L,"other","",List.of(),true,true,true,true),null,List.of()));assertThat(admitted(request)).isFalse();
        }
    }
    @Test void httpAdmissionIsNotBusinessPermissionAndNativePolicyDenialStillPropagates()throws Exception{
        assertThat(admitted(new MockHttpServletRequest("GET","/self/identity/totp"))).isTrue();
        when(commands.read()).thenThrow(new com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected(new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Decision(com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Outcome.DENY,"NO_COMPLETE_AUTHORIZATION",Set.of(),Set.of(),Set.of())));mvc.perform(get("/self/identity/totp")).andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NO_COMPLETE_AUTHORIZATION"));verify(commands).read();verifyNoInteractions(versions);
    }
    @Test void revisionConflictIs409ButAuditInfrastructureFailureNeverBecomesConflict()throws Exception {
        when(commands.setup(org.mockito.ArgumentMatchers.any())).thenThrow(new NativeIdentityCommands.Conflict());
        mvc.perform(post("/self/identity/totp/enrollments").contentType("application/json").content(setupJson())).andExpect(status().isConflict()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.code").value("identity_revision_conflict"));
        reset(commands);when(commands.setup(org.mockito.ArgumentMatchers.any())).thenThrow(new IllegalStateException("mandatory-audit-down"));
        org.assertj.core.api.Assertions.assertThatThrownBy(()->mvc.perform(post("/self/identity/totp/enrollments").contentType("application/json").content(setupJson()))).hasRootCauseInstanceOf(IllegalStateException.class).hasRootCauseMessage("mandatory-audit-down");
        verifyNoInteractions(versions);
    }
    boolean admitted(MockHttpServletRequest request){return ((AuthorizationDecision)com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.authorizer("NativeIdentity").authorize(()->SecurityContextHolder.getContext().getAuthentication(),new RequestAuthorizationContext(request))).isGranted();}
    List<String[]> routes(){return List.of(new String[]{"GET","/self/identity/totp","read"},new String[]{"POST","/self/identity/totp/enrollments","setup"},new String[]{"POST","/self/identity/totp/enrollments/"+UUID_TEXT+"/activate","activate"},new String[]{"POST","/self/identity/totp/revoke","revoke"});}
    String setupJson(){return "{\"commandId\":\""+UUID_TEXT+"\",\"expectedCredentialGeneration\":\"2\",\"expectedEnrollmentId\":null,\"expectedEnrollmentRevision\":\"0\"}";}
    String activateJson(){return "{\"commandId\":\""+UUID_TEXT+"\",\"expectedEnrollmentRevision\":\"1\",\"expectedCredentialGeneration\":\"0\",\"totpCode\":\"123456\"}";}
    String revokeJson(){return "{\"commandId\":\""+UUID_TEXT+"\",\"expectedCredentialId\":\"91\",\"expectedCredentialGeneration\":\"2\",\"confirmAccountRevocation\":true}";}
    void original(Long tenant){VerifiedCredentialContext.clear();String scope=tenant==null?"PLATFORM":"TENANT";Instant verified=Instant.parse("2026-10-08T00:00:00Z");
        var origin=new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,scope,tenant,tenant,"1",Instant.EPOCH);
        var proof=new CredentialRealmProof(7,31,1,new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL,null),"FACTOR_PASSWORD",verified,origin);
        VerifiedCredentialContext.bind(new VerifiedCredentialContext.Snapshot(7,tenant,scope,tenant,"a".repeat(64),Instant.EPOCH,verified.plusSeconds(300),verified.plusSeconds(300),List.of(proof),VerifiedCredentialContext.Kind.REQUEST));
        TenantContext.setActiveScopeType(scope);TenantContext.setActiveTenantId(tenant);TenantContext.setActiveScopeId(tenant);SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(new SecurityUser(7L,tenant,"alice","",List.of(),true,true,true,true),null,List.of()));}
}
