package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.infrastructure.scheduling.model.SchedulingChainRun;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskInstance;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingChainRunRepository;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingTaskInstanceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChainRunMonitorServiceTest {

    private SchedulingChainRunRepository chainRunRepository;
    private SchedulingTaskInstanceRepository taskInstanceRepository;
    private DependencyCheckerService dependencyCheckerService;
    private ChainRunMonitorService chainRunMonitorService;

    @BeforeEach
    void setUp() {
        chainRunRepository = mock(SchedulingChainRunRepository.class);
        taskInstanceRepository = mock(SchedulingTaskInstanceRepository.class);
        dependencyCheckerService = mock(DependencyCheckerService.class);
        chainRunMonitorService = new ChainRunMonitorService(
                chainRunRepository,
                taskInstanceRepository,
                dependencyCheckerService);
    }

    @Test
    void updateChainRunStatusShouldKeepRunRunningWhenOnlyPausedInstancesRemain() {
        SchedulingChainRun run = new SchedulingChainRun();
        run.setId(77L);
        run.setStatus("RUNNING");

        SchedulingTaskInstance pausedA = new SchedulingTaskInstance();
        pausedA.setStatus("PAUSED");
        SchedulingTaskInstance pausedB = new SchedulingTaskInstance();
        pausedB.setStatus("PAUSED");
        when(taskInstanceRepository.findByChainRunId(77L)).thenReturn(List.of(pausedA, pausedB));

        chainRunMonitorService.updateChainRunStatus(run);

        assertThat(run.getStatus()).isEqualTo("RUNNING");
        verify(chainRunRepository, never()).save(any(SchedulingChainRun.class));
    }

    @Test
    void updateChainRunStatusShouldSkipWhenRunAlreadyTerminal() {
        SchedulingChainRun run = new SchedulingChainRun();
        run.setId(77L);
        run.setStatus("CANCELLED");

        chainRunMonitorService.updateChainRunStatus(run);

        verify(taskInstanceRepository, never()).findByChainRunId(any());
        verify(chainRunRepository, never()).save(any());
    }

    @Test
    void updateChainRunStatusShouldReturnWhenNoInstancesExist() {
        SchedulingChainRun run = new SchedulingChainRun();
        run.setId(88L);
        run.setStatus("RUNNING");
        when(taskInstanceRepository.findByChainRunId(88L)).thenReturn(List.of());

        chainRunMonitorService.updateChainRunStatus(run);

        verify(chainRunRepository, never()).save(any());
    }

    @Test
    void updateChainRunStatusShouldCollapseUnreachablePendingNodeToSkippedAndFinishSuccess() {
        SchedulingChainRun run = new SchedulingChainRun();
        run.setId(99L);
        run.setStatus("RUNNING");

        SchedulingTaskInstance pending = new SchedulingTaskInstance();
        pending.setId(11L);
        pending.setStatus("PENDING");

        SchedulingTaskInstance skipped = new SchedulingTaskInstance();
        skipped.setId(11L);
        skipped.setStatus("SKIPPED");

        when(taskInstanceRepository.findByChainRunId(99L))
                .thenReturn(List.of(pending))
                .thenReturn(List.of(skipped));
        when(dependencyCheckerService.hasAnyUpstreamInTerminalFailOrSkipped(eq(pending), any())).thenReturn(true);

        chainRunMonitorService.updateChainRunStatus(run);

        assertThat(run.getStatus()).isEqualTo("SUCCESS");
        assertThat(run.getEndTime()).isNotNull();
        verify(taskInstanceRepository).save(pending);
        verify(chainRunRepository).save(run);
    }

    @Test
    void updateChainRunStatusShouldMarkRunFailedWhenAllInstancesFailed() {
        SchedulingChainRun run = new SchedulingChainRun();
        run.setId(100L);
        run.setStatus("RUNNING");

        SchedulingTaskInstance failed = new SchedulingTaskInstance();
        failed.setStatus("FAILED");
        when(taskInstanceRepository.findByChainRunId(100L)).thenReturn(List.of(failed));

        chainRunMonitorService.updateChainRunStatus(run);

        assertThat(run.getStatus()).isEqualTo("FAILED");
        assertThat(run.getEndTime()).isNotNull();
        verify(chainRunRepository).save(run);
    }

    @Test
    void updateChainRunStatusShouldMarkRunPartialFailedWhenSuccessAndFailureCoexist() {
        SchedulingChainRun run = new SchedulingChainRun();
        run.setId(101L);
        run.setStatus("RUNNING");

        SchedulingTaskInstance success = new SchedulingTaskInstance();
        success.setStatus("SUCCESS");
        SchedulingTaskInstance failed = new SchedulingTaskInstance();
        failed.setStatus("FAILED");
        when(taskInstanceRepository.findByChainRunId(101L)).thenReturn(List.of(success, failed));

        chainRunMonitorService.updateChainRunStatus(run);

        assertThat(run.getStatus()).isEqualTo("PARTIAL_FAILED");
        assertThat(run.getEndTime()).isNotNull();
    }

    @Test
    void updateChainRunStatusShouldMarkRunCancelledWhenAllInstancesCancelled() {
        SchedulingChainRun run = new SchedulingChainRun();
        run.setId(102L);
        run.setStatus("RUNNING");

        SchedulingTaskInstance cancelledA = new SchedulingTaskInstance();
        cancelledA.setStatus("CANCELLED");
        SchedulingTaskInstance cancelledB = new SchedulingTaskInstance();
        cancelledB.setStatus("CANCELLED");
        when(taskInstanceRepository.findByChainRunId(102L)).thenReturn(List.of(cancelledA, cancelledB));

        chainRunMonitorService.updateChainRunStatus(run);

        assertThat(run.getStatus()).isEqualTo("CANCELLED");
        assertThat(run.getEndTime()).isNotNull();
    }

    @Test
    void updateChainRunStatusShouldKeepRunRunningWhenPendingStillExists() {
        SchedulingChainRun run = new SchedulingChainRun();
        run.setId(103L);
        run.setStatus("RUNNING");

        SchedulingTaskInstance pending = new SchedulingTaskInstance();
        pending.setStatus("PENDING");
        when(taskInstanceRepository.findByChainRunId(103L)).thenReturn(List.of(pending));
        when(dependencyCheckerService.hasAnyUpstreamInTerminalFailOrSkipped(eq(pending), any())).thenReturn(false);

        chainRunMonitorService.updateChainRunStatus(run);

        assertThat(run.getStatus()).isEqualTo("RUNNING");
        verify(chainRunRepository, never()).save(any());
    }

    @Test
    void monitorChainRunsShouldProcessRunningPagesUntilExhausted() {
        SchedulingChainRun runA = new SchedulingChainRun();
        runA.setId(201L);
        runA.setStatus("RUNNING");
        SchedulingChainRun runB = new SchedulingChainRun();
        runB.setId(202L);
        runB.setStatus("RUNNING");
        when(chainRunRepository.findByStatus(eq("RUNNING"), any()))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(runA, runB)));
        when(taskInstanceRepository.findByChainRunId(201L)).thenReturn(List.of(successInstance()));
        when(taskInstanceRepository.findByChainRunId(202L)).thenReturn(List.of(successInstance()));

        chainRunMonitorService.monitorChainRuns();

        verify(taskInstanceRepository).findByChainRunId(201L);
        verify(taskInstanceRepository).findByChainRunId(202L);
        verify(chainRunRepository, times(2)).save(any(SchedulingChainRun.class));
    }

    private SchedulingTaskInstance successInstance() {
        SchedulingTaskInstance instance = new SchedulingTaskInstance();
        instance.setStatus("SUCCESS");
        return instance;
    }

    @Test
    void successfulManualRetryShouldFinishRunWithoutRewritingFailedHistory() {
        var run = new SchedulingChainRun(); run.setId(900L); run.setStatus("RUNNING");
        var failed = attempt(1L, "full", "FAILED");
        var successful = attempt(2L, "full", "SUCCESS");
        when(taskInstanceRepository.findByChainRunId(900L)).thenReturn(List.of(successful, failed));
        chainRunMonitorService.updateChainRunStatus(run);
        assertThat(run.getStatus()).isEqualTo("SUCCESS");
        assertThat(failed.getStatus()).isEqualTo("FAILED");
        verify(taskInstanceRepository, never()).save(any());
    }

    @Test
    void latestFailedAttemptMustNotBeHiddenByEarlierSuccess() {
        var run = new SchedulingChainRun(); run.setId(901L); run.setStatus("RUNNING");
        when(taskInstanceRepository.findByChainRunId(901L)).thenReturn(List.of(
                attempt(2L,"full","FAILED"), attempt(1L,"full","SUCCESS")));
        chainRunMonitorService.updateChainRunStatus(run);
        assertThat(run.getStatus()).isEqualTo("FAILED");
    }

    @Test
    void oldRunningAttemptMustBlockCompletionEvenWhenLatestSucceeded() {
        var run = new SchedulingChainRun(); run.setId(902L); run.setStatus("RUNNING");
        when(taskInstanceRepository.findByChainRunId(902L)).thenReturn(List.of(
                attempt(1L,"full","RUNNING"), attempt(2L,"full","SUCCESS")));
        chainRunMonitorService.updateChainRunStatus(run);
        assertThat(run.getStatus()).isEqualTo("RUNNING");
    }

    private SchedulingTaskInstance attempt(long id, String node, String status) {
        var instance = new SchedulingTaskInstance();
        instance.setId(id); instance.setNodeCode(node); instance.setStatus(status);
        return instance;
    }
}
