package com.tiny.platform.infrastructure.auth.user.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NativeIdentityAuthorizationProofTest {
    private PolicyModel.Grant source(String id, long start) {
        return new PolicyModel.Grant(id, id, "11", new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),
                "test:profile:update","account",new PolicyModel.Constant(true),Instant.ofEpochSecond(start),Instant.ofEpochSecond(start+100));
    }
    @Test void baselineRevisionAndPublishedEpochChangeIdempotentPayloadEvidence() {
        var first=source("baseline:1:original-digest",1);
        var changed=source("baseline:2:changed-digest",1);
        assertNotEquals(JdbcNativeIdentityProfiles.authorizationProof(List.of(first),1),JdbcNativeIdentityProfiles.authorizationProof(List.of(changed),1));
        assertNotEquals(JdbcNativeIdentityProfiles.authorizationProof(List.of(first),1),JdbcNativeIdentityProfiles.authorizationProof(List.of(first),2));
    }
    @Test void evaluationTimeAndGrantOrderingDoNotChangeOriginalEvidence() {
        var first=source("baseline:1:a",1);var second=source("baseline:1:b",1);
        assertEquals(JdbcNativeIdentityProfiles.authorizationProof(List.of(first,second),1),JdbcNativeIdentityProfiles.authorizationProof(List.of(second,source("baseline:1:a",2)),1));
    }
}
