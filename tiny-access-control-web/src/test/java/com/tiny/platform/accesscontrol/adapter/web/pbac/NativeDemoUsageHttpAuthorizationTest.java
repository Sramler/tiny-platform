package com.tiny.platform.accesscontrol.adapter.web.pbac;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.time.*;import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import static org.junit.jupiter.api.Assertions.*;
/** HTTP authentication and scope checks only, independent of persisted source/final business authority. */
class NativeDemoUsageHttpAuthorizationTest {
 final Instant now=Instant.parse("2026-10-08T00:00:00Z");final Clock clock=Clock.fixed(now,ZoneOffset.UTC);
 @AfterEach void clear(){VerifiedCredentialContext.clear();SecurityContextHolder.clearContext();TenantContext.clear();}
 void original(Long tenant,VerifiedCredentialContext.Kind kind,Instant until){VerifiedCredentialContext.clear();String scope=tenant==null?"PLATFORM":"TENANT";var proof=new CredentialRealmProof(7,31,1,new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL,null),"FACTOR_PASSWORD",now,new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,scope,tenant,tenant,"1",Instant.EPOCH));VerifiedCredentialContext.bind(new VerifiedCredentialContext.Snapshot(7,tenant,scope,tenant,"a".repeat(64),Instant.EPOCH,now.plusSeconds(300),until,List.of(proof),kind));TenantContext.setActiveTenantId(tenant);TenantContext.setActiveScopeType(scope);TenantContext.setActiveScopeId(tenant);SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(new SecurityUser(7L,tenant,"owned","",List.of(),true,true,true,true),null,List.of()));}
 boolean admit(String method,String path){return ((org.springframework.security.authorization.AuthorizationDecision)com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.fromRoutes(HttpResourceBindingFixture.binding("NativeDemoUsage").routes(),clock).authorize(()->SecurityContextHolder.getContext().getAuthentication(),new RequestAuthorizationContext(new MockHttpServletRequest(method,path)))).isGranted();}
 @Test void nativeRoutesResolveOnlyExactMethodsAndTypedIdsInBothScopes(){for(Long tenant:new Long[]{11L,null}){original(tenant,VerifiedCredentialContext.Kind.REQUEST,now.plusSeconds(30));for(String verb:List.of("create","update","delete","clear","generate")){assertTrue(admit("POST","/demo/export-usage/prepare/"+verb));assertTrue(admit("POST","/demo/export-usage/commit/"+verb));assertFalse(admit("GET","/demo/export-usage/commit/"+verb));}for(String path:List.of("/demo/export-usage","/demo/export-usage/7","/demo/export-usage/generate/12345678-1234-1234-1234-123456789abc"))assertTrue(admit("GET",path));for(String path:List.of("/demo/export-usage/0","/demo/export-usage/07","/demo/export-usage/generate/7","/demo/export-usage/commit/list","/demo/export-usage/create"))assertFalse(admit("POST",path));assertFalse(admit("GET","/demo/export-usage/generate/7"));}}
 @Test void missingOriginalSnapshotNeverAdmitsCachedAuthenticatedActor(){original(11L,VerifiedCredentialContext.Kind.REQUEST,now.plusSeconds(30));VerifiedCredentialContext.clear();assertFalse(admit("POST","/demo/export-usage/commit/create"));}
 @Test void authenticatedOtherActorCannotBorrowOriginalProof(){original(11L,VerifiedCredentialContext.Kind.REQUEST,now.plusSeconds(30));SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(new SecurityUser(8L,11L,"other","",List.of(),true,true,true,true),null,List.of()));assertFalse(admit("POST","/demo/export-usage/commit/create"));}
 @Test void exactScopeMismatchAndOriginalIdleDeadlineReject(){original(11L,VerifiedCredentialContext.Kind.REQUEST,now.plusSeconds(30));TenantContext.setActiveScopeId(12L);assertFalse(admit("POST","/demo/export-usage/commit/create"));original(11L,VerifiedCredentialContext.Kind.REQUEST,now);assertFalse(admit("POST","/demo/export-usage/commit/create"));}
 @Test void delegatedWorkerCannotReusePublicRequestAdmission(){original(11L,VerifiedCredentialContext.Kind.DELEGATION,now.plusSeconds(30));assertFalse(admit("POST","/demo/export-usage/commit/create"));}
 @Test void missingAuthenticationCannotPassAndClockIsMandatory(){original(11L,VerifiedCredentialContext.Kind.REQUEST,now.plusSeconds(30));SecurityContextHolder.clearContext();assertFalse(admit("POST","/demo/export-usage/commit/create"));assertThrows(NullPointerException.class,()->com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.standard(null));}
@Test void allNativeEntriesRejectBorrowedProofAndCrossScope() {
  for (String path : List.of("/export/prepare/sync", "/demo/export-usage/commit/create", "/sys/users/current/avatar/prepare", "/self/identity/totp/enrollments")) {
    original(11L, VerifiedCredentialContext.Kind.REQUEST, now.plusSeconds(30));
    var request = new RequestAuthorizationContext(new MockHttpServletRequest("POST", path));
    var catalog = com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.standard(clock);
    assertTrue(catalog.authorize(() -> SecurityContextHolder.getContext().getAuthentication(), request).isGranted(), path);
    TenantContext.setActiveScopeId(12L);
    assertFalse(catalog.authorize(() -> SecurityContextHolder.getContext().getAuthentication(), request).isGranted(), path);
    original(11L, VerifiedCredentialContext.Kind.DELEGATION, now.plusSeconds(30));
    assertFalse(catalog.authorize(() -> SecurityContextHolder.getContext().getAuthentication(), request).isGranted(), path);
  }
}
@Test void nativeDeadlineBoundaryIsPreservedAndCannotGrantFinalBusinessPermission() {
  original(11L, VerifiedCredentialContext.Kind.REQUEST, now);
  var catalog = com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.standard(clock);
  for (String path : List.of("/export/prepare/sync", "/demo/export-usage/commit/create")) {
    assertFalse(catalog.authorize(() -> SecurityContextHolder.getContext().getAuthentication(),
      new RequestAuthorizationContext(new MockHttpServletRequest("POST", path))).isGranted());
  }
  // Identity/avatar bind the original proof here; their existing final PEP owns deadline checks.
  for (String path : List.of("/sys/users/current/avatar/prepare", "/self/identity/totp/enrollments")) {
    assertTrue(catalog.authorize(() -> SecurityContextHolder.getContext().getAuthentication(),
      new RequestAuthorizationContext(new MockHttpServletRequest("POST", path))).isGranted());
  }
  assertFalse(catalog.authorize(() -> SecurityContextHolder.getContext().getAuthentication(),
    new RequestAuthorizationContext(new MockHttpServletRequest("POST", "/platform/identities"))).isGranted());
}
 @Test void resultReadsRetainNativeRequestAndExactScopeAdmissionWithoutAllowingWriteReplay(){
  String command="12345678-1234-1234-1234-123456789abc";
  for(Long tenant:new Long[]{11L,null}){
   original(tenant,VerifiedCredentialContext.Kind.REQUEST,now.plusSeconds(30));
   for(String verb:List.of("create","update")){String path="/demo/export-usage/commands/"+verb+"/"+command+"/result";assertTrue(admit("GET",path));assertFalse(admit("POST",path));}
   assertFalse(admit("GET","/demo/export-usage/commands/delete/"+command+"/result"));assertFalse(admit("GET","/demo/export-usage/commands/create/not-a-command/result"));
  }
  String path="/demo/export-usage/commands/create/"+command+"/result";
  original(11L,VerifiedCredentialContext.Kind.REQUEST,now.plusSeconds(30));TenantContext.setActiveScopeId(12L);assertFalse(admit("GET",path));
  original(11L,VerifiedCredentialContext.Kind.DELEGATION,now.plusSeconds(30));assertFalse(admit("GET",path));
  original(11L,VerifiedCredentialContext.Kind.REQUEST,now);assertFalse(admit("GET",path));
 }

}
