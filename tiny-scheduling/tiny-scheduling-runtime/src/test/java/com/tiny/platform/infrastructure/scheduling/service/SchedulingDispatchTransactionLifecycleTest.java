package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.infrastructure.scheduling.delegation.SchedulingAuthorizationFailure;
import com.tiny.platform.infrastructure.scheduling.delegation.SchedulingInstanceAuthorization;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskHistory;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskInstance;
import io.micrometer.tracing.Link;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingTaskInstanceRepository;
import java.sql.Connection;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Real Spring commit/suspend/rollback/resume/cleanup lifecycle over mock JDBC connections.
 * The repository and diagnostic SQL are in-memory test doubles: no database, business DML,
 * scheduler thread, handler or authorization grant is created by this component test.
 */
class SchedulingDispatchTransactionLifecycleTest {
    @AfterEach void noLeakedTransactionContext() {
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        assertFalse(TransactionSynchronizationManager.isSynchronizationActive());
        assertTrue(TransactionSynchronizationManager.getResourceMap().isEmpty());
    }

    @Test void afterCommitRestoresCommittedOuterContextAfterRequiresNewReservationRollback() throws Exception {
        var f = new Fixture();
        var observed = new AtomicReference<IllegalStateException>();
        f.outer.executeWithoutResult(status -> {
            assertTrue(status.isNewTransaction());
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() {
                    assertEquals(List.of("connection-1.commit"), f.events);
                    assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
                    observed.set(assertThrows(IllegalStateException.class,
                            () -> f.worker.dispatchReadyInstance(871L)));
                    assertTrue(TransactionSynchronizationManager.hasResource(f.source));
                }
            });
        });
        assertEquals("Dispatch diagnostics must follow business rollback", observed.get().getMessage());
        assertEquals(List.of(true), f.outerContextAfterReservationFailure);
        assertEquals(List.of("connection-1.commit", "reservation.denied", "connection-2.rollback"), f.events);
        verify(f.sql, never()).update(anyString(), any(Object[].class));
        f.assertBusinessUntouched();
    }

    @Test void productionAfterCommitHookBlocksImmediatelyAndRestoresTheCommittedOuterContext() throws Exception {
        var f = new Fixture();
        f.outer.executeWithoutResult(status -> {
            f.registerProductionDispatchHook();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() {
                    assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
                    assertTrue(TransactionSynchronizationManager.hasResource(f.source));
                    assertEquals("BLOCKED", f.row.get("dispatch_state"));
                }
            });
        });
        assertEquals("BLOCKED", f.row.get("dispatch_state"));
        assertEquals("ORIGINAL_POLICY_REJECTED", f.row.get("dispatch_reason"));
        assertEquals(List.of(false), f.outerContextAfterReservationFailure);
        assertEquals(List.of("connection-1.commit", "reservation.denied", "connection-2.rollback",
                "diagnostic.BLOCKED", "connection-3.commit"), f.events);
        verify(f.sql).update(contains("dispatch_revision=dispatch_revision+1"), any(Object[].class));
        // The fallback scanner must not reserve or diagnose the now-blocked attempt again.
        f.worker.processPendingTasks();
        verify(f.self).reserveTask(f.instance);
        verify(f.sql, times(1)).update(anyString(), any(Object[].class));
        f.assertBusinessUntouched();
    }

    @Test void anImmediateDispatchWithoutAnOuterTransactionRecordsTheRejectionAfterRollback() throws Exception {
        var f = new Fixture();
        // The production helper uses its immediate branch when no synchronization is active.
        f.registerProductionDispatchHook();
        assertEquals(List.of(false), f.outerContextAfterReservationFailure);
        assertEquals(List.of("reservation.denied", "connection-1.rollback", "diagnostic.BLOCKED", "connection-2.commit"), f.events);
        assertEquals("BLOCKED", f.row.get("dispatch_state"));
        verify(f.sql).update(anyString(), any(Object[].class));
        f.assertBusinessUntouched();
    }

    @Test void rollingBackTheSubmissionNeverRunsItsAfterCommitDispatchOrDiagnostic() throws Exception {
        var f = new Fixture();
        f.outer.executeWithoutResult(status -> {
            f.registerProductionDispatchHook();
            f.registerProductionChainWakeHook();
            status.setRollbackOnly();
        });
        assertEquals(List.of("connection-1.rollback"), f.events);
        verifyNoInteractions(f.self, f.authorization, f.sql, f.instances);
        f.assertBusinessUntouched();
    }

    @Test void downstreamChainWakeAlsoBlocksInItsOwnTransactionImmediatelyAfterCommit() throws Exception {
        var f = new Fixture();
        f.outer.executeWithoutResult(status -> f.registerProductionChainWakeHook());
        assertEquals(List.of(false), f.outerContextAfterReservationFailure);
        assertEquals(List.of("connection-1.commit", "reservation.denied", "connection-2.rollback",
                "diagnostic.BLOCKED", "connection-3.commit"), f.events);
        assertEquals("BLOCKED", f.row.get("dispatch_state"));
        verify(f.instances).findByChainRunId(77L);
        f.assertBusinessUntouched();
    }

    @Test void anUncommittedCallerCannotSuspendItsTransactionToPersistADiagnostic() throws Exception {
        var f = new Fixture();
        f.outer.executeWithoutResult(status -> {
            var original = f.diagnostics.observe(f.instance).orElseThrow();
            assertThrows(IllegalStateException.class, () -> f.diagnostics.failed(original, f.denied));
            verify(f.sql, never()).update(anyString(), any(Object[].class));
            status.setRollbackOnly();
        });
        assertEquals(List.of("connection-1.rollback"), f.events);
        f.assertBusinessUntouched();
    }

    @Test void diagnosticFailureRollsBackOnlyItsOwnTransactionAndLeavesTheCommittedAttemptForRecovery() throws Exception {
        var f = new Fixture();
        f.diagnosticFailure = new org.springframework.dao.TransientDataAccessResourceException("diagnostic database unavailable");
        f.outer.executeWithoutResult(status -> f.registerProductionDispatchHook());
        assertEquals(List.of("connection-1.commit", "reservation.denied", "connection-2.rollback",
                "diagnostic.failed", "connection-3.rollback"), f.events);
        assertEquals("READY", f.row.get("dispatch_state"));
        f.diagnosticFailure = null;
        f.worker.processPendingTasks();
        assertEquals("BLOCKED", f.row.get("dispatch_state"));
        assertEquals(List.of(false, false), f.outerContextAfterReservationFailure);
        assertEquals(List.of("connection-1.commit", "reservation.denied", "connection-2.rollback",
                "diagnostic.failed", "connection-3.rollback", "reservation.denied", "connection-4.rollback",
                "diagnostic.BLOCKED", "connection-5.commit"), f.events);
        f.assertBusinessUntouched();
    }

    @Test void staleDiagnosticCasDoesNotAlterTheAttemptOrRepeatTheBusinessTransaction() throws Exception {
        var f = new Fixture();
        f.diagnosticCas = 0;
        f.outer.executeWithoutResult(status -> f.registerProductionDispatchHook());
        assertEquals("READY", f.row.get("dispatch_state"));
        assertEquals(List.of("connection-1.commit", "reservation.denied", "connection-2.rollback",
                "diagnostic.stale", "connection-3.commit"), f.events);
        verify(f.self).reserveTask(f.instance);
        f.assertBusinessUntouched();
    }

    @Test
    void linksDispatchToStoredOriginAndScopesTheExecutionThread() {
        var tracer = mock(Tracer.class);
        var builder = mock(Span.Builder.class, RETURNS_SELF);
        var originBuilder = mock(TraceContext.Builder.class, RETURNS_SELF);
        var origin = mock(TraceContext.class);
        var span = mock(Span.class);
        var scoped = new ThreadLocal<Span>();
        when(tracer.spanBuilder()).thenReturn(builder);
        when(tracer.traceContextBuilder()).thenReturn(originBuilder);
        when(originBuilder.build()).thenReturn(origin);
        when(builder.start()).thenReturn(span);
        when(tracer.withSpan(span)).thenAnswer(call -> {
            scoped.set(span);
            return (Tracer.SpanInScope) scoped::remove;
        });

        var instance = new SchedulingTaskInstance();
        instance.setId(871L);
        instance.setTaskId(18L);
        instance.setAttemptNo(2);
        instance.setAuthorizationSubjectId(17L);
        instance.setOriginTraceparent("00-0123456789abcdef0123456789abcdef-0123456789abcdef-01");
        instance.setExecutionSnapshot("""
                {"protocol":"PBAC_1","task":{"taskId":18,"params":"{}","timeoutSec":5},"taskType":{"executor":"BEAN"}}
                """);
        var executor = mock(TaskExecutorService.class);
        var self = mock(TaskWorkerService.class);
        Thread dispatchThread = Thread.currentThread();
        when(self.markTaskRunning(eq(instance))).thenAnswer(call -> {
            assertSame(span, scoped.get());
            return new TaskWorkerService.RunningTaskState(instance, new SchedulingTaskHistory());
        });
        when(executor.execute(any(SchedulingExecutionContext.class), eq(instance))).thenAnswer(call -> {
            assertNotSame(dispatchThread, Thread.currentThread());
            assertSame(span, scoped.get());
            return TaskExecutorService.TaskExecutionResult.pending();
        });

        try (var executionPool = Executors.newSingleThreadExecutor()) {
            var worker = new TaskWorkerService(null, null, null, null, null, null, null, executor,
                    null, new ObjectMapper(), executionPool, null);
            ReflectionTestUtils.setField(worker, "tracer", tracer);
            ReflectionTestUtils.setField(worker, "self", self);
            worker.executeTask(instance);
        }
        verify(executor).execute(any(SchedulingExecutionContext.class), eq(instance));
        verify(builder).setNoParent();
        verify(builder).addLink(new Link(origin));
        verify(builder).tag("scheduling.instance.id", "871");
        verify(tracer, times(2)).withSpan(span);
        verify(span).end();
        assertNull(scoped.get());
    }

    private static final class Fixture {
        final DataSource source = mock(DataSource.class);
        final List<String> events = new ArrayList<>();
        final List<Boolean> outerContextAfterReservationFailure = new ArrayList<>();
        final JdbcTemplate sql = mock(JdbcTemplate.class);
        final SchedulingTaskInstanceRepository instances = mock(SchedulingTaskInstanceRepository.class);
        final SchedulingInstanceAuthorization authorization = mock(SchedulingInstanceAuthorization.class,
                withSettings().mockMaker(org.mockito.MockMakers.INLINE));
        final ExecutorService executionPool = mock(ExecutorService.class);
        final ExecutorService dispatchPool = mock(ExecutorService.class);
        final TaskWorkerService self = mock(TaskWorkerService.class);
        final SchedulingTaskInstance instance = new SchedulingTaskInstance();
        final Map<String, Object> row = new HashMap<>();
        final TaskWorkerService worker;
        final SchedulingService service;
        final TransactionTemplate outer;
        final SchedulingDispatchDiagnostics diagnostics;
        final SchedulingAuthorizationFailure denied = new SchedulingAuthorizationFailure(
                SchedulingAuthorizationFailure.Reason.ORIGINAL_POLICY_REJECTED, "trusted test denial");
        RuntimeException diagnosticFailure;
        int diagnosticCas = 1;

        Fixture() throws Exception {
            var connectionNumber = new java.util.concurrent.atomic.AtomicInteger();
            when(source.getConnection()).thenAnswer(call -> {
                String label = "connection-" + connectionNumber.incrementAndGet();
                var connection = mock(Connection.class);
                when(connection.getAutoCommit()).thenReturn(true);
                when(connection.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);
                doAnswer(ignored -> { events.add(label + ".commit"); return null; }).when(connection).commit();
                doAnswer(ignored -> { events.add(label + ".rollback"); return null; }).when(connection).rollback();
                // Spring may manage transaction state, but no SQL is permitted on these connections.
                when(connection.prepareStatement(anyString())).thenThrow(new AssertionError("No real SQL in lifecycle test"));
                when(connection.createStatement()).thenThrow(new AssertionError("No real SQL in lifecycle test"));
                return connection;
            });
            var manager = new DataSourceTransactionManager(source);
            outer = new TransactionTemplate(manager);
            var reserve = new TransactionTemplate(manager);
            reserve.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            reserve.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);

            String delegation = UUID.fromString("d1388ffd-22b2-4c51-adc6-8b89c5096b1c").toString();
            instance.setId(871L); instance.setTenantId(19L); instance.setAttemptNo(2);
            instance.setChainRunId(77L);
            instance.setAuthorizationSubjectId(17L); instance.setAuthorizationDelegationId(delegation);
            instance.setScheduledAt(LocalDateTime.of(2000, 1, 1, 0, 0));
            row.put("attempt_no", 2); row.put("command_revision", 0L);
            row.put("authorization_subject_id", 17L); row.put("authorization_delegation_id", delegation);
            row.put("dispatch_revision", 4L); row.put("dispatch_state", "READY");
            row.put("dispatch_ready", true); row.put("input_fingerprint", "a".repeat(64));
            when(sql.queryForList(anyString(), eq(871L), eq(19L))).thenReturn(List.of(row));
            when(sql.update(anyString(), any(Object[].class))).thenAnswer(call -> {
                assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
                assertTrue(TransactionSynchronizationManager.hasResource(source));
                assertTrue(call.<String>getArgument(0).contains("AND status='PENDING' AND execution_active=FALSE"));
                if (diagnosticFailure != null) { events.add("diagnostic.failed"); throw diagnosticFailure; }
                if (diagnosticCas == 0) { events.add("diagnostic.stale"); return 0; }
                row.put("dispatch_state", call.getArgument(1));
                row.put("dispatch_reason", call.getArgument(2));
                row.put("dispatch_ready", false);
                events.add("diagnostic." + row.get("dispatch_state"));
                return 1;
            });
            diagnostics = new SchedulingDispatchDiagnostics(source, authorization, manager);
            ReflectionTestUtils.setField(diagnostics, "jdbc", sql);
            when(instances.findById(871L)).thenReturn(Optional.of(instance));
            when(instances.findByChainRunId(77L)).thenReturn(List.of(instance));
            when(instances.findPendingReadyForExecution(eq("PENDING"), any(), any(), any(Pageable.class)))
                    .thenAnswer(call -> new PageImpl<>(Boolean.TRUE.equals(row.get("dispatch_ready"))
                            ? List.of(instance) : List.<SchedulingTaskInstance>of()));
            var dependencies = mock(DependencyCheckerService.class);
            when(dependencies.checkDependencies(instance)).thenReturn(true);
            worker = new TaskWorkerService(instances, null, null, null, null, null, null, null,
                    dependencies, new ObjectMapper(), executionPool, dispatchPool);
            ReflectionTestUtils.setField(worker, "instanceAuthorization", authorization);
            ReflectionTestUtils.setField(worker, "dispatchDiagnostics", diagnostics);
            ReflectionTestUtils.setField(worker, "self", self);
            ReflectionTestUtils.setField(worker, "maxTasksPerTenantPerCycle", 100);
            doAnswer(call -> {
                assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
                events.add("reservation.denied");
                throw denied;
            }).when(authorization).authorize(eq(instance), any());
            when(self.reserveTask(instance)).thenAnswer(call -> {
                try { return reserve.execute(status -> worker.reserveTask(instance)); }
                catch (RuntimeException failure) {
                    assertSame(denied, failure);
                    outerContextAfterReservationFailure.add(TransactionSynchronizationManager.isActualTransactionActive());
                    throw failure;
                }
            });
            service = new SchedulingService(null, null, null, null, null, null, null, null,
                    null, null, null, null, null, null, new ObjectMapper(), null);
            ReflectionTestUtils.setField(service, "taskWorkerService", worker);
            ReflectionTestUtils.setField(service, "dispatchDiagnostics", diagnostics);
        }

        void registerProductionDispatchHook() {
            ReflectionTestUtils.invokeMethod(service, "dispatchAfterCommit", 871L, null);
        }

        void registerProductionChainWakeHook() {
            ReflectionTestUtils.invokeMethod(worker, "wakeChainAfterCommit", 77L);
        }

        void assertBusinessUntouched() {
            assertEquals("PENDING", instance.getStatus());
            assertNull(instance.getExecutionLease());
            verify(instances, never()).save(any());
            verifyNoInteractions(executionPool, dispatchPool);
        }
    }
}
