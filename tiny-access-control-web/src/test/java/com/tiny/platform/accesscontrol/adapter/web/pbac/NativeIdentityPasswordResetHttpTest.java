package com.tiny.platform.accesscontrol.adapter.web.pbac;
import java.util.Set;
import com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;
class NativeIdentityPasswordResetHttpTest {
    @Test void resetAndPreflightUseIndependentPlatformBindingsAndRejectAmbiguousIds(){
        for(String method:java.util.List.of("GET","POST")){
            var binding=com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("NativeIdentity").resolveBinding(new MockHttpServletRequest(method,"/platform/identities/9/password-reset")).orElseThrow();
            assertEquals(TinyAuthorizationManager.Scope.PLATFORM,binding.scope());
            assertEquals("9",binding.invocation().resourceId());
            assertEquals(method.equals("GET")?"identity.global.password.read":"identity.global.password.reset",binding.invocation().executionPoint());
        }
        for(String path:java.util.List.of("/platform/identities/0/password-reset","/platform/identities/09/password-reset","/platform/identities/-1/password-reset","/platform/identities/9/password-reset/","/sys/users/9/password-reset"))assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("NativeIdentity").resolveBinding(new MockHttpServletRequest("POST",path)).isEmpty());
        assertNotEquals(((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.global.password.reset")).action()),((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.platform.self.password.change")).action()));
        assertTrue(ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-identity"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations().stream().anyMatch(op->op.action().equals(((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.global.password.reset")).action()))&&op.executionPoints().contains("identity.global.password.reset")));
    }
}
