package com.tiny.platform.core.oauth.security;
import com.tiny.platform.core.oauth.config.DefaultSecurityConfig;
import org.junit.jupiter.api.Test;import org.springframework.mock.web.MockHttpServletRequest;import static org.junit.jupiter.api.Assertions.*;
class DefaultSecurityAuthenticationProtocolTest {
 static boolean publicProtocol(MockHttpServletRequest r){return DefaultSecurityConfig.classifyAuthenticationProtocol(r).filter(k->k.startsWith("PUBLIC_")).isPresent();}
 static boolean authenticatedProtocol(MockHttpServletRequest r){return DefaultSecurityConfig.classifyAuthenticationProtocol(r).filter(k->k.startsWith("AUTHENTICATED_")).isPresent();}
 static MockHttpServletRequest request(String method,String path){var r=new MockHttpServletRequest(method,path);r.setServletPath(path);return r;}
 @Test void publicProtocolNeverPermitsAnAuthenticationWriteByWrongMethod(){assertTrue(publicProtocol(request("GET","/csrf")));assertFalse(publicProtocol(request("POST","/csrf")));assertFalse(publicProtocol(request("POST","/assets/owned.js")));}
 @Test void knownAuthenticationHandlersHaveExactMethodAndFinitePathEnvelope(){assertTrue(authenticatedProtocol(request("GET","/sys/users/current")));assertTrue(authenticatedProtocol(request("POST","/sys/users/current/active-scope")));assertFalse(authenticatedProtocol(request("POST","/sys/users/current")));assertFalse(authenticatedProtocol(request("GET","/sys/users/current/active-scope")));assertTrue(authenticatedProtocol(request("DELETE","/self/security/sessions/owned-session")));assertFalse(authenticatedProtocol(request("DELETE","/self/security/sessions/owned-session/extra")));}
 @Test void retiredAliasesAndUnregisteredBusinessNeverBecomeAuthenticationProtocols(){for(String path:java.util.List.of("/self/security/totp/pre-bind","/self/security/totp/skip","/self/security/skip-mfa-remind","/scheduling/executors","/owned-unregistered-business"))assertTrue(DefaultSecurityConfig.classifyAuthenticationProtocol(request("GET",path)).isEmpty());}
}
