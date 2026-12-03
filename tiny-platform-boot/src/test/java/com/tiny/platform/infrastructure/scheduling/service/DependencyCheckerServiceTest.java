package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.infrastructure.scheduling.model.SchedulingChainEdge;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskInstance;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingChainEdgeRepository;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingTaskInstanceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DependencyCheckerServiceTest {

    private SchedulingTaskInstanceRepository taskInstanceRepository;
    private SchedulingChainEdgeRepository chainEdgeRepository;
    private DependencyCheckerService dependencyCheckerService;

    @BeforeEach
    void setUp() {
        taskInstanceRepository = mock(SchedulingTaskInstanceRepository.class);
        chainEdgeRepository = mock(SchedulingChainEdgeRepository.class);
        dependencyCheckerService = new DependencyCheckerService(taskInstanceRepository, chainEdgeRepository);
    }

    @Test
    void standaloneTaskHasNoDependenciesButIncompleteChainStillWaits() {
        SchedulingTaskInstance instance = new SchedulingTaskInstance();
        instance.setTaskId(1L);
        assertThat(dependencyCheckerService.checkDependencies(instance)).isTrue();
        instance.setChainRunId(10L);
        assertThat(dependencyCheckerService.checkDependencies(instance)).isFalse();
        org.mockito.Mockito.verifyNoInteractions(chainEdgeRepository, taskInstanceRepository);
    }

    @Test
    void checkDependenciesShouldWaitForAllParallelUpstreamsBeforeMerge() {
        SchedulingTaskInstance mergeInstance = new SchedulingTaskInstance();
        mergeInstance.setId(99L);
        mergeInstance.setChainRunId(77L);
        mergeInstance.setChainVersionId(3L);
        mergeInstance.setNodeCode("merge-report");

        SchedulingChainEdge edgeA = new SchedulingChainEdge();
        edgeA.setChainVersionId(3L);
        edgeA.setFromNodeCode("count-orders");
        edgeA.setToNodeCode("merge-report");
        SchedulingChainEdge edgeB = new SchedulingChainEdge();
        edgeB.setChainVersionId(3L);
        edgeB.setFromNodeCode("count-users");
        edgeB.setToNodeCode("merge-report");
        when(chainEdgeRepository.findByChainVersionIdAndToNodeCode(3L, "merge-report"))
                .thenReturn(List.of(edgeA, edgeB));
        when(taskInstanceRepository.countDistinctNodeCodesByChainRunIdAndNodeCodeInAndStatus(
                77L, List.of("count-orders", "count-users"), "SUCCESS"))
                .thenReturn(1L);

        boolean ready = dependencyCheckerService.checkDependencies(mergeInstance);

        assertThat(ready).isFalse();
    }

    @Test
    void checkDependenciesShouldAllowSerialSuccessorWhenSingleUpstreamSucceeds() {
        SchedulingTaskInstance childInstance = new SchedulingTaskInstance();
        childInstance.setId(100L);
        childInstance.setChainRunId(88L);
        childInstance.setChainVersionId(4L);
        childInstance.setNodeCode("stage-2");

        SchedulingChainEdge edge = new SchedulingChainEdge();
        edge.setChainVersionId(4L);
        edge.setFromNodeCode("stage-1");
        edge.setToNodeCode("stage-2");
        when(chainEdgeRepository.findByChainVersionIdAndToNodeCode(4L, "stage-2"))
                .thenReturn(List.of(edge));
        when(taskInstanceRepository.countDistinctNodeCodesByChainRunIdAndNodeCodeInAndStatus(
                88L, List.of("stage-1"), "SUCCESS"))
                .thenReturn(1L);

        boolean ready = dependencyCheckerService.checkDependencies(childInstance);

        assertThat(ready).isTrue();
    }

    @Test
    void hasAnyUpstreamInTerminalFailOrSkippedShouldIgnoreOlderFailedAttemptWhenLatestRetryPending() {
        SchedulingTaskInstance mergeInstance = new SchedulingTaskInstance();
        mergeInstance.setChainVersionId(5L);
        mergeInstance.setNodeCode("merge");

        SchedulingChainEdge edge = new SchedulingChainEdge();
        edge.setChainVersionId(5L);
        edge.setFromNodeCode("count-orders");
        edge.setToNodeCode("merge");
        when(chainEdgeRepository.findByChainVersionIdAndToNodeCode(5L, "merge"))
                .thenReturn(List.of(edge));

        SchedulingTaskInstance olderFailed = new SchedulingTaskInstance();
        olderFailed.setId(10L);
        olderFailed.setNodeCode("count-orders");
        olderFailed.setStatus("FAILED");

        SchedulingTaskInstance latestRetryPending = new SchedulingTaskInstance();
        latestRetryPending.setId(11L);
        latestRetryPending.setNodeCode("count-orders");
        latestRetryPending.setStatus("PENDING");

        boolean unreachable = dependencyCheckerService.hasAnyUpstreamInTerminalFailOrSkipped(
                mergeInstance,
                List.of(olderFailed, latestRetryPending));

        assertThat(unreachable).isFalse();
    }
}
