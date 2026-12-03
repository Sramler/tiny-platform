package com.tiny.platform.application.controller.menu.runtime;

import com.tiny.platform.accesscontrol.adapter.web.dto.MenuView;
import com.tiny.platform.core.oauth.security.DefaultAuthenticationResponseContext;
import com.tiny.platform.core.oauth.security.PermissionVersionService;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.infrastructure.menu.pbac.PbacMenuNavigation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import tools.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class MenuRuntimeTreeServiceTest {
    static RuntimeException rejected(String reason) {
        return new com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected(
            new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Decision(
                com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Outcome.DENY, reason,
                java.util.Set.of(), java.util.Set.of(), java.util.Set.of()));
    }
    @Test void expiredReadReloadsCurrentAuthorizationOnce() {
        var auth=actor();var navigation=navigation();
        when(navigation.read()).thenThrow(rejected("AUTHORIZATION_SNAPSHOT_STALE")).thenReturn(snapshot(2));
        assertThat(service(navigation).loadRuntimeTree(auth,null).notModified()).isFalse();
        verify(navigation,times(2)).read();
    }
    static RuntimeException standardRejected(String reason) {
        var decision=new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Decision(
            com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Outcome.DENY,reason,java.util.Set.of(),java.util.Set.of(),java.util.Set.of());
        return new org.springframework.security.authorization.AuthorizationDeniedException("Access denied",
            new com.tiny.platform.accesscontrol.spring.pbac.TinyObjectAuthorizationManager.Rejected(decision));
    }
    @Test void springVerifyResultPreservesOnlyTheBoundedExpiredReadRetry() {
        var auth=actor();var navigation=navigation();
        when(navigation.read()).thenThrow(standardRejected("AUTHORIZATION_SNAPSHOT_STALE")).thenReturn(snapshot(2));
        assertThat(service(navigation).loadRuntimeTree(auth,null).notModified()).isFalse();verify(navigation,times(2)).read();
        reset(navigation);when(navigation.read()).thenThrow(standardRejected("EXPLICIT_DENY"));
        assertThatThrownBy(()->service(navigation).loadRuntimeTree(auth,null)).isInstanceOf(org.springframework.security.authorization.AuthorizationDeniedException.class);
        verify(navigation).read();
        reset(navigation);when(navigation.read()).thenThrow(standardRejected("AUTHORIZATION_SNAPSHOT_STALE"));
        assertThatThrownBy(()->service(navigation).loadRuntimeTree(auth,null)).isInstanceOf(org.springframework.security.authorization.AuthorizationDeniedException.class);
        verify(navigation,times(2)).read();
    }
    @Test void retryCannotResurrectRevokedPermission() {
        var auth=actor();var navigation=navigation();
        when(navigation.read()).thenThrow(rejected("AUTHORIZATION_SNAPSHOT_STALE")).thenThrow(new AccessDeniedException("revoked"));
        assertThatThrownBy(()->service(navigation).loadRuntimeTree(auth,null)).isInstanceOf(AccessDeniedException.class);
        verify(navigation,times(2)).read();
    }
    @Test void unclassifiedAccessDenialDoesNotRetryEvenWithAnExpiryMessage() {
        var auth = actor();
        var navigation = navigation();
        var denied = new AccessDeniedException("Menu authorization expired");
        when(navigation.read()).thenThrow(denied);
        assertThatThrownBy(() -> service(navigation).loadRuntimeTree(auth, null)).isSameAs(denied);
        verify(navigation).read();
    }
    @Test void repeatedExpiryIsBoundedAndPolicyDenialIsNeverRetried() {
        var auth=actor();var navigation=navigation();
        when(navigation.read()).thenThrow(rejected("AUTHORIZATION_SNAPSHOT_STALE"));
        assertThatThrownBy(()->service(navigation).loadRuntimeTree(auth,null)).hasMessage("AUTHORIZATION_SNAPSHOT_STALE");
        verify(navigation,times(2)).read();
        reset(navigation);when(navigation.read()).thenThrow(rejected("EXPLICIT_DENY"));
        assertThatThrownBy(()->service(navigation).loadRuntimeTree(auth,null)).hasMessage("EXPLICIT_DENY");
        verify(navigation).read();
    }
    @AfterEach void clear(){TenantContext.clear();}
    static JwtAuthenticationToken actor(){
        TenantContext.setActiveScopeType("PLATFORM");
        TenantContext.setActiveTenantId(null); TenantContext.setActiveScopeId(null);
        return new JwtAuthenticationToken(Jwt.withTokenValue("test").header("alg","RS256")
            .subject("7").claim("userId",7L).claim("permissionsVersion","v1").build());
    }
    static PbacMenuNavigation.Snapshot snapshot(long epoch){
        return new PbacMenuNavigation.Snapshot(7L,null,epoch,Instant.now().plusSeconds(1),List.of());
    }
    static PbacMenuNavigation navigation(){
        return mock(PbacMenuNavigation.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE));
    }
    static MenuRuntimeTreeService service(PbacMenuNavigation navigation){
        return new MenuRuntimeTreeService(navigation,mock(MenuConfigVersionProvider.class),
            new DefaultAuthenticationResponseContext(mock(PermissionVersionService.class)),new ObjectMapper());
    }
    @Test void referencedTabKeepsItsOwnRouteAndOnlyExposesItsAuthorizedSource() {
        var auth = actor();
        var navigation = navigation();
        var link = new MenuView.PageLink(23L, "角色管理", "/system/role");
        var tab = new MenuView(77L,null,"PLATFORM","case-roles","关联角色",
            "/case/roles","",false,1,"","",false,false,1,70L,true,null,true,List.of(),
            MenuView.ProjectionKind.MENU,"TAB").withPageContent(link,false,null);
        when(navigation.read()).thenReturn(new PbacMenuNavigation.Snapshot(7L,null,1,Instant.now().plusSeconds(5),List.of(tab)));
        var projected = service(navigation).loadRuntimeTree(auth,null).menus().getFirst();
        assertThat(projected.getUrl()).isEqualTo("/case/roles");
        assertThat(projected.getComponent()).isNull();
        assertThat(projected.getContentPage()).isEqualTo(link);
    }

    @Test void matchingEtagStillExecutesCurrentAuthorization(){
        var auth=actor();var navigation=navigation();var service=service(navigation);
        when(navigation.read()).thenReturn(snapshot(1));
        var first=service.loadRuntimeTree(auth,null);
        var second=service.loadRuntimeTree(auth,first.etag());
        assertThat(second.notModified()).isTrue();assertThat(second.cacheHit()).isFalse();
        verify(navigation,times(2)).read();
        when(navigation.read()).thenThrow(new AccessDeniedException("revoked"));
        assertThatThrownBy(()->service.loadRuntimeTree(auth,first.etag())).isInstanceOf(AccessDeniedException.class);
    }
    @Test void policyEpochInvalidatesEtagWithoutMenuVersionChange(){
        var auth=actor();var navigation=navigation();var service=service(navigation);
        when(navigation.read()).thenReturn(snapshot(1),snapshot(2));
        var first=service.loadRuntimeTree(auth,null);var second=service.loadRuntimeTree(auth,first.etag());
        assertThat(second.notModified()).isFalse();assertThat(second.etag()).isNotEqualTo(first.etag());
    }
    @Test void rejectsActorMismatchEvenWithMatchingRepresentation(){
        var auth=actor();var navigation=navigation();var service=service(navigation);
        when(navigation.read()).thenReturn(new PbacMenuNavigation.Snapshot(8L,null,1,Instant.now().plusSeconds(1),List.of()));
        assertThatThrownBy(()->service.loadRuntimeTree(auth,"*")).isInstanceOf(AccessDeniedException.class);
    }
}
