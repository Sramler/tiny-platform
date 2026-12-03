package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskInstance;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingTaskInstanceRepository;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class SchedulingNodeRoleTest {
    @Test
    void shutdownCannotReregisterOrClaimMoreTasks() {
        SchedulingTaskInstanceRepository instances = mock(SchedulingTaskInstanceRepository.class);
        TaskWorkerService worker = new TaskWorkerService(instances, null, null, null,
                null, null, null, null, null, null, null, null);
        WorkerRoutingService routing = mock(WorkerRoutingService.class);
        ReflectionTestUtils.setField(worker,"workerRoutingService",routing);
        worker.unregisterWorker();
        org.mockito.Mockito.clearInvocations(routing);
        worker.publishWorkerHeartbeat();
        worker.processPendingTasks();
        assertThat(worker.reserveTask(new SchedulingTaskInstance())).isFalse();
        verifyNoInteractions(instances,routing);
    }
    @Test
    void centerDoesNotRegisterClaimOrRecoverBusinessExecutions() {
        SchedulingTaskInstanceRepository instances = mock(SchedulingTaskInstanceRepository.class);
        TaskWorkerService worker = new TaskWorkerService(instances, null, null, null,
                null, null, null, null, null, null, null, null);
        ReflectionTestUtils.setField(worker, "workerEnabled", false);
        worker.publishWorkerHeartbeat();
        worker.processPendingTasks();
        worker.recoverZombieTasks();
        assertThat(worker.reserveTask(new SchedulingTaskInstance())).isFalse();
        verifyNoInteractions(instances);
    }

    @Test
    void workerOnlyRoleDoesNotScanSchedules() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        SchedulingService scheduling = mock(SchedulingService.class);
        TaskScheduleScanner scanner = new TaskScheduleScanner(jdbc, scheduling);
        ReflectionTestUtils.setField(scanner, "dispatcherEnabled", false);
        scanner.scan();
        verifyNoInteractions(jdbc, scheduling);
    }
}
