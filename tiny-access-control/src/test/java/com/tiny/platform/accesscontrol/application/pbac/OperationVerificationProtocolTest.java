package com.tiny.platform.accesscontrol.application.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OperationVerificationProtocolTest {
    private OperationVerification.Configuration configuration(String action, String point) {
        var registry = new OperationRegistry(List.of(new OperationRegistry.Operation(action, "actual-object",
                Set.of(point), new AttributeSchema(Map.of()))), "reviewed-configuration");
        return OperationVerification.Configuration.of(OperationVerification.Requirement.absent(action), registry);
    }

    @Test void renamedCustomerPermissionsRetainReadOnlyCredentialAndAccountProtocolHints() {
        var deletion = configuration("customer:account:remove", "identity.global.delete");
        assertFalse(deletion.required());
        assertTrue(deletion.methods().isEmpty());
        assertEquals(0, deletion.maxAgeSeconds());
        assertEquals(1, deletion.mandatoryChecks().size());
        assertEquals(1, configuration("customer:account:reset", "identity.global.password.reset").mandatoryChecks().size());
        assertEquals(1, configuration("customer:credential:change", "identity.platform.self.password.change").mandatoryChecks().size());
        assertEquals(2, configuration("customer:factor:activate", "identity.self.totp.activate").mandatoryChecks().size());
    }

    @Test void totpLifecycleProtocolDoesNotImposeUnconfiguredRecency() {
        for (String prefix : List.of("identity.self.totp.", "identity.platform.self.totp.")) {
            for (String verb : List.of("setup", "activate", "revoke")) {
                var config = configuration("customer:factor:" + verb, prefix + verb);
                assertFalse(config.required()); assertEquals(0, config.maxAgeSeconds());
                assertTrue(config.methods().isEmpty());
                assertFalse(String.join("", config.mandatoryChecks()).contains("近期"));
                assertTrue(String.join("", config.mandatoryChecks()).contains("材料归属及世代"));
            }
        }
    }

    @Test void permissionSpellingDoesNotInventAnUnrelatedExecutionProtocol() {
        assertTrue(configuration("platform:identity:delete", "ordinary.object.read").mandatoryChecks().isEmpty());
    }
}
