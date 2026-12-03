package com.tiny.platform.application.controller.user;

import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.security.PermissionVersionService;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.NativeIdentityCommands;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.assertThat;

/** Actual MVC JSON/mapping contract; native MySQL tests separately own command/source/credential fencing. */
class NativeIdentityControllerTest {
    static final String COMMAND="12345678-1234-1234-1234-123456789abc";
    static final String PROFILE="{\"displayName\":\"Tenant Alice\",\"email\":\"alice@example.com\",\"phone\":\"123\"}";
    static final String DEFINITION="{\"username\":\"alice\",\"userCode\":\"alice_1\",\"enabled\":true,\"accountNonExpired\":true,\"accountNonLocked\":true,\"credentialsNonExpired\":true}";
    NativeIdentityCommands commands;PermissionVersionService versions;MockMvc mvc;
    @BeforeEach void setup(){
        commands=mock(NativeIdentityCommands.class);versions=mock(PermissionVersionService.class);
        mvc=MockMvcBuilders.standaloneSetup(new NativeIdentityController(commands,versions)).setControllerAdvice(new NativeIdentityExceptionHandler(),new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler(),new com.tiny.platform.accesscontrol.adapter.web.pbac.OperationVerificationExceptionHandler()).build();
        original(2L);
        when(versions.resolvePermissionsVersion(5L,2L,"TENANT",2L)).thenReturn("current-pv");
    }
    @AfterEach void cleanup(){VerifiedCredentialContext.clear();SecurityContextHolder.clearContext();TenantContext.clear();}
    @Test void tenantEditFormOnlyReadsTheEditProjectionAndKeepsIndependentViewProtected() throws Exception {
        var profile=new NativeIdentityCommands.Profile("Tenant Alice","alice@example.com","123");
        when(commands.readTenantProfileForEdit(9L)).thenReturn(new NativeIdentityCommands.View("9","3",profile));
        when(commands.readTenantProfile(9L)).thenThrow(new org.springframework.security.access.AccessDeniedException("view"));
        mvc.perform(get("/sys/users/9/profile/edit")).andExpect(status().isOk())
            .andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.revision").value("3"))
            .andExpect(jsonPath("$.tenantId").value("2")).andExpect(jsonPath("$.profile.displayName").value("Tenant Alice"));
        mvc.perform(get("/sys/users/9/profile")).andExpect(status().isForbidden());
        verify(commands).readTenantProfileForEdit(9L);
        verify(commands).readTenantProfile(9L);
        verifyNoMoreInteractions(commands);
    }
    @Test void strictHttpJsonRejectsCoercionAndUnknownAuthorityFieldsBeforePort() throws Exception {
        for(String body:List.of(
                "{\"commandId\":7,\"expectedRevision\":\"1\",\"profile\":"+PROFILE+"}",
                "{\"commandId\":\""+COMMAND+"\",\"expectedRevision\":1,\"profile\":"+PROFILE+"}",
                "{\"commandId\":\""+COMMAND+"\",\"expectedRevision\":\"1\",\"roles\":[\"admin\"],\"profile\":"+PROFILE+"}",
                "{\"commandId\":\""+COMMAND+"\",\"expectedRevision\":\"1\",\"profile\":{\"displayName\":7}}",
                "{\"commandId\":\""+COMMAND+"\",\"expectedRevision\":\"1\",\"profile\":{\"enabled\":true}}")){
            mvc.perform(put("/sys/users/9/profile").contentType("application/json").content(body)).andExpect(status().isBadRequest());
        }
        for(String body:List.of(
                "{\"commandId\":\""+COMMAND+"\",\"expectedGeneration\":1,\"newPassword\":\"secret\"}",
                "{\"commandId\":\""+COMMAND+"\",\"expectedGeneration\":\"1\",\"newPassword\":12}"))
            mvc.perform(put("/sys/users/9/password").contentType("application/json").content(body)).andExpect(status().isNotFound());
        String password="{\"commandId\":\""+COMMAND+"\",\"expectedCredentialId\":\"31\",\"expectedGeneration\":\"1\",\"oldPassword\":\"old\",\"newPassword\":\"new\",\"confirmAccountChange\":false}";
        for(String body:List.of(password.replace("\"31\"","31"),password.replace("\"1\"","1"),password.replace("false","\"false\""),password.replace("false","0"),password.replace("false}","false,\"sharedAcrossScopes\":true}")))
            mvc.perform(post("/self/identity/password").contentType("application/json").content(body)).andExpect(status().isBadRequest());
        for(String definition:List.of(DEFINITION.replace("true","\"true\""),DEFINITION.replace("true","1"),DEFINITION.replace("true}","true,\"roles\":[\"admin\"]}")))
            mvc.perform(post("/platform/identities").contentType("application/json").content("{\"commandId\":\""+COMMAND+"\",\"definition\":"+definition+"}")).andExpect(status().isBadRequest());
        verifyNoInteractions(commands);
    }
    @Test void tenantProfileProvisionAndPasswordUseDistinctNativeMethodsAndCurrentContext() throws Exception {
        var profile=new NativeIdentityCommands.Profile("Tenant Alice","alice@example.com","123");
        var view=new NativeIdentityCommands.View("9","2",profile);
        when(commands.readTenantProfile(9L)).thenReturn(view);when(commands.updateTenantProfile(any())).thenReturn(view);when(commands.provisionTenantIdentity(any())).thenReturn(view);
        mvc.perform(get("/sys/users/9/profile")).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.permissionsVersion").value("current-pv")).andExpect(jsonPath("$.subjectId").value("5")).andExpect(jsonPath("$.tenantId").value("2")).andExpect(jsonPath("$.profile.displayName").value("Tenant Alice"));
        mvc.perform(put("/sys/users/9/profile").contentType("application/json").content("{\"commandId\":\""+COMMAND+"\",\"expectedRevision\":\"1\",\"profile\":"+PROFILE+"}")).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"));
        mvc.perform(post("/sys/user-provisions").contentType("application/json").content("{\"commandId\":\""+COMMAND+"\",\"username\":\"alice\",\"userCode\":\"alice_1\",\"profile\":"+PROFILE+",\"initialPassword\":\"initial-secret\"}")).andExpect(status().isCreated()).andExpect(header().string("Cache-Control","no-store"));
        mvc.perform(get("/sys/users/9/credential")).andExpect(status().isNotFound());
        mvc.perform(put("/sys/users/9/password").contentType("application/json").content("{\"commandId\":\""+COMMAND+"\",\"expectedGeneration\":\"1\",\"newPassword\":\"new-secret\"}")).andExpect(status().isNotFound());
        verify(commands).readTenantProfile(9L);verify(commands).updateTenantProfile(new NativeIdentityCommands.ProfileUpdate(java.util.UUID.fromString(COMMAND),9L,"1",profile));
        verify(commands).provisionTenantIdentity(new NativeIdentityCommands.Provision(java.util.UUID.fromString(COMMAND),"alice","alice_1",profile,"initial-secret"));verifyNoMoreInteractions(commands);
    }
    @Test void platformCreationReturnsNewIdentityAndNeverAcceptsRoleInjection() throws Exception {
        original(null);
        when(versions.resolvePermissionsVersion(5L,null,"PLATFORM",null)).thenReturn("platform-current-pv");
        var profile=new NativeIdentityCommands.Profile("Tenant Alice","alice@example.com","123");
        when(commands.provisionPlatformIdentity(any())).thenReturn(new NativeIdentityCommands.View("91","1",profile));
        String body="{\"commandId\":\""+COMMAND+"\",\"username\":\"alice\",\"userCode\":\"alice_1\",\"profile\":"+PROFILE+",\"initialPassword\":\"initial-secret\"}";
        mvc.perform(post("/platform/user-provisions").contentType("application/json").content(body))
            .andExpect(status().isCreated()).andExpect(header().string("Cache-Control","no-store"))
            .andExpect(jsonPath("$.scopeType").value("PLATFORM"))
            .andExpect(jsonPath("$.permissionsVersion").value("platform-current-pv"))
            .andExpect(jsonPath("$.initialPassword").doesNotExist());
        verify(commands).provisionPlatformIdentity(new NativeIdentityCommands.Provision(java.util.UUID.fromString(COMMAND),"alice","alice_1",profile,"initial-secret"));
        clearInvocations(commands);
        mvc.perform(post("/platform/user-provisions").contentType("application/json").content(body.substring(0,body.length()-1)+",\"roleIds\":[1040]}"))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(commands);
    }
    @Test void platformCreationRequiresExplicitRecentAuthenticationChallengeWithoutSuccessReceipt() throws Exception {
        original(null);
        when(commands.provisionPlatformIdentity(any())).thenThrow(verificationRequired("platform:user:create"));
        mvc.perform(post("/platform/user-provisions").contentType("application/json").content("{\"commandId\":\""+COMMAND+"\",\"username\":\"alice\",\"userCode\":\"alice_1\",\"profile\":"+PROFILE+",\"initialPassword\":\"initial-secret\"}"))
            .andExpect(status().is(428)).andExpect(header().string("Cache-Control","no-store"))
            .andExpect(jsonPath("$.code").value("OPERATION_VERIFICATION_REQUIRED"))
            .andExpect(jsonPath("$.initialPassword").doesNotExist())
            .andExpect(jsonPath("$.permissionsVersion").doesNotExist());
        verifyNoInteractions(versions);
    }
    @Test void ownPasswordRulesAgreeWithTheEncoderBoundAndRejectControls() {
        var rules = NativeIdentityCommands.NewPasswordRules.ACCOUNT_PASSWORD;
        rules.validate("a".repeat(12));
        rules.validate("中".repeat(24));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> rules.validate("a".repeat(11)));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> rules.validate("中".repeat(25)));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> rules.validate("a".repeat(12) + "\u0085"));
    }
    @Test void selfProfileAndCredentialAreSeparateFromAuthenticationSnapshot() throws Exception {
        when(commands.readOwnProfile()).thenReturn(new NativeIdentityCommands.View("5","3",new NativeIdentityCommands.Profile("Controlled label",null,null)));
        when(commands.updateOwnProfile(any(),eq("2"),any())).thenReturn(new NativeIdentityCommands.View("5","3",new NativeIdentityCommands.Profile("Tenant Alice","alice@example.com","123")));
        when(commands.readOwnPassword()).thenReturn(new NativeIdentityCommands.SelfPasswordView(new NativeIdentityCommands.CredentialView("5","31","1","GLOBAL","ACTIVE",true),false));
        mvc.perform(get("/self/identity/profile")).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.profile.displayName").value("Controlled label"));
        mvc.perform(put("/self/identity/profile").contentType("application/json").content("{\"commandId\":\""+COMMAND+"\",\"expectedRevision\":\"2\",\"profile\":"+PROFILE+"}")).andExpect(status().isOk());
        mvc.perform(get("/self/identity/credential")).andExpect(status().isOk()).andExpect(jsonPath("$.sharedAcrossScopes").value(true))
            .andExpect(jsonPath("$.canChangePassword").value(false)).andExpect(jsonPath("$.newPasswordRules.minLength").value(12))
            .andExpect(jsonPath("$.newPasswordRules.maxUtf8Bytes").value(72));
        verify(commands).readOwnProfile();verify(commands).updateOwnProfile(eq(java.util.UUID.fromString(COMMAND)),eq("2"),any());verify(commands).readOwnPassword();verifyNoMoreInteractions(commands);
    }
    @Test void authenticationSnapshotCannotBypassIndependentProfilePermission() throws Exception {
        when(commands.readOwnProfile()).thenThrow(new org.springframework.security.access.AccessDeniedException("Profile source revoked"));
        mvc.perform(get("/self/identity/profile")).andExpect(status().isForbidden());
        verify(commands).readOwnProfile();verifyNoMoreInteractions(commands);verifyNoInteractions(versions);
    }
    @Test void globalDefinitionHasIndependentPlatformMappingsAndNoStore() throws Exception {
        original(null);when(versions.resolvePermissionsVersion(5L,null,"PLATFORM",null)).thenReturn("platform-current-pv");
        var definition=new NativeIdentityCommands.Definition("alice","alice_1",true,true,true,true);var view=new NativeIdentityCommands.GlobalView("9","2",definition,false,false,new NativeIdentityCommands.EditPresentation("CONDITIONAL",java.util.Set.of("enabled")));
        when(commands.readGlobalIdentity(9L)).thenReturn(view);when(commands.createGlobalIdentity(any(),any())).thenReturn(view);when(commands.updateGlobalIdentity(any())).thenReturn(view);
        mvc.perform(get("/platform/identities/9")).andExpect(status().isOk()).andExpect(jsonPath("$.editPresentation.state").value("CONDITIONAL")).andExpect(jsonPath("$.editPresentation.editableFields[0]").value("enabled")).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.scopeType").value("PLATFORM")).andExpect(jsonPath("$.permissionsVersion").value("platform-current-pv"));
        mvc.perform(post("/platform/identities").contentType("application/json").content("{\"commandId\":\""+COMMAND+"\",\"definition\":"+DEFINITION+"}")).andExpect(status().isCreated()).andExpect(header().string("Cache-Control","no-store"));
        mvc.perform(put("/platform/identities/9").contentType("application/json").content("{\"commandId\":\""+COMMAND+"\",\"expectedRevision\":\"1\",\"definition\":"+DEFINITION+"}")).andExpect(status().isOk());
        verify(commands).readGlobalIdentity(9L);verify(commands).createGlobalIdentity(java.util.UUID.fromString(COMMAND),definition);verify(commands).updateGlobalIdentity(new NativeIdentityCommands.GlobalUpdate(java.util.UUID.fromString(COMMAND),9L,"1",definition));verifyNoMoreInteractions(commands);
    }
    @Test void editReadUsesItsOwnPortAndNeverFallsBackToIndependentView() throws Exception {
        original(null);when(versions.resolvePermissionsVersion(5L,null,"PLATFORM",null)).thenReturn("platform-current-pv");
        var definition=new NativeIdentityCommands.Definition("alice","alice_1",true,true,true,true);
        when(commands.readGlobalIdentityForEdit(9L)).thenReturn(new NativeIdentityCommands.GlobalView("9","4",definition,false));
        mvc.perform(get("/platform/identities/9/edit")).andExpect(status().isOk())
            .andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.revision").value("4"));
        verify(commands).readGlobalIdentityForEdit(9L);verify(commands,never()).readGlobalIdentity(anyLong());
        when(commands.readGlobalIdentityForEdit(9L)).thenThrow(new org.springframework.security.access.AccessDeniedException("update revoked"));
        mvc.perform(get("/platform/identities/9/edit")).andExpect(status().isForbidden());
        verify(commands,never()).readGlobalIdentity(anyLong());
    }
    @Test void successfulOwnPasswordRevocationStillReturnsReloginReceiptWithoutRevalidatingOldMaterial() throws Exception {
        var revoked=new AtomicBoolean();doAnswer(call->{revoked.set(true);return null;}).when(commands).changeOwnPassword(any());
        mvc.perform(post("/self/identity/password").contentType("application/json").content("{\"commandId\":\""+COMMAND+"\",\"expectedCredentialId\":\"31\",\"expectedGeneration\":\"1\",\"oldPassword\":\"old\",\"newPassword\":\"new\",\"confirmAccountChange\":true}"))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.requiresRelogin").value(true)).andExpect(jsonPath("$.affectedRealm").value("GLOBAL")).andExpect(jsonPath("$.permissionsVersion").value("current-pv"));
        assertThat(revoked.get()).isTrue();verify(commands).changeOwnPassword(new NativeIdentityCommands.PasswordChange(java.util.UUID.fromString(COMMAND),"31","1","old","new",true));verifyNoMoreInteractions(commands);
    }
    @Test void responsePermissionVersionReloadsForEachNativeResult() throws Exception {
        when(commands.readOwnProfile()).thenReturn(new NativeIdentityCommands.View("5","1",new NativeIdentityCommands.Profile("Controlled",null,null)));
        when(versions.resolvePermissionsVersion(5L,2L,"TENANT",2L)).thenReturn("pv-before","pv-after");
        mvc.perform(get("/self/identity/profile")).andExpect(status().isOk()).andExpect(jsonPath("$.permissionsVersion").value("pv-before"));
        mvc.perform(get("/self/identity/profile")).andExpect(status().isOk()).andExpect(jsonPath("$.permissionsVersion").value("pv-after"));
        verify(versions,times(2)).resolvePermissionsVersion(5L,2L,"TENANT",2L);
    }
    @Test void responseRequiresOriginalActorAndExactScope() throws Exception {
        when(commands.readOwnProfile()).thenReturn(new NativeIdentityCommands.View("5","1",new NativeIdentityCommands.Profile("Controlled",null,null)));
        VerifiedCredentialContext.clear();mvc.perform(get("/self/identity/profile")).andExpect(status().isUnauthorized());
        original(2L);TenantContext.setActiveTenantId(9L);TenantContext.setActiveScopeId(9L);mvc.perform(get("/self/identity/profile")).andExpect(status().isUnauthorized());
        original(2L);SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(new SecurityUser(6L,2L,"other","",List.of(),true,true,true,true),null,List.of()));mvc.perform(get("/self/identity/profile")).andExpect(status().isUnauthorized());
        verifyNoInteractions(commands,versions);
    }
    @Test void domainPolicyDenialUsesActualPbacAdviceAndRevisionConflictUsesTyped409()throws Exception {
        when(commands.readOwnProfile()).thenThrow(new com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected(new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Decision(com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Outcome.DENY,"NO_COMPLETE_AUTHORIZATION",java.util.Set.of(),java.util.Set.of(),java.util.Set.of())));
        mvc.perform(get("/self/identity/profile")).andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NO_COMPLETE_AUTHORIZATION"));
        doThrow(new NativeIdentityCommands.Conflict()).when(commands).updateOwnProfile(any(),anyString(),any());
        mvc.perform(put("/self/identity/profile").contentType("application/json").content("{\"commandId\":\""+COMMAND+"\",\"expectedRevision\":\"1\",\"profile\":"+PROFILE+"}"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("identity_revision_conflict")).andExpect(header().string("Cache-Control","no-store"));
        verifyNoInteractions(versions);
    }
    @Test void auditFailureCannotBeMisrepresentedAsRevisionConflict()throws Exception {
        doThrow(new IllegalStateException("audit unavailable")).when(commands).updateOwnProfile(any(),anyString(),any());
        org.junit.jupiter.api.Assertions.assertThrows(jakarta.servlet.ServletException.class,()->mvc.perform(put("/self/identity/profile").contentType("application/json").content("{\"commandId\":\""+COMMAND+"\",\"expectedRevision\":\"1\",\"profile\":"+PROFILE+"}")));
        verifyNoInteractions(versions);
    }
    @Test void administratorPasswordResetIsIndependentStrictAndNeverReturnsSecret() throws Exception {
        original(null);when(versions.resolvePermissionsVersion(5L,null,"PLATFORM",null)).thenReturn("platform-current-pv");
        when(commands.readPasswordReset(9L)).thenReturn(new NativeIdentityCommands.CredentialView("9","44","3","GLOBAL","ACTIVE",true));
        mvc.perform(get("/platform/identities/9/password-reset")).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.credentialId").value("44")).andExpect(jsonPath("$.generation").value("3"));
        String body="{\"commandId\":\""+COMMAND+"\",\"expectedCredentialId\":\"44\",\"expectedGeneration\":\"3\",\"newPassword\":\"controlled-new-secret\",\"confirmAccountChange\":true}";
        mvc.perform(post("/platform/identities/9/password-reset").contentType("application/json").content(body)).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.targetRequiresRelogin").value(true)).andExpect(jsonPath("$.requiresRelogin").doesNotExist()).andExpect(jsonPath("$.newPassword").doesNotExist()).andExpect(jsonPath("$.targetUserId").value("9"));
        verify(commands).readPasswordReset(9L);verify(commands).resetPassword(new NativeIdentityCommands.PasswordReset(java.util.UUID.fromString(COMMAND),9L,"44","3","controlled-new-secret",true));
        clearInvocations(commands);
        for(String invalid:List.of(body.replace("\"3\"","3"),body.replace("\"3\"","\"03\""),body.replace("true","\"true\""),body.substring(0,body.length()-1)+",\"oldPassword\":\"injected\"}"))
            mvc.perform(post("/platform/identities/9/password-reset").contentType("application/json").content(invalid)).andExpect(status().isBadRequest());
        verifyNoInteractions(commands);
    }
    @Test void administratorPasswordResetRejectsSelfAndTenantBeforeCommandAndChallengesConfiguredVerification() throws Exception {
        original(null);
        mvc.perform(get("/platform/identities/5/password-reset")).andExpect(status().isForbidden());
        original(2L);mvc.perform(get("/platform/identities/9/password-reset")).andExpect(status().isForbidden());verifyNoInteractions(commands);
        original(null);doThrow(verificationRequired("platform:identity:password:reset")).when(commands).resetPassword(any());
        mvc.perform(post("/platform/identities/9/password-reset").contentType("application/json").content("{\"commandId\":\""+COMMAND+"\",\"expectedCredentialId\":\"44\",\"expectedGeneration\":\"3\",\"newPassword\":\"controlled-new-secret\",\"confirmAccountChange\":true}"))
            .andExpect(status().is(428)).andExpect(jsonPath("$.code").value("OPERATION_VERIFICATION_REQUIRED")).andExpect(jsonPath("$.newPassword").doesNotExist());
    }
    @Test void configuredDeletionUsesSharedVerificationProtocolWithoutSuccessReceipt() throws Exception {
        original(null);
        when(commands.deleteGlobalIdentity(any())).thenThrow(verificationRequired("platform:identity:delete"));
        mvc.perform(post("/platform/identities/9/deletion").contentType("application/json").content("{\"commandId\":\""+COMMAND+"\",\"expectedRevision\":\"1\"}"))
            .andExpect(status().is(428)).andExpect(header().string("Cache-Control","no-store"))
            .andExpect(jsonPath("$.code").value("OPERATION_VERIFICATION_REQUIRED"))
            .andExpect(jsonPath("$.action").value("platform:identity:delete"))
            .andExpect(jsonPath("$.permissionsVersion").doesNotExist());
        verifyNoInteractions(versions);
    }
    private static com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Required verificationRequired(String action) {
        return new com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Required(
            new com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Requirement(action,"1",true,
                java.util.Set.of(com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Method.PASSWORD),60));
    }
    private void original(Long tenant){
        VerifiedCredentialContext.clear();String scope=tenant==null?"PLATFORM":"TENANT";Instant issued=Instant.parse("2026-10-08T00:00:00Z");
        var origin=new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,scope,tenant,tenant,"1",Instant.EPOCH);
        var proof=new CredentialRealmProof(5L,31L,1L,new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL,null),"FACTOR_PASSWORD",issued,origin);
        VerifiedCredentialContext.bind(new VerifiedCredentialContext.Snapshot(5L,tenant,scope,tenant,"a".repeat(64),Instant.EPOCH,issued.plusSeconds(300),issued.plusSeconds(300),List.of(proof),VerifiedCredentialContext.Kind.REQUEST));
        TenantContext.setActiveScopeType(scope);TenantContext.setActiveTenantId(tenant);TenantContext.setActiveScopeId(tenant);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(new SecurityUser(5L,tenant,"alice","",List.of(),true,true,true,true),null,List.of()));
    }
}
