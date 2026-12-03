package com.tiny.platform.core.oauth.config;
import com.tiny.platform.core.oauth.service.AuthenticationAuditService;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.*;
import org.springframework.security.authentication.BadCredentialsException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Failed HTTP authentication never writes shared account state or trusts caller-supplied actor identity. */
class CustomLoginFailureHandlerTest {
 @Test void auditIsMandatory(){assertThrows(NullPointerException.class,()->new CustomLoginFailureHandler(null));}
 @Test void attemptedNameNeverBecomesTrustedActorOrProvider()throws Exception{var audit=mock(AuthenticationAuditService.class);var req=request("actor","/");req.setParameter("userId","7");req.setParameter("authenticationProvider","TRUSTED");req.setParameter("authenticationType","BYPASS");var response=fail(new CustomLoginFailureHandler(audit),req);verify(audit).recordLoginFailure("actor",null,"LOCAL","PASSWORD",req);assertEquals("/login?error=true",response.getRedirectedUrl());}
 @Test void exceptionDoesNotDiscloseMaterialOrAccountExistence()throws Exception{var req=request("actor","/");var response=new MockHttpServletResponse();new CustomLoginFailureHandler(mock(AuthenticationAuditService.class)).onAuthenticationFailure(req,response,new BadCredentialsException("material=hunter2; actor exists"));assertEquals("/login?error=true",response.getRedirectedUrl());assertFalse(response.getContentAsString().contains("hunter2"));}
 @Test void auditUnavailableStillDeniesWithoutFallbackIdentityMutation()throws Exception{var audit=mock(AuthenticationAuditService.class);doThrow(new IllegalStateException("private failure")).when(audit).recordLoginFailure(any(),isNull(),any(),any(),any());assertEquals("/login?error=true",fail(new CustomLoginFailureHandler(audit),request("actor","/")).getRedirectedUrl());verify(audit,times(1)).recordLoginFailure(any(),isNull(),any(),any(),any());}
 @Test void externalAndProtocolRelativeRedirectsStayAtLogin()throws Exception{var handler=new CustomLoginFailureHandler(mock(AuthenticationAuditService.class));for(String destination:List.of("https://external.invalid","//external.invalid"))assertEquals("/login?error=true",fail(handler,request("actor",destination)).getRedirectedUrl());}
 @Test void emptyNameDoesNotInventAuditIdentity()throws Exception{var audit=mock(AuthenticationAuditService.class);assertEquals("/login?error=true",fail(new CustomLoginFailureHandler(audit),request(" ","/")).getRedirectedUrl());verifyNoInteractions(audit);}
 @Test void attemptedAccountNameHasBoundedAuditLength()throws Exception{var audit=mock(AuthenticationAuditService.class);var req=request("a".repeat(1000),"/");fail(new CustomLoginFailureHandler(audit),req);verify(audit).recordLoginFailure("a".repeat(128),null,"LOCAL","PASSWORD",req);}
 @Test void simultaneousFailuresKeepTheirOwnInternalRedirect()throws Exception{var handler=new CustomLoginFailureHandler(mock(AuthenticationAuditService.class));try(var pool=Executors.newFixedThreadPool(8)){var work=new ArrayList<Callable<Void>>();for(int i=0;i<64;i++){int n=i;work.add(()->{String url=fail(handler,request("actor","/app/"+n)).getRedirectedUrl();assertEquals("/login?error=true&redirect=%2Fapp%2F"+n,url);return null;});}for(var future:pool.invokeAll(work))future.get();}}
 private static MockHttpServletRequest request(String username,String redirect){var request=new MockHttpServletRequest();request.setParameter("username",username);request.setParameter("redirect",redirect);return request;}
 private static MockHttpServletResponse fail(CustomLoginFailureHandler handler,MockHttpServletRequest request)throws Exception{var response=new MockHttpServletResponse();handler.onAuthenticationFailure(request,response,new BadCredentialsException("private"));return response;}
}
