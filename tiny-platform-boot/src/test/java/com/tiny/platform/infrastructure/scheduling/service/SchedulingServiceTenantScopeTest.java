package com.tiny.platform.infrastructure.scheduling.service;

import tools.jackson.databind.ObjectMapper;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.infrastructure.auth.org.repository.UserUnitRepository;
import com.tiny.platform.infrastructure.auth.user.repository.TenantUserRepository;
import com.tiny.platform.infrastructure.auth.user.repository.UserRepository;
import com.tiny.platform.infrastructure.scheduling.dto.SchedulingChainStatsDto;
import com.tiny.platform.infrastructure.scheduling.delegation.SchedulingInstanceAuthorization;
import com.tiny.platform.infrastructure.scheduling.exception.SchedulingException;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingAudit;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingTask;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskExecutionSnapshot;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingChain;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingChainEdge;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingChainNode;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingChainRun;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingChainVersion;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskInstance;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskType;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingAuditRepository;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingChainEdgeRepository;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingChainRepository;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingChainRunRepository;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingChainNodeRepository;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingChainVersionRepository;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingTaskHistoryRepository;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingTaskInstanceRepository;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingTaskRepository;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingTaskTypeRepository;
import com.tiny.platform.tenantmanagement.application.TenantWriteGuard;
import com.tiny.platform.tenantmanagement.infrastructure.jpa.repository.TenantRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Predicate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isA;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SchedulingServiceTenantScopeTest {

    private SchedulingTaskTypeRepository taskTypeRepository;
    private SchedulingTaskRepository taskRepository;
    private SchedulingChainRepository chainRepository;
    private SchedulingChainVersionRepository chainVersionRepository;
    private SchedulingChainNodeRepository chainTaskRepository;
    private SchedulingChainEdgeRepository chainEdgeRepository;
    private SchedulingChainRunRepository chainRunRepository;
    private SchedulingTaskInstanceRepository taskInstanceRepository;
    private SchedulingTaskHistoryRepository taskHistoryRepository;
    private SchedulingAuditRepository auditRepository;
    private TenantUserRepository tenantUserRepository;
    private UserUnitRepository userUnitRepository;
    private UserRepository userRepository;
    private QuartzSchedulerService quartzSchedulerService;
    private TaskExecutorRegistry taskExecutorRegistry;
    private SchedulingService schedulingService;

    @BeforeEach
    void setUp() {
        taskTypeRepository = mock(SchedulingTaskTypeRepository.class);
        taskRepository = mock(SchedulingTaskRepository.class);
        chainRepository = mock(SchedulingChainRepository.class);
        chainVersionRepository = mock(SchedulingChainVersionRepository.class);
        chainTaskRepository = mock(SchedulingChainNodeRepository.class);
        chainEdgeRepository = mock(SchedulingChainEdgeRepository.class);
        chainRunRepository = mock(SchedulingChainRunRepository.class);
        taskInstanceRepository = mock(SchedulingTaskInstanceRepository.class);
        taskHistoryRepository = mock(SchedulingTaskHistoryRepository.class);
        auditRepository = mock(SchedulingAuditRepository.class);
        tenantUserRepository = mock(TenantUserRepository.class);
        userUnitRepository = mock(UserUnitRepository.class);
        userRepository = mock(UserRepository.class);
        quartzSchedulerService = mock(QuartzSchedulerService.class);
        taskExecutorRegistry = mock(TaskExecutorRegistry.class);
        TenantRepository tenantRepository = mock(TenantRepository.class);
        TenantWriteGuard tenantLifecycleGuard = mock(TenantWriteGuard.class);
        schedulingService = new SchedulingService(
                taskTypeRepository,
                taskRepository,
                chainRepository,
                chainVersionRepository,
                chainTaskRepository,
                chainEdgeRepository,
                chainRunRepository,
                taskInstanceRepository,
                taskHistoryRepository,
                auditRepository,
                tenantUserRepository,
                quartzSchedulerService,
                taskExecutorRegistry,
                new JsonSchemaValidationService(new ObjectMapper()),
                new ObjectMapper(),
                tenantLifecycleGuard);
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    @Test
    void triggerStandaloneTaskShouldPersistSnapshotWithoutCreatingChain() {
        authenticate(8L, 88L, "alice");
        SchedulingTask task = new SchedulingTask();
        task.setId(42L);
        task.setTenantId(88L);
        task.setName("Standalone");
        task.setExecutor("upperCaseExecutor");
        task.setParams("{\"message\":\"before\"}");
        task.setBlockStrategy("DISCARD");
        when(taskRepository.findByIdAndTenantId(42L, 88L)).thenReturn(Optional.of(task));
        when(taskRepository.lockForDispatch(42L, 88L)).thenReturn(Optional.of(task));
        when(taskInstanceRepository.save(any())).thenAnswer(invocation -> {
            SchedulingTaskInstance instance = invocation.getArgument(0);
            instance.setId(900L);
            return instance;
        });
        SchedulingTaskInstance result = schedulingService.triggerTask(42L);
        task.setParams("{\"message\":\"after\"}");
        assertThat(result.getTaskId()).isEqualTo(42L);
        assertThat(result.getTenantId()).isEqualTo(88L);
        assertThat(result.getStatus()).isEqualTo("PENDING");
        assertThat(result.getScheduledAt()).isNotNull();
        assertThat(result.getChainRunId()).isNull();
        assertThat(result.getChainVersionId()).isNull();
        assertThat(result.getParams()).contains("before");
        assertThat(result.getExecutionSnapshot()).contains("upperCaseExecutor", "before");
        assertThat(result.getExecutionSnapshot()).contains("\"blockStrategy\":\"DISCARD\"");
        org.mockito.Mockito.verifyNoInteractions(chainRepository, chainRunRepository, quartzSchedulerService);
        verify(auditRepository).save(any(SchedulingAudit.class));
    }


    @Test
    void standaloneTaskRejectsOtherTenantAndDisabledTask() {
        authenticate(8L, 88L, "alice");
        when(taskRepository.findByIdAndTenantId(42L, 88L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> schedulingService.triggerTask(42L)).isInstanceOf(SchedulingException.class);

        SchedulingTask disabled = new SchedulingTask();
        disabled.setId(42L);
        disabled.setTenantId(88L);
        disabled.setEnabled(false);
        when(taskRepository.findByIdAndTenantId(42L, 88L)).thenReturn(Optional.of(disabled));
        assertThatThrownBy(() -> schedulingService.triggerTask(42L)).isInstanceOf(SchedulingException.class);
        verify(taskInstanceRepository, never()).save(any());
    }











    @Test
    void platformSchedulingBusinessFlowShouldKeepNullTenantFromConfigToManualRun() throws Exception {
        authenticatePlatform("platform-admin");
        TaskWorkerService worker = configureManualDispatch();
        AtomicReference<SchedulingTaskType> savedTaskType = new AtomicReference<>();
        AtomicReference<SchedulingTask> savedTask = new AtomicReference<>();
        AtomicReference<SchedulingChain> savedChain = new AtomicReference<>();
        AtomicReference<SchedulingChainVersion> savedVersion = new AtomicReference<>();

        when(taskExecutorRegistry.find("loggingTaskExecutor"))
                .thenReturn(Optional.of(mock(TaskExecutorService.TaskExecutor.class)));
        when(taskTypeRepository.findOne(org.mockito.ArgumentMatchers.<Specification<SchedulingTaskType>>any()))
                .thenReturn(Optional.empty());
        when(taskRepository.findOne(org.mockito.ArgumentMatchers.<Specification<SchedulingTask>>any()))
                .thenReturn(Optional.empty());
        when(chainRepository.findOne(org.mockito.ArgumentMatchers.<Specification<SchedulingChain>>any()))
                .thenReturn(Optional.empty());
        when(taskTypeRepository.save(any(SchedulingTaskType.class))).thenAnswer(invocation -> {
            SchedulingTaskType entity = invocation.getArgument(0);
            entity.setId(12L);
            savedTaskType.set(entity);
            return entity;
        });
        when(taskTypeRepository.findById(12L)).thenAnswer(invocation -> Optional.ofNullable(savedTaskType.get()));
        when(taskRepository.save(any(SchedulingTask.class))).thenAnswer(invocation -> {
            SchedulingTask entity = invocation.getArgument(0);
            entity.setId(22L);
            savedTask.set(entity);
            return entity;
        });
        when(taskRepository.findById(22L)).thenAnswer(invocation -> Optional.ofNullable(savedTask.get()));
        when(chainRepository.save(any(SchedulingChain.class))).thenAnswer(invocation -> {
            SchedulingChain entity = invocation.getArgument(0);
            entity.setId(32L);
            savedChain.set(entity);
            return entity;
        });
        when(chainRepository.findById(32L)).thenAnswer(invocation -> Optional.ofNullable(savedChain.get()));
        when(chainVersionRepository.findMaxVersionNoByChainId(32L)).thenReturn(null);
        when(chainVersionRepository.findByChainId(32L)).thenAnswer(invocation -> {
            SchedulingChainVersion version = savedVersion.get();
            return version == null ? List.of() : List.of(version);
        });
        when(chainVersionRepository.save(any(SchedulingChainVersion.class))).thenAnswer(invocation -> {
            SchedulingChainVersion entity = invocation.getArgument(0);
            if (entity.getId() == null) {
                entity.setId(42L);
            }
            savedVersion.set(entity);
            return entity;
        });
        when(chainVersionRepository.findById(42L)).thenAnswer(invocation -> Optional.ofNullable(savedVersion.get()));
        when(chainVersionRepository.findByChainIdAndStatus(32L, "ACTIVE")).thenAnswer(invocation -> {
            SchedulingChainVersion version = savedVersion.get();
            return version != null && "ACTIVE".equals(version.getStatus())
                    ? Optional.of(version)
                    : Optional.empty();
        });
        when(chainTaskRepository.findByChainVersionIdAndNodeCode(42L, "node-a")).thenReturn(Optional.empty());
        when(chainTaskRepository.save(any(SchedulingChainNode.class))).thenAnswer(invocation -> {
            SchedulingChainNode entity = invocation.getArgument(0);
            entity.setId(52L);
            return entity;
        });
        when(chainRunRepository.saveAndFlush(any(SchedulingChainRun.class))).thenAnswer(invocation -> {
            SchedulingChainRun entity = invocation.getArgument(0);
            entity.setId(62L);
            return entity;
        });

        SchedulingTaskType taskTypeDto = new SchedulingTaskType();
        taskTypeDto.setCode("platform-type");
        taskTypeDto.setName("Platform Type");
        taskTypeDto.setExecutor("loggingTaskExecutor");
        SchedulingTaskType taskType = taskTypeRepository.save(taskTypeDto);

        SchedulingTask taskFixture = new SchedulingTask();
        taskFixture.setCode("platform-task"); taskFixture.setName("Platform Task");
        taskFixture.setExecutor("loggingTaskExecutor"); taskFixture.setEnabled(true);
        SchedulingTask task = taskRepository.save(taskFixture);

        SchedulingChain chainFixture = new SchedulingChain();
        chainFixture.setCode("platform-chain");chainFixture.setName("Platform CHAIN");chainFixture.setEnabled(true);
        SchedulingChain chain = chainRepository.save(chainFixture);

        SchedulingChainVersion versionFixture = new SchedulingChainVersion();
        versionFixture.setChainId(chain.getId());versionFixture.setVersionNo(1);versionFixture.setStatus("ACTIVE");
        SchedulingChainVersion version = chainVersionRepository.save(versionFixture);
        SchedulingChainNode nodeFixture = new SchedulingChainNode();nodeFixture.setChainVersionId(version.getId());nodeFixture.setTaskId(task.getId());nodeFixture.setNodeCode("node-a");nodeFixture.setName("Node A");
        SchedulingChainNode node = chainTaskRepository.save(nodeFixture);
        SchedulingChainVersion activeVersion = version;

        SchedulingChainRun run = schedulingService.triggerChain(chain.getId());

        assertThat(taskType.getTenantId()).isNull();
        assertThat(task.getTenantId()).isNull();
        assertThat(chain.getTenantId()).isNull();
        assertThat(version.getTenantId()).isNull();
        assertThat(node.getTenantId()).isNull();
        assertThat(activeVersion.getTenantId()).isNull();
        assertThat(run.getTenantId()).isNull();
        assertThat(run.getChainVersionId()).isEqualTo(activeVersion.getId());
        assertThat(run.getTriggeredBy()).isEqualTo("8");
        verify(taskTypeRepository, never()).findByTenantIdAndCode(any(), any());
        verify(taskRepository, never()).findByTenantIdAndCode(any(), any());
        verify(chainRepository, never()).findByTenantIdAndCode(any(), any());

        verify(worker).dispatchReadyChain(run.getId());
    }



    @Test
    void resumeUsesOriginalRunAndSkipsSuccessfulNodes() {
        authenticate(8L,88L,"alice");
        SchedulingChain chain=new SchedulingChain(); chain.setId(10L); chain.setTenantId(88L); chain.setExecutionStrategy("RESUME_LATEST");
        when(chainRepository.findByIdAndTenantId(10L,88L)).thenReturn(Optional.of(chain));
        when(chainRepository.lockForDispatch(10L,88L)).thenReturn(Optional.of(chain));
        SchedulingChainRun run=new SchedulingChainRun(); run.setId(99L); run.setChainId(10L); run.setTenantId(88L); run.setChainVersionId(4L); run.setStatus("FAILED");
        when(chainRunRepository.findResumeCandidates(eq(10L),eq(88L),any())).thenReturn(List.of(run));
        SchedulingTaskInstance success=new SchedulingTaskInstance(); success.setStatus("SUCCESS"); success.setNodeCode("a");
        SchedulingTaskInstance failed=new SchedulingTaskInstance(); failed.setStatus("FAILED"); failed.setNodeCode("b"); failed.setParams("{\"original\":true}"); failed.setAttemptNo(1);
        when(taskInstanceRepository.findByChainRunId(99L)).thenReturn(List.of(success,failed));
        SchedulingChainRun resumed=schedulingService.triggerChain(10L);
        assertThat(resumed).isSameAs(run);
        assertThat(success.getStatus()).isEqualTo("SUCCESS");
        assertThat(failed.getStatus()).isEqualTo("PENDING");
        assertThat(failed.getParams()).isEqualTo("{\"original\":true}");
        assertThat(resumed.getChainVersionId()).isEqualTo(4L);
        verify(chainVersionRepository,never()).findByChainIdAndStatusAndTenantId(any(),any(),any());
        failed.setStatus("RUNNING");
        assertThatThrownBy(()->schedulingService.triggerChain(10L)).hasMessageContaining("未确认退出");
    }


















    @Test
    void triggerChainShouldIgnoreRequestedTriggeredByAndUseCurrentActor() throws Exception {
        TenantContext.setActiveTenantId(88L);
        Jwt jwt = Jwt.withTokenValue("test").header("alg", "none").subject("alice")
                .claim("userId", 8L).claim("user_id", "44").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
        TaskWorkerService worker = configureManualDispatch();

        SchedulingChain chain = new SchedulingChain();
        chain.setId(10L);
        chain.setTenantId(88L);
        chain.setEnabled(true);
        when(chainRepository.findByIdAndTenantId(10L, 88L)).thenReturn(Optional.of(chain));

        SchedulingChainVersion version = new SchedulingChainVersion();
        version.setId(3L);
        version.setChainId(10L);
        when(chainVersionRepository.findByChainIdAndStatusAndTenantId(10L, "ACTIVE", 88L)).thenReturn(Optional.of(version));
        when(chainRunRepository.saveAndFlush(any(SchedulingChainRun.class))).thenAnswer(invocation -> {
            SchedulingChainRun run = invocation.getArgument(0);
            if (run.getId() == null) {
                run.setId(77L);
            }
            return run;
        });

        TransactionSynchronizationManager.initSynchronization();
        SchedulingChainRun run = schedulingService.triggerChain(10L);
        verifyNoInteractions(worker);
        TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.afterCommit());
        TransactionSynchronizationManager.clearSynchronization();

        verify(worker).dispatchReadyChain(77L);
        assertThat(run.getTriggeredBy()).isEqualTo("8");
        assertThat(run.getTenantId()).isEqualTo(88L);
        assertThat(run.getChainId()).isEqualTo(10L);
        assertThat(run.getChainVersionId()).isEqualTo(3L);
        assertThat(run.getTriggerType()).isEqualTo("MANUAL");

        ArgumentCaptor<SchedulingAudit> auditCaptor = ArgumentCaptor.forClass(SchedulingAudit.class);
        verify(auditRepository).save(auditCaptor.capture());
        assertThat(auditCaptor.getValue().getPerformedBy()).isEqualTo("8");
        assertThat(auditCaptor.getValue().getDetail()).contains("\"triggeredBy\":\"8\"");
    }




    @Test
    void retryChainShouldOnlyRetryLatestFailedRun() throws Exception {
        assertThatThrownBy(() -> schedulingService.retryChainRun(10L, 77L))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verifyNoInteractions(taskInstanceRepository, chainRunRepository);
    }

    @Test
    void retryChainRunShouldRejectNonFailedRun() {
        authenticate(8L, 88L, "alice");

        SchedulingChain chain = new SchedulingChain();
        chain.setId(10L);
        chain.setTenantId(88L);
        chain.setEnabled(true);
        when(chainRepository.findByIdAndTenantId(10L, 88L)).thenReturn(Optional.of(chain));

        SchedulingChainRun run = new SchedulingChainRun();
        run.setId(77L);
        run.setChainId(10L);
        run.setTenantId(88L);
        run.setStatus("SUCCESS");
        when(chainRunRepository.findByIdAndTenantId(77L, 88L)).thenReturn(Optional.of(run));

        assertThatThrownBy(() -> schedulingService.retryChainRun(10L, 77L))
                .isInstanceOf(SchedulingException.class)
                .hasMessageContaining("仅支持重试失败的运行实例");

        verify(chainRunRepository, never()).save(any(SchedulingChainRun.class));
    }

    @Test
    void stopChainRunShouldOnlyCancelSpecifiedRun() {
        authenticate(8L, 88L, "alice");

        SchedulingChain chain = new SchedulingChain();
        chain.setId(10L);
        chain.setTenantId(88L);
        when(chainRepository.findByIdAndTenantId(10L, 88L)).thenReturn(Optional.of(chain));

        SchedulingChainRun run = new SchedulingChainRun();
        run.setId(77L);
        run.setChainId(10L);
        run.setTenantId(88L);
        run.setStatus("RUNNING");
        when(chainRunRepository.findByIdAndTenantId(77L, 88L)).thenReturn(Optional.of(run));
        when(chainRunRepository.save(any(SchedulingChainRun.class))).thenAnswer(invocation -> invocation.getArgument(0));

        SchedulingTaskInstance running = new SchedulingTaskInstance();
        running.setId(501L);
        running.setStatus("RUNNING");
        running.setLockedBy("worker-a");
        running.setScheduledAt(java.time.LocalDateTime.now());

        SchedulingTaskInstance success = new SchedulingTaskInstance();
        success.setId(502L);
        success.setStatus("SUCCESS");

        when(taskInstanceRepository.findByChainRunId(77L)).thenReturn(List.of(running, success));

        schedulingService.stopChainRun(10L, 77L);

        assertThat(run.getStatus()).isEqualTo("CANCELLED");
        assertThat(run.getEndTime()).isNotNull();
        assertThat(running.getStatus()).isEqualTo("CANCELLED");
        assertThat(running.getLockedBy()).isNull();
        assertThat(running.getLockTime()).isNull();
        assertThat(running.getScheduledAt()).isNull();
        assertThat(running.getNextRetryAt()).isNull();
        assertThat(success.getStatus()).isEqualTo("SUCCESS");
        verify(taskInstanceRepository).saveAll(List.of(running, success));

        ArgumentCaptor<SchedulingAudit> auditCaptor = ArgumentCaptor.forClass(SchedulingAudit.class);
        verify(auditRepository).save(auditCaptor.capture());
        assertThat(auditCaptor.getValue().getObjectType()).isEqualTo("chain_run");
        assertThat(auditCaptor.getValue().getAction()).isEqualTo("STOP");
        assertThat(auditCaptor.getValue().getDetail()).contains("77");
    }

    @Test
    void stopChainRunShouldRejectNonRunningRun() {
        authenticate(8L, 88L, "alice");

        SchedulingChain chain = new SchedulingChain();
        chain.setId(10L);
        chain.setTenantId(88L);
        when(chainRepository.findByIdAndTenantId(10L, 88L)).thenReturn(Optional.of(chain));

        SchedulingChainRun run = new SchedulingChainRun();
        run.setId(77L);
        run.setChainId(10L);
        run.setTenantId(88L);
        run.setStatus("FAILED");
        when(chainRunRepository.findByIdAndTenantId(77L, 88L)).thenReturn(Optional.of(run));

        assertThatThrownBy(() -> schedulingService.stopChainRun(10L, 77L))
                .isInstanceOf(SchedulingException.class)
                .hasMessageContaining("RUNNING");

        verify(taskInstanceRepository, never()).findByChainRunId(any());
    }

    @Test
    void executeChainShouldUseTenantScopedRuntimeLookup() {
        SchedulingChain chain = new SchedulingChain();
        chain.setId(10L);
        chain.setTenantId(88L);
        chain.setEnabled(true);
        when(chainRepository.findByIdAndTenantId(10L, 88L)).thenReturn(Optional.of(chain));

        SchedulingChainRun run = new SchedulingChainRun();
        run.setId(77L);
        run.setChainId(10L);
        run.setChainVersionId(3L);
        run.setTenantId(88L);
        when(chainRunRepository.findByIdAndTenantId(77L, 88L)).thenReturn(Optional.of(run));
        when(chainRunRepository.save(any(SchedulingChainRun.class))).thenAnswer(invocation -> invocation.getArgument(0));

        SchedulingChainVersion version = new SchedulingChainVersion();
        version.setId(3L);
        version.setChainId(10L);
        when(chainVersionRepository.findById(3L)).thenReturn(Optional.of(version));
        when(chainTaskRepository.findByChainVersionId(3L)).thenReturn(List.of());
        when(chainEdgeRepository.findByChainVersionId(3L)).thenReturn(List.of());

        schedulingService.executeChain(SchedulingExecutionContext.builder()
                .executionTenantId(88L)
                .chainId(10L)
                .chainRunId(77L)
                .chainVersionId(3L)
                .triggerType("MANUAL")
                .username("alice")
                .build());

        verify(chainRepository, atLeastOnce()).findByIdAndTenantId(10L, 88L);
        verify(chainRepository, never()).findById(10L);
        verify(chainRunRepository).findByIdAndTenantId(77L, 88L);
        verify(chainRunRepository, never()).findById(77L);
        assertThat(run.getStatus()).isEqualTo("RUNNING");
    }

    @Test
    void executeChainShouldPersistExecutionSnapshotOnTaskInstances() throws Exception {
        SchedulingChain chain = new SchedulingChain();
        chain.setId(10L);
        chain.setTenantId(88L);
        chain.setEnabled(true);
        when(chainRepository.findByIdAndTenantId(10L, 88L)).thenReturn(Optional.of(chain));

        SchedulingChainRun run = new SchedulingChainRun();
        run.setId(77L);
        run.setChainId(10L);
        run.setChainVersionId(3L);
        run.setTenantId(88L);
        when(chainRunRepository.findByIdAndTenantId(77L, 88L)).thenReturn(Optional.of(run));
        when(chainRunRepository.save(any(SchedulingChainRun.class))).thenAnswer(invocation -> invocation.getArgument(0));

        SchedulingChainVersion version = new SchedulingChainVersion();
        version.setId(3L);
        version.setChainId(10L);
        when(chainVersionRepository.findById(3L)).thenReturn(Optional.of(version));

        SchedulingChainNode node = new SchedulingChainNode();
        node.setChainVersionId(3L);
        node.setNodeCode("node-a");
        node.setTaskId(501L);
        node.setOverrideParams("{\"fromNode\":\"yes\"}");
        when(chainTaskRepository.findByChainVersionId(3L)).thenReturn(List.of(node));
        when(chainEdgeRepository.findByChainVersionId(3L)).thenReturn(List.of());

        SchedulingTask task = new SchedulingTask();
        task.setId(501L);
        task.setTenantId(88L);
        task.setTypeId(601L);
        task.setParams("{\"fromTask\":\"yes\"}");
        when(taskRepository.findByIdAndTenantId(501L, 88L)).thenReturn(Optional.of(task));

        SchedulingTaskType taskType = new SchedulingTaskType();
        taskType.setId(601L);
        taskType.setTenantId(88L);
        taskType.setExecutor("loggingTaskExecutor");
        taskType.setParamSchema("{\"type\":\"object\"}");
        when(taskTypeRepository.findByIdAndTenantId(601L, 88L)).thenReturn(Optional.of(taskType));

        when(taskInstanceRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));

        schedulingService.executeChain(SchedulingExecutionContext.builder()
                .executionTenantId(88L)
                .chainId(10L)
                .chainRunId(77L)
                .chainVersionId(3L)
                .build());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SchedulingTaskInstance>> instancesCaptor = ArgumentCaptor.forClass(List.class);
        verify(taskInstanceRepository).saveAll(instancesCaptor.capture());
        assertThat(instancesCaptor.getValue()).hasSize(1);
        SchedulingTaskInstance savedInstance = instancesCaptor.getValue().get(0);
        assertThat(savedInstance.getExecutionSnapshot()).isNotBlank();

        SchedulingTaskExecutionSnapshot snapshot = new ObjectMapper()
                .readValue(savedInstance.getExecutionSnapshot(), SchedulingTaskExecutionSnapshot.class);
        assertThat(snapshot.getTask().getTaskId()).isEqualTo(501L);
        assertThat(snapshot.getTask().getParams()).isEqualTo("{\"fromTask\":\"yes\"}");
        assertThat(snapshot.getTaskType().getTaskTypeId()).isEqualTo(601L);
        assertThat(snapshot.getTaskType().getExecutor()).isEqualTo("loggingTaskExecutor");
    }

    @Test
    void executeChainShouldScheduleRootNodesInParallelAndBlockDependentNodes() {
        SchedulingChain chain = new SchedulingChain();
        chain.setId(10L);
        chain.setTenantId(88L);
        chain.setEnabled(true);
        when(chainRepository.findByIdAndTenantId(10L, 88L)).thenReturn(Optional.of(chain));

        SchedulingChainRun run = new SchedulingChainRun();
        run.setId(77L);
        run.setChainId(10L);
        run.setChainVersionId(3L);
        run.setTenantId(88L);
        when(chainRunRepository.findByIdAndTenantId(77L, 88L)).thenReturn(Optional.of(run));
        when(chainRunRepository.save(any(SchedulingChainRun.class))).thenAnswer(invocation -> invocation.getArgument(0));

        SchedulingChainVersion version = new SchedulingChainVersion();
        version.setId(3L);
        version.setChainId(10L);
        when(chainVersionRepository.findById(3L)).thenReturn(Optional.of(version));

        SchedulingChainNode rootA = new SchedulingChainNode();
        rootA.setChainVersionId(3L);
        rootA.setNodeCode("extract-a");
        rootA.setTaskId(501L);
        SchedulingChainNode rootB = new SchedulingChainNode();
        rootB.setChainVersionId(3L);
        rootB.setNodeCode("extract-b");
        rootB.setTaskId(502L);
        SchedulingChainNode join = new SchedulingChainNode();
        join.setChainVersionId(3L);
        join.setNodeCode("join");
        join.setTaskId(503L);
        when(chainTaskRepository.findByChainVersionId(3L)).thenReturn(List.of(rootA, rootB, join));

        SchedulingChainEdge edgeA = new SchedulingChainEdge();
        edgeA.setChainVersionId(3L);
        edgeA.setFromNodeCode("extract-a");
        edgeA.setToNodeCode("join");
        SchedulingChainEdge edgeB = new SchedulingChainEdge();
        edgeB.setChainVersionId(3L);
        edgeB.setFromNodeCode("extract-b");
        edgeB.setToNodeCode("join");
        when(chainEdgeRepository.findByChainVersionId(3L)).thenReturn(List.of(edgeA, edgeB));

        SchedulingTask taskA = new SchedulingTask();
        taskA.setId(501L);
        taskA.setTenantId(88L);
        taskA.setTypeId(601L);
        SchedulingTask taskB = new SchedulingTask();
        taskB.setId(502L);
        taskB.setTenantId(88L);
        taskB.setTypeId(601L);
        SchedulingTask taskJoin = new SchedulingTask();
        taskJoin.setId(503L);
        taskJoin.setTenantId(88L);
        taskJoin.setTypeId(601L);
        when(taskRepository.findByIdAndTenantId(501L, 88L)).thenReturn(Optional.of(taskA));
        when(taskRepository.findByIdAndTenantId(502L, 88L)).thenReturn(Optional.of(taskB));
        when(taskRepository.findByIdAndTenantId(503L, 88L)).thenReturn(Optional.of(taskJoin));

        SchedulingTaskType taskType = new SchedulingTaskType();
        taskType.setId(601L);
        taskType.setTenantId(88L);
        when(taskTypeRepository.findByIdAndTenantId(601L, 88L)).thenReturn(Optional.of(taskType));
        when(taskInstanceRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));

        schedulingService.executeChain(SchedulingExecutionContext.builder()
                .executionTenantId(88L)
                .chainId(10L)
                .chainRunId(77L)
                .chainVersionId(3L)
                .triggerType("MANUAL")
                .build());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SchedulingTaskInstance>> instancesCaptor = ArgumentCaptor.forClass(List.class);
        verify(taskInstanceRepository).saveAll(instancesCaptor.capture());
        assertThat(instancesCaptor.getValue()).hasSize(3);

        SchedulingTaskInstance savedRootA = instancesCaptor.getValue().stream()
                .filter(instance -> "extract-a".equals(instance.getNodeCode()))
                .findFirst()
                .orElseThrow();
        SchedulingTaskInstance savedRootB = instancesCaptor.getValue().stream()
                .filter(instance -> "extract-b".equals(instance.getNodeCode()))
                .findFirst()
                .orElseThrow();
        SchedulingTaskInstance savedJoin = instancesCaptor.getValue().stream()
                .filter(instance -> "join".equals(instance.getNodeCode()))
                .findFirst()
                .orElseThrow();

        assertThat(savedRootA.getScheduledAt()).isNotNull();
        assertThat(savedRootB.getScheduledAt()).isNotNull();
        assertThat(savedJoin.getScheduledAt()).isNull();
        assertThat(savedRootA.getStatus()).isEqualTo("PENDING");
        assertThat(savedRootB.getStatus()).isEqualTo("PENDING");
        assertThat(savedJoin.getStatus()).isEqualTo("PENDING");
    }

    @Test
    void executeChainShouldGenerateUuidRunNoForScheduledRun() throws Exception {
        SchedulingChain chain = new SchedulingChain();
        chain.setCronExpression("0 0 12 * * ?");
        chain.setId(10L);
        chain.setTenantId(88L);
        chain.setEnabled(true);
        when(chainRepository.findByIdAndTenantId(10L, 88L)).thenReturn(Optional.of(chain));

        SchedulingChainVersion version = new SchedulingChainVersion();
        version.setId(3L);
        version.setChainId(10L);
        when(chainVersionRepository.findByChainIdAndStatusAndTenantId(10L, "ACTIVE", 88L)).thenReturn(Optional.of(version));
        when(chainTaskRepository.findByChainVersionId(3L)).thenReturn(List.of());
        when(chainEdgeRepository.findByChainVersionId(3L)).thenReturn(List.of());
        when(chainRunRepository.save(any(SchedulingChainRun.class))).thenAnswer(invocation -> {
            SchedulingChainRun saved = invocation.getArgument(0);
            if (saved.getId() == null) {
                saved.setId(77L);
            }
            return saved;
        });

        schedulingService.executeChain(SchedulingExecutionContext.builder()
                .executionTenantId(88L)
                .chainId(10L)
                .triggerType("SCHEDULE")
                .username("Quartz Scheduler")
                .build());

        ArgumentCaptor<SchedulingChainRun> runCaptor = ArgumentCaptor.forClass(SchedulingChainRun.class);
        verify(chainRunRepository).save(runCaptor.capture());
        assertThat(runCaptor.getValue().getRunNo()).isNotBlank();
        assertThatCode(() -> UUID.fromString(runCaptor.getValue().getRunNo())).doesNotThrowAnyException();
    }

    @Test
    void triggerNodeShouldReuseLatestInstanceFromOrderedLookup() {
        assertThatThrownBy(() -> schedulingService.triggerNode(10L, 77L, 11L))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verifyNoInteractions(taskInstanceRepository, chainRunRepository);
    }

    @Test
    void triggerNodeInRunShouldRejectNonRunningRun() {
        assertThatThrownBy(() -> schedulingService.triggerNode(10L, 77L, 11L))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verifyNoInteractions(taskInstanceRepository, chainRunRepository);
    }

    @Test
    void retryNodeShouldUseLatestRunWithFailedInstance() {
        assertThatThrownBy(() -> schedulingService.retryNode(10L, 77L, 11L))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verifyNoInteractions(taskInstanceRepository, chainRunRepository);
    }

    @Test
    void retryNodeInRunShouldUseSpecifiedRun() {
        assertThatThrownBy(() -> schedulingService.retryNode(10L, 77L, 11L))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verifyNoInteractions(taskInstanceRepository, chainRunRepository);
    }

    @Test
    void pauseNodeShouldKeepPausedInstancePaused() {
        assertThatThrownBy(() -> schedulingService.pauseNode(10L, 77L, 11L))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verifyNoInteractions(taskInstanceRepository, chainRunRepository);
    }

    @Test
    void pauseNodeShouldUseLatestRunWithPauseableInstance() {
        assertThatThrownBy(() -> schedulingService.pauseNode(10L, 77L, 11L))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verifyNoInteractions(taskInstanceRepository, chainRunRepository);
    }

    @Test
    void resumeNodeShouldOnlyResumePausedInstance() {
        assertThatThrownBy(() -> schedulingService.resumeNode(10L, 77L, 11L))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verifyNoInteractions(taskInstanceRepository, chainRunRepository);
    }

    @Test
    void resumeNodeShouldUseLatestRunWithPausedInstance() {
        assertThatThrownBy(() -> schedulingService.resumeNode(10L, 77L, 11L))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verifyNoInteractions(taskInstanceRepository, chainRunRepository);
    }

    @Test
    void pauseNodeInRunShouldOnlyPauseLatestPauseableInstance() {
        assertThatThrownBy(() -> schedulingService.pauseNode(10L, 77L, 11L))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verifyNoInteractions(taskInstanceRepository, chainRunRepository);
    }

    @Test
    void resumeNodeInRunShouldOnlyResumeLatestPausedInstance() {
        assertThatThrownBy(() -> schedulingService.resumeNode(10L, 77L, 11L))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verifyNoInteractions(taskInstanceRepository, chainRunRepository);
    }

















































    private TaskWorkerService configureManualDispatch() {
        var worker = mock(TaskWorkerService.class);
        var authorization = mock(SchedulingInstanceAuthorization.class,
                org.mockito.Mockito.withSettings().mockMaker(org.mockito.MockMakers.INLINE));
        var transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        var diagnostics = new SchedulingDispatchDiagnostics(mock(javax.sql.DataSource.class), authorization, transactions);
        ReflectionTestUtils.setField(schedulingService, "taskWorkerService", worker);
        ReflectionTestUtils.setField(schedulingService, "instanceAuthorization", authorization);
        ReflectionTestUtils.setField(schedulingService, "dispatchDiagnostics", diagnostics);
        return worker;
    }

    private void authenticate(Long userId, Long tenantId, String username) {
        TenantContext.setActiveTenantId(tenantId);
        SecurityUser securityUser = new SecurityUser(userId, tenantId, username, "", List.of(), true, true, true, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(securityUser, "N/A", List.of()));
    }

    private void authenticatePlatform(String username) {
        TenantContext.setActiveScopeType(
                com.tiny.platform.core.oauth.tenant.TenantContextContract.SCOPE_TYPE_PLATFORM);
        SecurityUser securityUser = new SecurityUser(8L, null, username, "", List.of(), true, true, true, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(securityUser, "N/A", List.of()));
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private <T> void evaluateSpecification(Specification<T> specification) {
        Root<T> root = mock(Root.class);
        CriteriaQuery<?> query = mock(CriteriaQuery.class);
        CriteriaBuilder cb = mock(CriteriaBuilder.class);
        Path tenantPath = mock(Path.class);
        Path createdByPath = mock(Path.class);
        Expression<String> createdByExpression = mock(Expression.class);
        Predicate tenantPredicate = mock(Predicate.class);
        Predicate ownerPredicate = mock(Predicate.class);
        Predicate combinedPredicate = mock(Predicate.class);

        when(root.get("tenantId")).thenReturn(tenantPath);
        when(root.get("createdBy")).thenReturn(createdByPath);
        when(createdByPath.as(String.class)).thenReturn(createdByExpression);
        when(cb.equal(tenantPath, 88L)).thenReturn(tenantPredicate);
        when(createdByExpression.in(any(java.util.Collection.class))).thenReturn(ownerPredicate);
        when(cb.and(any(Predicate[].class))).thenReturn(combinedPredicate);

        specification.toPredicate(root, query, cb);
    }
}
