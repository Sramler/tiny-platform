package com.tiny.platform.infrastructure.export.demo;

import com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract;
import com.tiny.platform.accesscontrol.domain.pbac.OperationContracts;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NativeDemoWorkloadDependencyTest {
    @Test void onlyTheCommitEntryUsesThePrincipalCapturedForGeneration() {
        for (String scope : List.of("platform", "tenant")) {
            String prefix = "demo.usage.native." + scope + ".";
            String commit = prefix + "generate.commit";
            var expected = new ExecutionContract.WorkloadDependency(commit, NativeDemoGenerationResolver.WORKLOAD,
                "测试数据生成服务", ExecutionContract.WorkloadPhase.SUBMIT);
            assertEquals(List.of(expected), OperationContracts.workloadDependencies(commit));
            assertEquals(List.of(Set.of(commit, prefix + "create")),
                OperationContracts.requireExecutionPoint(commit).entryChecks().get(commit));
            for (String entry : List.of("generate", "generate.prepare", "generate.status", "create.commit", "list"))
                assertTrue(OperationContracts.workloadDependencies(prefix + entry).isEmpty(), entry);
        }
        assertTrue(OperationContracts.workloadDependencies("unknown.submit").isEmpty());
    }
}
