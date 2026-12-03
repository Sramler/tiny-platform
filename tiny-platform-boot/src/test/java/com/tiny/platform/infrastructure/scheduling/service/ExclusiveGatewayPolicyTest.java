package com.tiny.platform.infrastructure.scheduling.service;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static com.tiny.platform.infrastructure.scheduling.service.ExclusiveGatewayPolicy.*;

class ExclusiveGatewayPolicyTest {
    private List<Branch> approval() {
        return List.of(new Branch("payment-chain", 1, new Condition("SUCCESS", List.of("approved"), Operator.EQ, true)),
                new Branch("incident-chain", 2, new Condition("FAILED", List.of(), null, null)));
    }
    @Test void approvedRoutesToPaymentAndSkipsOtherBranches() {
        var result = decide("SUCCESS", Map.of("approved", true), approval(), "manual-review");
        assertThat(result.target()).isEqualTo("payment-chain");
        assertThat(result.skippedTargets()).containsExactlyInAnyOrder("incident-chain", "manual-review");
    }
    @Test void rejectionAndMissingOutputUseDefault() {
        assertThat(decide("SUCCESS", Map.of("approved", false), approval(), "manual-review").target()).isEqualTo("manual-review");
        assertThat(decide("SUCCESS", Map.of(), approval(), "manual-review").target()).isEqualTo("manual-review");
    }
    @Test void asyncAcceptanceAndRetryDoNotAdvance() {
        for (String status : List.of("RUNNING", "ACCEPTED", "PENDING", "RESERVED", "PAUSED", "UNKNOWN", "CANCELLED"))
            assertThat(decide(status, Map.of("approved", true), approval(), "manual-review").state()).isEqualTo(State.WAITING);
        assertThat(decide("FAILED", Map.of(), approval(), "manual-review").target()).isEqualTo("incident-chain");
    }
    @Test void branchPrioritiesAndNumericComparisonAreDeterministic() {
        var branches = List.of(new Branch("large", 2, new Condition("SUCCESS", List.of("amount"), Operator.GE, 100)),
                new Branch("priority", 1, new Condition("SUCCESS", List.of("amount"), Operator.GT, 10)));
        assertThat(decide("SUCCESS", Map.of("amount", 100.0), branches, "default").target()).isEqualTo("priority");
        assertThat(decide("SUCCESS", Map.of("amount", "100"), branches, "default").target()).isEqualTo("default");
    }
    @Test void invalidDefinitionsFailClosed() {
        assertThatThrownBy(() -> decide("SUCCESS", Map.of(), approval(), "payment-chain")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Condition("SUCCESS", List.of("getClass()"), Operator.EQ, "x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> decide("SUCCESS", Map.of(), approval(), null)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void mergeWaitsForRunningSelectedBranchAndIgnoresSkippedBranchOnlyAfterSettlement() {
        assertThat(join(List.of("RUNNING", "SKIPPED"))).isEqualTo(Join.WAITING);
        assertThat(join(List.of("SUCCESS", "SKIPPED"))).isEqualTo(Join.READY);
        assertThat(join(List.of("SKIPPED", "SKIPPED"))).isEqualTo(Join.SKIPPED);
        assertThat(join(List.of("FAILED", "SKIPPED"))).isEqualTo(Join.BLOCKED);
    }
}
