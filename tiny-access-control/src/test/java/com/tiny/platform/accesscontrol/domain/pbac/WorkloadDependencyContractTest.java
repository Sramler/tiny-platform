package com.tiny.platform.accesscontrol.domain.pbac;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WorkloadDependencyContractTest {
    private final ExecutionContract contract = new ExecutionContract(
        "order", Set.of("order.prepare", "order.submit"), new AttributeSchema(Map.of()));

    private ExecutionContract.WorkloadDependency worker(String point, String label) {
        return new ExecutionContract.WorkloadDependency(point, "order-worker", label, ExecutionContract.WorkloadPhase.SUBMIT);
    }

    @Test void dependencySurvivesEntryReviewWithoutBecomingAHumanPermission() {
        var worker = worker("order.submit", "订单处理服务");
        var reviewed = contract.withWorkloadDependency(worker)
            .withPrimaryChecks("order.prepare")
            .withEntryChecks("order.submit", List.of(Set.of("order.submit")))
            .withConditionalChecks("order.submit", "express", "Express order", List.of(Set.of("order.submit")));

        assertEquals(List.of(worker), reviewed.workloadDependencies());
        assertEquals(List.of(Set.of("order.submit")), reviewed.entryChecks().get("order.submit"));
        assertEquals(List.of(), contract.workloadDependencies());
        assertThrows(UnsupportedOperationException.class, () -> reviewed.workloadDependencies().clear());
    }

    @Test void moduleCannotDeclareAnotherEntryOrConflictingLabelsForTheSameDependency() {
        assertThrows(IllegalArgumentException.class, () -> contract.withWorkloadDependency(worker("other.submit", "其他服务")));
        var reviewed = contract.withWorkloadDependency(worker("order.submit", "订单服务"));
        assertThrows(IllegalArgumentException.class, () -> reviewed.withWorkloadDependency(worker("order.submit", "另一名称")));
    }

    @Test void workloadCodeMustBeUsableForBothSourceRegistrationAndDelegation() {
        for (var invalid : List.of("1-worker", "order--worker", "order-", "a".repeat(65))) {
            assertThrows(IllegalArgumentException.class, () -> new ExecutionContract.WorkloadDependency(
                "order.submit", invalid, "订单服务", ExecutionContract.WorkloadPhase.SUBMIT), invalid);
        }
    }
}
