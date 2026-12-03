package com.tiny.platform.accesscontrol.adapter.web.pbac;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;
class NativeIdentityDeletionHttpTest {
    @Test void globalDeleteHasOnlyCanonicalPlatformPostBinding(){
        var binding=com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("NativeIdentity").resolveBinding(new MockHttpServletRequest("POST","/platform/identities/9/deletion")).orElseThrow();
        assertEquals(TinyAuthorizationManager.Scope.PLATFORM,binding.scope());
        assertEquals("identity.global.delete",binding.invocation().executionPoint());
        for(String path:java.util.List.of("/platform/identities/0/deletion","/platform/identities/09/deletion","/sys/users/9/deletion","/platform/identities/9/deletion/"))assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("NativeIdentity").resolveBinding(new MockHttpServletRequest("POST",path)).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("NativeIdentity").resolveBinding(new MockHttpServletRequest("GET","/platform/identities/9/deletion")).isEmpty());
    }
}
