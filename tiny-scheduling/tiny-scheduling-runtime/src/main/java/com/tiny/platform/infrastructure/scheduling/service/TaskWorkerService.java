package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.tracing.TaskTrace;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import tools.jackson.databind.ObjectMapper;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.infrastructure.scheduling.exception.SchedulingExceptions;
import com.tiny.platform.infrastructure.scheduling.security.SchedulingErrorSanitizer;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingChainRun;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskInstance;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskHistory;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingTask;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskExecutionSnapshot;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskType;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingChainNode;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingTaskInstanceRepository;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingTaskHistoryRepository;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingTaskRepository;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingTaskTypeRepository;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingChainRunRepository;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingChainEdgeRepository;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingChainNodeRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.JsonNode;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.TimeoutException;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.util.StringUtils;

/**
 * 任务 Worker 服务
 * 负责从队列中抢占任务并执行
 */
@Service
@ConditionalOnProperty(prefix = "tiny.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class TaskWorkerService {
    @Autowired
    private com.tiny.platform.infrastructure.scheduling.delegation.SchedulingInstanceAuthorization instanceAuthorization;
    @Autowired
    private SchedulingDispatchDiagnostics dispatchDiagnostics;
    @Autowired(required = false)
    private ChainRunControlService runControl;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private SchedulingExecutionLogStore executionLogs;
    private void executionEvent(SchedulingTaskInstance instance,String event,String message) {
        if(executionLogs!=null) executionLogs.append(instance.getId(),instance.getAttemptNo(),instance.getTenantId(),event,message);
    }

    private static final Logger logger = LoggerFactory.getLogger(TaskWorkerService.class);

    private final SchedulingTaskInstanceRepository taskInstanceRepository;
    private final SchedulingTaskHistoryRepository taskHistoryRepository;
    private final SchedulingTaskRepository taskRepository;
    private final SchedulingTaskTypeRepository taskTypeRepository;
    private final SchedulingChainRunRepository chainRunRepository;
    private final SchedulingChainNodeRepository chainTaskRepository;
    private final SchedulingChainEdgeRepository chainEdgeRepository;
    private final TaskExecutorService taskExecutorService;
    private final DependencyCheckerService dependencyCheckerService;
    private final ObjectMapper objectMapper;

    private static final int TASK_PAGE_SIZE = 100;
    private static final int MAX_TASKS_PER_CYCLE = 500;
    private static final int DEFAULT_RETRY_DELAY_SEC = 60;

    /**
     * 单次扫描周期内，每个租户最多可被拾取的任务数。
     * 用于防止高负载租户在高并发场景下长时间吃满 Worker 容量，饿死其它租户。
     */
    @Value("${scheduling.worker.max-tasks-per-tenant-per-cycle:100}")
    private int maxTasksPerTenantPerCycle;

    @Value("${scheduling.worker.lock-timeout-sec:300}")
    private int lockTimeoutSec;

    @Value("${scheduling.worker.enabled:true}")
    private boolean workerEnabled = true;
    private volatile boolean stopping;

    private final String workerId;
    /** 控制通道仅向实际拥有本地执行的 Worker 派发，不能跨 JVM 控制任意 BEAN。 */
    public String getWorkerId() { return workerId; }
    private final ExecutorService taskExecutionExecutor;
    private final ExecutorService dispatchExecutor;

    /** 自注入，用于通过代理调用 @Transactional 方法，避免同类内部调用导致事务不生效 */
    @Autowired
    @Lazy
    private TaskWorkerService self;
    @Autowired
    private WorkerRoutingService workerRoutingService;
    @Autowired
    private TaskExecutionGuard taskExecutionGuard;
    @org.springframework.beans.factory.annotation.Autowired
    private com.tiny.platform.infrastructure.scheduling.delegation.SchedulingCoverCoordinator coverCoordinator;
    @Autowired(required = false)
    private ChainControlRuntime chainControlRuntime;

    @Scheduled(fixedDelay = 5000)
    public synchronized void publishWorkerHeartbeat() {
        if (!workerEnabled || stopping) {
            return;
        }
        workerRoutingService.heartbeat(workerId);
    }

    @jakarta.annotation.PreDestroy
    public synchronized void unregisterWorker() {
        stopping = true;
        if (workerRoutingService != null) workerRoutingService.unregister(workerId);
    }

    @Autowired
    public TaskWorkerService(
            SchedulingTaskInstanceRepository taskInstanceRepository,
            SchedulingTaskHistoryRepository taskHistoryRepository,
            SchedulingTaskRepository taskRepository,
            SchedulingTaskTypeRepository taskTypeRepository,
            SchedulingChainRunRepository chainRunRepository,
            SchedulingChainNodeRepository chainTaskRepository,
            SchedulingChainEdgeRepository chainEdgeRepository,
            TaskExecutorService taskExecutorService,
            DependencyCheckerService dependencyCheckerService,
            ObjectMapper objectMapper,
            @Qualifier("schedulingTaskExecutor") ExecutorService taskExecutionExecutor,
            @Qualifier("schedulingDispatchExecutor") ExecutorService dispatchExecutor) {
        this.taskInstanceRepository = taskInstanceRepository;
        this.taskHistoryRepository = taskHistoryRepository;
        this.taskRepository = taskRepository;
        this.taskTypeRepository = taskTypeRepository;
        this.chainRunRepository = chainRunRepository;
        this.chainTaskRepository = chainTaskRepository;
        this.chainEdgeRepository = chainEdgeRepository;
        this.taskExecutorService = taskExecutorService;
        this.dependencyCheckerService = dependencyCheckerService;
        this.objectMapper = objectMapper;
        this.taskExecutionExecutor = taskExecutionExecutor;
        this.dispatchExecutor = dispatchExecutor;
        this.workerId = "worker-" + UUID.randomUUID().toString().substring(0, 8);
        logger.info("Worker 启动, workerId: {}", workerId);
    }

    /**
     * 恢复兜底：拾取应用重启、跨节点通知缺失等遗留实例。
     * 手动和 Quartz 到点触发的正常路径在事务提交后直接尝试派发。
     */
    @Scheduled(fixedDelay = 5000)
    public void processPendingTasks() {
        if (!workerEnabled || stopping) {
            return;
        }
        int processed = 0;
        int pageIndex = 0;
        java.util.Map<Long, Integer> processedPerTenant = new java.util.HashMap<>();
        try {
            while (processed < MAX_TASKS_PER_CYCLE) {
                LocalDateTime now = LocalDateTime.now();
                Page<SchedulingTaskInstance> page = taskInstanceRepository
                        .findPendingReadyForExecution("PENDING", now, now, PageRequest.of(pageIndex, TASK_PAGE_SIZE));

                if (!page.hasContent()) {
                    break;
                }

                for (SchedulingTaskInstance instance : page.getContent()) {
                    if (processed >= MAX_TASKS_PER_CYCLE) {
                        return;
                    }

                    Long tenantId = instance.getTenantId() != null ? instance.getTenantId() : 0L;
                    int usedForTenant = processedPerTenant.getOrDefault(tenantId, 0);
                    if (usedForTenant >= maxTasksPerTenantPerCycle) {
                        logger.debug("本轮已为租户 {} 处理 {} 个任务，超过上限 {}，跳过实例 {}",
                                tenantId, usedForTenant, maxTasksPerTenantPerCycle, instance.getId());
                        continue;
                    }

                    if (!dependencyCheckerService.checkDependencies(instance)) {
                        logger.debug("任务实例 {} 的依赖未满足，跳过", instance.getId());
                        continue;
                    }

                    try {
                        if (reserveAndDispatch(instance)) {
                            processed++;
                            processedPerTenant.put(tenantId, usedForTenant + 1);
                        }
                    } catch (Exception failure) {
                        logger.warn("任务实例 {} 派发失败，本轮继续处理其他实例", instance.getId(), failure);
                    }
                }

                if (!page.hasNext()) {
                    break;
                }
                pageIndex++;
            }

            if (processed > 0) {
                logger.info("本轮执行任务 {} 个", processed);
            }
        } catch (Exception e) {
            logger.error("处理待处理任务失败", e);
        }
    }

    /** 提交后立即尝试本节点抢占；跨节点竞争仍由数据库原子预留保证。 */
    public void dispatchReadyInstance(Long instanceId) {
        if (!workerEnabled || stopping || instanceId == null) return;
        taskInstanceRepository.findById(instanceId).ifPresent(instance -> {
            if (!"TASK".equals(instance.getNodeType()) || !"PENDING".equals(instance.getStatus())
                    || instance.getScheduledAt() == null || instance.getScheduledAt().isAfter(LocalDateTime.now())
                    || (instance.getNextRetryAt() != null && instance.getNextRetryAt().isAfter(LocalDateTime.now()))
                    || !dependencyCheckerService.checkDependencies(instance)) return;
            reserveAndDispatch(instance);
        });
    }

    private boolean reserveAndDispatch(SchedulingTaskInstance instance) {
        var observed=dispatchDiagnostics.observe(instance);
        if(observed.isEmpty() || !observed.get().ready())return false;
        try {
            if(!self.reserveTask(instance))return false;
        } catch(RuntimeException failure) {
            int changed=dispatchDiagnostics.failed(observed.get(),failure);
            logger.warn("派发技术协调已记录, instanceId={}, attempt={}, reason={}, diagnosticChanged={}, errorType={}",
                instance.getId(),instance.getAttemptNo(),SchedulingDispatchDiagnostics.reason(observed.get(),failure),changed,failure.getClass().getSimpleName());
            return false;
        }
        dispatchTask(instance);return true;
    }

    /** 任务链控制节点推进后，立即拾取本轮已就绪的业务节点。 */
    public void dispatchReadyChain(Long runId) {
        if (!workerEnabled || stopping || runId == null) return;
        taskInstanceRepository.findByChainRunId(runId).stream()
                .filter(instance -> "TASK".equals(instance.getNodeType()))
                .forEach(instance -> dispatchReadyInstance(instance.getId()));
    }

    /** Observation only: thread-pool headroom is not a reservation or a global concurrency limit. */
    public java.util.Map<String, Object> runtimeSnapshot() {
        return java.util.Map.of("workerId", workerId, "enabled", workerEnabled,
                "accepting", workerEnabled && !stopping,
                "executionPool", poolSnapshot(taskExecutionExecutor),
                "dispatchPool", poolSnapshot(dispatchExecutor));
    }

    static java.util.Map<String, Object> poolSnapshot(java.util.concurrent.ExecutorService executor) {
        if (!(executor instanceof java.util.concurrent.ThreadPoolExecutor pool)) {
            return java.util.Map.of("available", false);
        }
        return java.util.Map.of("available", true, "core", pool.getCorePoolSize(),
                "max", pool.getMaximumPoolSize(), "active", pool.getActiveCount(),
                "queued", pool.getQueue().size(), "queueRemaining", pool.getQueue().remainingCapacity(),
                "shutdown", pool.isShutdown(), "rejectionPolicy", pool.getRejectedExecutionHandler().getClass().getSimpleName());
    }

    private void dispatchTask(SchedulingTaskInstance instance) {
        dispatchExecutor.execute(() -> {
            try {
                self.executeTask(instance);
            } catch (Exception e) {
                logger.error("Worker {} 异步派发任务失败, instanceId: {}", workerId, instance.getId(), e);
            }
        });
    }

    /** 僵尸任务回收：每 30 秒将超时未完成的 RESERVED/RUNNING 置为 PENDING、清空锁，并设 scheduledAt=now 以便立即重排 */
    @Scheduled(fixedDelay = 30000)
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public void recoverZombieTasks() {
        if (!workerEnabled) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime threshold = now.minusSeconds(lockTimeoutSec);
        int n = taskInstanceRepository.recoverZombies(ZOMBIE_RECOVERY_STATUSES, threshold, now);
        if (n > 0) {
            logger.warn("僵尸任务回收: 将 {} 个超时实例置为 PENDING 并重排 (lock_time < {})", n, threshold);
        }
    }

    /** RUNNING 期间会持续刷新 lockTime，超时未刷新可视为僵尸实例。 */
    private static final Set<String> ZOMBIE_RECOVERY_STATUSES = Set.of("RESERVED", "RUNNING");

    /**
     * 抢占任务（原子操作）。
     * REQUIRES_NEW 确保在定时线程中调用时始终开启新事务，使 @Modifying 的 reserveTaskInstance 在事务内执行，避免 TransactionRequiredException。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public boolean reserveTask(SchedulingTaskInstance instance) {
        if (!workerEnabled || stopping) {
            return false;
        }
        if(!dispatchDiagnostics.lockAndAllow(instance))return false;
        instanceAuthorization.authorize(instance,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.DISPATCH);
        if (runControl != null && !runControl.lockAndAllowDispatch(instance.getChainRunId(), instance.getTenantId())) {
            return false;
        }
        // Serialize reservations per task across Workers; this does not hold a lock during execution.
        taskRepository.lockForDispatch(instance.getTaskId(), instance.getTenantId());
        LocalDateTime now = LocalDateTime.now();
        String concurrencyPolicy = resolveConcurrencyPolicy(instance);
        SchedulingTaskExecutionSnapshot snapshot = readExecutionSnapshot(instance);
        String blockStrategy = snapshot != null && snapshot.getTask() != null
                ? snapshot.getTask().getBlockStrategy() : null;
        if("COVER".equals(blockStrategy)&&"SINGLETON".equals(concurrencyPolicy))coverCoordinator.beforeReservation(instance);
        if (taskExecutionGuard != null && taskExecutionGuard.blocked(instance,
                blockStrategy == null ? "WAIT" : blockStrategy, concurrencyPolicy)) return false;
        if (workerRoutingService != null && !workerRoutingService.accepts(instance, workerId, snapshot)) return false;
        // Old snapshots deliberately retain historical WAIT semantics; never reload a changed policy.
        if ("DISCARD".equals(blockStrategy) && "SINGLETON".equals(concurrencyPolicy)
                && taskInstanceRepository.discardBlockedSingleton(instance.getId(), instance.getTenantId()) > 0) {
            SchedulingTaskHistory history = new SchedulingTaskHistory();
            history.setTaskInstanceId(instance.getId());
            history.setTaskId(instance.getTaskId());
            history.setTenantId(instance.getTenantId());
            history.setChainId(instance.getChainId());
            history.setChainRunId(instance.getChainRunId());
            history.setNodeCode(instance.getNodeCode());
            history.setAttemptNo(instance.getAttemptNo());
            history.setStatus("FAILED");
            history.setStartTime(now);
            history.setEndTime(now);
            history.setDurationMs(0L);
            history.setWorkerId(workerId);
            history.setErrorMessage("BLOCK_DISCARDED: 同一任务正在执行，本次调度已丢弃；不自动重试");
            taskHistoryRepository.save(history);
            return false;
        }
        int updated;
        switch (concurrencyPolicy) {
            case "SEQUENTIAL":
                if (instance.getChainRunId() == null || !StringUtils.hasText(instance.getNodeCode())) {
                    updated = taskInstanceRepository.reserveTaskInstance(
                            instance.getId(), "RESERVED", workerId, now);
                } else {
                    updated = taskInstanceRepository.reserveSequentialTaskInstance(
                            instance.getId(),
                            "RESERVED",
                            workerId,
                            now,
                            instance.getChainRunId(),
                            instance.getNodeCode());
                }
                break;
            case "SINGLETON":
                updated = taskInstanceRepository.reserveSingletonTaskInstance(
                        instance.getId(),
                        "RESERVED",
                        workerId,
                        now,
                        instance.getTaskId());
                break;
            case "KEYED":
                String concurrencyKey = resolveConcurrencyKey(instance);
                if (!StringUtils.hasText(concurrencyKey)) {
                    updated = taskInstanceRepository.reserveTaskInstance(
                            instance.getId(), "RESERVED", workerId, now);
                } else {
                    updated = taskInstanceRepository.reserveKeyedTaskInstance(
                            instance.getId(),
                            "RESERVED",
                            workerId,
                            now,
                            instance.getTaskId(),
                            concurrencyKey);
                }
                break;
            case "PARALLEL":
            default:
                updated = taskInstanceRepository.reserveTaskInstance(
                        instance.getId(), "RESERVED", workerId, now);
                break;
        }
        
        if (updated > 0) {
            instanceAuthorization.claim(instance,workerId);
            if (workerRoutingService != null) workerRoutingService.recordReservation(instance, workerId);
            logger.info("Worker {} 抢占任务成功, instanceId: {}, policy: {}", workerId, instance.getId(), concurrencyPolicy);
            return true;
        } else {
            logger.debug("Worker {} 抢占任务失败（可能并发策略限制或已被其他 Worker 抢占）, instanceId: {}, policy: {}",
                    workerId, instance.getId(), concurrencyPolicy);
            return false;
        }
    }

    private String resolveConcurrencyPolicy(SchedulingTaskInstance instance) {
        SchedulingTaskExecutionSnapshot snapshot = readExecutionSnapshot(instance);
        SchedulingTaskExecutionSnapshot.TaskSnapshot taskSnapshot = snapshot != null ? snapshot.getTask() : null;
        String policy = taskSnapshot != null ? taskSnapshot.getConcurrencyPolicy() : null;
        if (!StringUtils.hasText(policy)) {
            SchedulingTask task = findTask(instance);
            policy = task != null ? task.getConcurrencyPolicy() : null;
        }
        if (!StringUtils.hasText(policy)) {
            policy = "PARALLEL";
        }
        return policy.toUpperCase();
    }

    private String resolveConcurrencyKey(SchedulingTaskInstance instance) {
        if (StringUtils.hasText(instance.getConcurrencyKey())) {
            return instance.getConcurrencyKey();
        }
        if (instance.getNodeCode() != null && instance.getChainVersionId() != null) {
            Optional<SchedulingChainNode> chainTask = findChainTaskInRuntimeTenant(
                    instance.getChainVersionId(), instance.getNodeCode(), instance.getTenantId());
            return chainTask
                    .map(task -> {
                        if (task.getParallelGroup() != null && !task.getParallelGroup().isBlank()) {
                            return task.getParallelGroup();
                        }
                        return instance.getNodeCode();
                    })
                    .orElse(instance.getNodeCode());
        }
        return "TASK-" + instance.getTaskId();
    }

    /**
     * 执行任务
     */
    public void executeTask(SchedulingTaskInstance instance) {
        Span dispatch = tracer == null ? null : TaskTrace.execution(tracer, instance.getOriginTraceparent())
                .name("scheduling.task.dispatch")
                .tag("scheduling.instance.id", String.valueOf(instance.getId()))
                .tag("scheduling.attempt", String.valueOf(instance.getAttemptNo()))
                .start();
        try (var scope = dispatch == null ? null : tracer.withSpan(dispatch)) {
            executeTask(instance, dispatch);
        } catch (RuntimeException failure) {
            if (dispatch != null) dispatch.error(failure);
            throw failure;
        } finally {
            if (dispatch != null) dispatch.end();
        }
    }

    @Autowired(required = false)
    private Tracer tracer;

    private void executeTask(SchedulingTaskInstance instance, Span dispatch) {
        logger.info("Worker {} 开始执行任务, instanceId: {}", workerId, instance.getId());
        RunningTaskState runningTaskState = self.markTaskRunning(instance);
        if (runningTaskState == null) {
            return;
        }

        SchedulingTaskInstance runningInstance = runningTaskState.instance();
        SchedulingTaskHistory history = runningTaskState.history();
        LocalDateTime startTime = history.getStartTime() != null ? history.getStartTime() : LocalDateTime.now();
        SchedulingExecutionContext executionContext = buildExecutionContext(runningInstance);

        try {
            int timeoutSec = getTimeoutSec(runningInstance);
            Future<TaskExecutorService.TaskExecutionResult> future = submitWithExecutionContext(
                    executionContext,
                    runningInstance,
                    () -> {
                        try (var scope = dispatch == null ? null : tracer.withSpan(dispatch)) {
                            return taskExecutorService.execute(executionContext, runningInstance);
                        }
                    });
            TaskExecutorService.TaskExecutionResult result = awaitTaskResult(future, runningInstance, timeoutSec);
            if (result.isPending() || (handlerExecutions != null && handlerExecutions.pending(runningInstance))) return;
            LocalDateTime endTime = LocalDateTime.now();
            long durationMs = java.time.Duration.between(startTime, endTime).toMillis();

            if (isCancellationRequested(runningInstance.getId(), runningInstance.getTenantId())) {
                self.markTaskCancelled(runningInstance, history.getId(), endTime, durationMs);
                logger.info("Worker {} 任务已取消，跳过完成态回写, instanceId: {}", workerId, runningInstance.getId());
                return;
            }

            if (result.isSuccess()) {
                SchedulingTaskInstance completedInstance = self.markTaskSuccess(
                        runningInstance,
                        history.getId(),
                        result,
                        endTime,
                        durationMs);
                logger.info("Worker {} 任务执行成功, instanceId: {}, 耗时: {}ms", 
                        workerId, runningInstance.getId(), durationMs);
                if (completedInstance != null) {
                    scheduleDownstreamTasks(completedInstance);
                }
            } else {
                self.handleTaskFailure(runningInstance, history.getId(), result, endTime, durationMs);
            }
        } catch (Exception e) {
            if (dispatch != null) dispatch.error(e);
            if (handlerExecutions != null && handlerExecutions.pending(runningInstance)) return;
            logger.error("Worker {} 任务执行异常, instanceId: {}", workerId, runningInstance.getId(), e);
            LocalDateTime endTime = LocalDateTime.now();
            long durationMs = java.time.Duration.between(startTime, endTime).toMillis();
            if (isCancellationRequested(runningInstance.getId(), runningInstance.getTenantId())) {
                self.markTaskCancelled(runningInstance, history.getId(), endTime, durationMs);
                return;
            }
            self.handleTaskFailure(runningInstance, history.getId(),
                    TaskExecutorService.TaskExecutionResult.failure(
                            SchedulingErrorSanitizer.sanitizeForPersistence(e.getMessage()), e),
                    endTime, durationMs);
        }
    }

    @Autowired(required = false)
    private HandlerExecutionService handlerExecutions;

    /** Called inside the ledger's transaction and row lock; all result effects commit together. */
    public void completeHandler(SchedulingTaskInstance instance, Long historyId, JobHandler.Observation observation) {
        var end = LocalDateTime.now();
        var history = findTaskHistoryInRuntimeTenant(historyId, instance.getTenantId()).orElseThrow();
        long duration = java.time.Duration.between(history.getStartTime(), end).toMillis();
        if (isCancellationRequested(instance.getId(),instance.getTenantId()) || observation.phase() == JobHandler.Phase.CANCELLED) {
            markTaskCancelled(instance,historyId,end,duration);
        } else if (observation.phase() == JobHandler.Phase.SUCCESS) {
            var completed = markTaskSuccess(instance,historyId,TaskExecutorService.TaskExecutionResult.success(observation.result()),end,duration);
            if (completed != null) scheduleDownstreamTasks(completed);
        } else {
            handleTaskFailure(instance,historyId,TaskExecutorService.TaskExecutionResult.failure(observation.errorCode(),null),end,duration);
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public RunningTaskState markTaskRunning(SchedulingTaskInstance instance) {
        instanceAuthorization.require(instance,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.START);
        boolean dispatchAllowed = runControl == null
                || runControl.lockAndAllowDispatch(instance.getChainRunId(), instance.getTenantId());
        SchedulingTaskInstance latest = findTaskInstance(instance.getId(), instance.getTenantId()).orElse(null);
        if (latest == null) {
            logger.warn("任务实例已不存在，跳过执行, instanceId: {}", instance.getId());
            return null;
        }
        if (!dispatchAllowed) {
            if ("RESERVED".equals(latest.getStatus()) && workerId.equals(latest.getLockedBy())) {
                latest.setStatus("PENDING");
                latest.setLockedBy(null);
                latest.setLockTime(null);
                taskInstanceRepository.save(latest);
            }
            return null;
        }

        String status = latest.getStatus();
        if (!"PENDING".equals(status) && !"RESERVED".equals(status)) {
            logger.warn("任务实例状态已变更为 {}，跳过执行, instanceId: {}", status, instance.getId());
            return null;
        }

        latest.setStatus("RUNNING");
        latest.setExecutionLease(instance.getExecutionLease());
        latest.setErrorMessage(null);
        latest.setLockedBy(workerId);
        latest.setLockTime(LocalDateTime.now());
        latest = taskInstanceRepository.save(latest);

        SchedulingTaskHistory history = new SchedulingTaskHistory();
        history.setTaskInstanceId(latest.getId());
        history.setChainRunId(latest.getChainRunId());
        history.setChainId(latest.getChainId());
        history.setNodeCode(latest.getNodeCode());
        history.setTaskId(latest.getTaskId());
        history.setTenantId(latest.getTenantId());
        history.setAttemptNo(latest.getAttemptNo());
        history.setStatus("RUNNING");
        history.setStartTime(LocalDateTime.now());
        history.setParams(latest.getParams());
        history.setWorkerId(workerId);
        history = taskHistoryRepository.save(history);
        executionEvent(latest,"DISPATCHED","Worker: " + workerId);
        return new RunningTaskState(latest, history);
    }

    private SchedulingExecutionContext buildExecutionContext(SchedulingTaskInstance instance) {
        return com.tiny.platform.infrastructure.scheduling.delegation.NativeInvocationBinding.context(instance,SchedulingExecutionContext.builder().executionTenantId(instance.getTenantId()).chainId(instance.getChainId()).chainRunId(instance.getChainRunId()).chainVersionId(instance.getChainVersionId()).build());
    }

    private SchedulingTask findTask(SchedulingTaskInstance instance) {
        if (instance.getTenantId() != null) {
            return taskRepository.findByIdAndTenantId(instance.getTaskId(), instance.getTenantId()).orElse(null);
        }
        return taskRepository.findById(instance.getTaskId())
                .filter(task -> task.getTenantId() == null)
                .orElse(null);
    }

    private SchedulingTaskType findTaskType(Long taskTypeId, Long tenantId) {
        if (taskTypeId == null) {
            return null;
        }
        if (tenantId != null) {
            return taskTypeRepository.findByIdAndTenantId(taskTypeId, tenantId).orElse(null);
        }
        return taskTypeRepository.findById(taskTypeId)
                .filter(taskType -> taskType.getTenantId() == null)
                .orElse(null);
    }

    private Optional<SchedulingChainNode> findChainTaskInRuntimeTenant(Long chainVersionId, String nodeCode, Long tenantId) {
        if (tenantId != null) {
            return chainTaskRepository.findByChainVersionIdAndNodeCodeAndTenantId(chainVersionId, nodeCode, tenantId);
        }
        return chainTaskRepository.findByChainVersionIdAndNodeCode(chainVersionId, nodeCode)
                .filter(chainTask -> chainTask.getTenantId() == null);
    }

    private List<SchedulingChainNode> findChainTasksInRuntimeTenant(Long chainVersionId, Long tenantId) {
        if (tenantId != null) {
            return chainTaskRepository.findByChainVersionIdAndTenantId(chainVersionId, tenantId);
        }
        return chainTaskRepository.findByChainVersionId(chainVersionId).stream()
                .filter(chainTask -> chainTask.getTenantId() == null)
                .toList();
    }

    private Optional<SchedulingTaskHistory> findTaskHistoryInRuntimeTenant(Long historyId, Long tenantId) {
        if (tenantId != null) {
            return taskHistoryRepository.findByIdAndTenantId(historyId, tenantId);
        }
        return taskHistoryRepository.findById(historyId)
                .filter(history -> history.getTenantId() == null);
    }

    private SchedulingTaskExecutionSnapshot readExecutionSnapshot(SchedulingTaskInstance instance) {
        if (!StringUtils.hasText(instance.getExecutionSnapshot())) {
            throw SchedulingExceptions.validation("任务实例缺少持久执行快照: %s",instance.getId());
        }
        try {
            var snapshot=com.tiny.platform.infrastructure.scheduling.delegation.NativeExecutionSnapshotCodec.read(instance.getExecutionSnapshot(),instance.getTaskId());
            if (snapshot==null || snapshot.getTask()==null || snapshot.getTaskType()==null
                    || !java.util.Objects.equals(snapshot.getTask().getTaskId(),instance.getTaskId())
                    || !StringUtils.hasText(snapshot.getTaskType().getExecutor()))
                throw SchedulingExceptions.validation("任务实例执行快照不完整: %s",instance.getId());
            return snapshot;
        } catch (Exception e) {
            throw SchedulingExceptions.validation("任务实例执行快照损坏: %s", instance.getId());
        }
    }

    private ExecutionTaskConfig resolveTaskConfig(SchedulingTaskInstance instance) {
        SchedulingTaskExecutionSnapshot snapshot = readExecutionSnapshot(instance);
        SchedulingTaskExecutionSnapshot.TaskSnapshot taskSnapshot = snapshot != null ? snapshot.getTask() : null;
        if (taskSnapshot != null) {
            return new ExecutionTaskConfig(
                    taskSnapshot.getTaskTypeId(),
                    taskSnapshot.getParams(),
                    taskSnapshot.getTimeoutSec(),
                    taskSnapshot.getMaxRetry(),
                    taskSnapshot.getRetryPolicy());
        }

        throw SchedulingExceptions.validation("任务实例缺少原生任务快照: %s",instance.getId());
    }

    private ExecutionTaskTypeConfig resolveTaskTypeConfig(
            SchedulingTaskInstance instance,
            ExecutionTaskConfig taskConfig) {
        SchedulingTaskExecutionSnapshot snapshot = readExecutionSnapshot(instance);
        SchedulingTaskExecutionSnapshot.TaskTypeSnapshot taskTypeSnapshot = snapshot != null ? snapshot.getTaskType() : null;
        if (taskTypeSnapshot != null) {
            return new ExecutionTaskTypeConfig(
                    taskTypeSnapshot.getDefaultTimeoutSec(),
                    taskTypeSnapshot.getDefaultMaxRetry());
        }

        throw SchedulingExceptions.validation("任务实例缺少原生执行器快照: %s",instance.getId());
    }

    private Optional<SchedulingTaskInstance> findTaskInstance(Long instanceId, Long tenantId) {
        if (tenantId != null) {
            return taskInstanceRepository.findByIdAndTenantId(instanceId, tenantId);
        }
        return taskInstanceRepository.findById(instanceId)
                .filter(instance -> instance.getTenantId() == null);
    }

    private Optional<SchedulingChainRun> findChainRun(Long chainRunId, Long tenantId) {
        if (chainRunId == null) {
            return Optional.empty();
        }
        if (tenantId != null) {
            return chainRunRepository.findByIdAndTenantId(chainRunId, tenantId);
        }
        return chainRunRepository.findById(chainRunId)
                .filter(run -> run.getTenantId() == null);
    }

    private <T> Future<T> submitWithExecutionContext(
            SchedulingExecutionContext executionContext,
            SchedulingTaskInstance instance,
            Callable<T> callable) {
        Long previousTenantId = TenantContext.getActiveTenantId();
        String previousTenantSource = TenantContext.getTenantSource();
        try {
            applyExecutionContextTenant(executionContext);
            if (taskExecutionGuard == null) return taskExecutionExecutor.submit(callable);
            taskExecutionGuard.active(instance, true);
            var tracked = new ExitConfirmedTask<T>(callable, () -> taskExecutionGuard.active(instance, false));
            try { taskExecutionExecutor.execute(tracked); }
            catch (RuntimeException e) { taskExecutionGuard.active(instance, false); throw e; }
            return tracked;
        } finally {
            restoreTenantContext(previousTenantId, previousTenantSource);
        }
    }

    private TaskExecutorService.TaskExecutionResult awaitTaskResult(
            Future<TaskExecutorService.TaskExecutionResult> future,
            SchedulingTaskInstance instance,
            int timeoutSec) throws Exception {
        long heartbeatIntervalMillis = Math.min(1000, resolveHeartbeatIntervalMillis());
        long deadlineNanos = timeoutSec > 0
                ? System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSec)
                : Long.MAX_VALUE;

        while (true) {
            long waitMillis = heartbeatIntervalMillis;
            if (timeoutSec > 0) {
                long remainingNanos = deadlineNanos - System.nanoTime();
                if (remainingNanos <= 0) {
                    future.cancel(true);
                    return timeoutResult(instance.getId(), timeoutSec);
                }
                waitMillis = Math.max(1L, Math.min(heartbeatIntervalMillis, TimeUnit.NANOSECONDS.toMillis(remainingNanos)));
            }

            try {
                return future.get(waitMillis, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                if (taskExecutionGuard != null && taskExecutionGuard.coverRequested(instance)) {
                    future.cancel(true);
                    if (handlerExecutions != null && handlerExecutions.pending(instance)) return TaskExecutorService.TaskExecutionResult.pending();
                    // Future cancellation is not execution termination. Retain RUNNING and heartbeat until exit acknowledgement.
                    while (taskExecutionGuard.active(instance)) {
                        self.touchTaskHeartbeat(instance);
                        Thread.sleep(250);
                    }
                    return cancelledResult();
                }
                if (isCancellationRequested(instance.getId(), instance.getTenantId())) {
                    future.cancel(true);
                    return cancelledResult();
                }
                self.touchTaskHeartbeat(instance);
                if (timeoutSec > 0 && System.nanoTime() >= deadlineNanos) {
                    future.cancel(true);
                    return timeoutResult(instance.getId(), timeoutSec);
                }
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof Exception exception) {
                    throw exception;
                }
                throw SchedulingExceptions.systemError("任务执行异常", cause);
            } catch (RuntimeException e) {
                future.cancel(true);
                throw e;
            }
        }
    }

    private long resolveHeartbeatIntervalMillis() {
        int heartbeatSec = Math.max(1, Math.min(30, Math.max(1, lockTimeoutSec / 3)));
        return TimeUnit.SECONDS.toMillis(heartbeatSec);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public void touchTaskHeartbeat(SchedulingTaskInstance instance) {
        instanceAuthorization.checkpoint(instance);
        if(handlerExecutions!=null)handlerExecutions.synchronizeLease(instance);
        findTaskInstance(instance.getId(), instance.getTenantId()).ifPresent(latest -> {
            if ("RUNNING".equals(latest.getStatus()) || "RESERVED".equals(latest.getStatus())) {
                latest.setLockTime(LocalDateTime.now());
                taskInstanceRepository.save(latest);
            }
        });
    }

    private boolean isCancellationRequested(Long instanceId, Long tenantId) {
        return findTaskInstance(instanceId, tenantId)
                .map(latest -> "CANCELLED".equals(latest.getStatus())
                        || (taskExecutionGuard != null && taskExecutionGuard.coverRequested(latest)))
                .orElse(false);
    }

    private TaskExecutorService.TaskExecutionResult timeoutResult(Long instanceId, int timeoutSec) {
        logger.warn("Worker {} 任务执行超时, instanceId: {}, 超时时间: {}秒",
                workerId, instanceId, timeoutSec);
        String timeoutMsg = "TIMEOUT: 任务执行超时（超过 " + timeoutSec + " 秒）";
        return TaskExecutorService.TaskExecutionResult.failure(
                timeoutMsg,
                new TimeoutException("任务执行超时"));
    }

    private TaskExecutorService.TaskExecutionResult cancelledResult() {
        return TaskExecutorService.TaskExecutionResult.failure(
                "CANCELLED: 任务已取消",
                new CancellationException("任务已取消"));
    }

    private void applyExecutionContextTenant(SchedulingExecutionContext executionContext) {
        TenantContext.clear();
        if (executionContext != null && executionContext.getExecutionTenantId() != null) {
            TenantContext.setActiveTenantId(executionContext.getExecutionTenantId());
            TenantContext.setTenantSource(TenantContext.SOURCE_UNKNOWN);
        }
    }

    private void restoreTenantContext(Long previousTenantId, String previousTenantSource) {
        TenantContext.clear();
        if (previousTenantId != null) {
            TenantContext.setActiveTenantId(previousTenantId);
        }
        if (previousTenantSource != null) {
            TenantContext.setTenantSource(previousTenantSource);
        }
    }

    /**
     * 处理任务失败
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public void handleTaskFailure(
            SchedulingTaskInstance instance,
            Long historyId,
            TaskExecutorService.TaskExecutionResult result,
            LocalDateTime endTime,
        long durationMs) {
        instanceAuthorization.require(instance,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.FINAL_COMMIT);
        finalCommitFence(instance,true);
        SchedulingTaskInstance latest = findTaskInstance(instance.getId(), instance.getTenantId()).orElse(null);
        SchedulingTaskHistory history = findTaskHistoryInRuntimeTenant(historyId, instance.getTenantId()).orElse(null);
        if (latest == null) {
            return;
        }
        if ("CANCELLED".equals(latest.getStatus())) {
            finalizeCancelled(latest, history, endTime, durationMs);
            return;
        }

        // 从任务定义中获取最大重试次数
        int maxRetry = getMaxRetry(latest);
        int currentAttempt = latest.getAttemptNo();
        executionEvent(latest,"ATTEMPT_FAILED",result.getErrorMessage());

        // attemptNo 从 1 开始；maxRetry 表示首次执行之外的重试次数。
        if (currentAttempt <= maxRetry) {
            executionEvent(latest,"RETRY_SCHEDULED","下一次尝试: " + (currentAttempt + 1));
            // 可以重试：按 retryPolicy 计算延迟，并同步 scheduledAt 使 Worker 只在到点后拾取
            int retryDelaySec = resolveRetryDelaySec(latest);
            LocalDateTime nextRetryAt = LocalDateTime.now().plusSeconds(retryDelaySec);
            latest.setStatus("PENDING");
            latest.setAttemptNo(currentAttempt + 1);
            latest.setNextRetryAt(nextRetryAt);
            latest.setScheduledAt(nextRetryAt);
            latest.setLockedBy(null);
            latest.setLockTime(null);
            latest.setResult(null);
            latest.setErrorMessage(null);
            taskInstanceRepository.save(latest);

            if (history != null) {
                history.setStatus("FAILED");
                history.setEndTime(endTime);
                history.setDurationMs(durationMs);
                history.setErrorMessage(result.getErrorMessage());
                taskHistoryRepository.save(history);
            }

            logger.info("Worker {} 任务执行失败，将重试, instanceId: {}, 当前尝试: {}/{}", 
                    workerId, latest.getId(), currentAttempt, maxRetry);
        } else {
            // 达到最大重试次数，标记为失败
            latest.setStatus("FAILED");
            latest.setResult(null);
            latest.setErrorMessage(result.getErrorMessage());
            latest.setLockedBy(null);
            latest.setLockTime(null);
            taskInstanceRepository.save(latest);

            if (history != null) {
                history.setStatus("FAILED");
                history.setEndTime(endTime);
                history.setDurationMs(durationMs);
                history.setErrorMessage(result.getErrorMessage());
                if (result.getException() != null) {
                    history.setStackTrace(getStackTrace(result.getException()));
                }
                taskHistoryRepository.save(history);
            }

            logger.error("Worker {} 任务执行失败，已达最大重试次数, instanceId: {}", 
                    workerId, latest.getId());
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public SchedulingTaskInstance markTaskSuccess(
            SchedulingTaskInstance instance,
            Long historyId,
            TaskExecutorService.TaskExecutionResult result,
        LocalDateTime endTime,
        long durationMs) {
        instanceAuthorization.require(instance,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.FINAL_COMMIT);
        finalCommitFence(instance,false);
        SchedulingTaskInstance latest = findTaskInstance(instance.getId(), instance.getTenantId()).orElse(null);
        SchedulingTaskHistory history = findTaskHistoryInRuntimeTenant(historyId, instance.getTenantId()).orElse(null);
        if (latest == null) {
            return null;
        }
        if ("CANCELLED".equals(latest.getStatus())) {
            finalizeCancelled(latest, history, endTime, durationMs);
            return null;
        }

        latest.setStatus("SUCCESS");
        executionEvent(latest,"COMPLETED","业务成功，结束确认完成");
        latest.setResult(serializeResult(result.getResult()));
        latest.setErrorMessage(null);
        latest.setLockedBy(null);
        latest.setLockTime(null);
        latest.setExecutionLease(instance.getExecutionLease());
        latest = taskInstanceRepository.save(latest);

        if (history != null) {
            history.setStatus("SUCCESS");
            history.setEndTime(endTime);
            history.setDurationMs(durationMs);
            history.setResult(serializeResult(result.getResult()));
            taskHistoryRepository.save(history);
        }
        return latest;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public void markTaskCancelled(
            SchedulingTaskInstance instance,
        Long historyId,
        LocalDateTime endTime,
        long durationMs) {
        instanceAuthorization.require(instance,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.FINAL_COMMIT);
        finalCommitFence(instance,true);
        SchedulingTaskInstance latest = findTaskInstance(instance.getId(), instance.getTenantId()).orElse(null);
        SchedulingTaskHistory history = findTaskHistoryInRuntimeTenant(historyId, instance.getTenantId()).orElse(null);
        finalizeCancelled(latest, history, endTime, durationMs);
    }

    private void finalizeCancelled(
            SchedulingTaskInstance latest,
            SchedulingTaskHistory history,
            LocalDateTime endTime,
            long durationMs) {
        if (latest != null) {
            latest.setStatus("CANCELLED");
            executionEvent(latest,"CANCELLED","执行已取消");
            latest.setResult(null);
            latest.setLockedBy(null);
            latest.setLockTime(null);
            taskInstanceRepository.save(latest);
        }
        if (history != null) {
            history.setStatus("CANCELLED");
            if (latest != null && latest.isCoverRequested()) {
                history.setErrorMessage("COVER_CANCELLED: 旧执行已退出，被后续调度覆盖");
            }
            history.setEndTime(endTime);
            history.setDurationMs(durationMs);
            taskHistoryRepository.save(history);
        }
    }

    /**
     * 调度下游任务：仅按边查出下游节点编码，再只加载这些节点的 PENDING 实例。
     */
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public void scheduleDownstreamTasks(SchedulingTaskInstance completedInstance) {
        instanceAuthorization.require(completedInstance,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.DOWNSTREAM);
        finalCommitFence(completedInstance,true);
        if (completedInstance.getChainRunId() == null) {
            return; // 独立任务不触发任何任务链或其他任务。
        }
        List<String> downstreamNodeCodes = chainEdgeRepository
                .findByChainVersionIdAndFromNodeCode(completedInstance.getChainVersionId(), completedInstance.getNodeCode())
                .stream()
                .map(edge -> edge.getToNodeCode())
                .toList();
        if (!downstreamNodeCodes.isEmpty()) {
            List<SchedulingTaskInstance> downstreamInstances = taskInstanceRepository
                    .findByChainRunIdAndNodeCodeInAndStatusAndScheduledAtIsNull(
                            completedInstance.getChainRunId(), downstreamNodeCodes, "PENDING");
            LocalDateTime now = LocalDateTime.now();
            for (SchedulingTaskInstance downstream : downstreamInstances) {
                if (dependencyCheckerService.checkDependencies(downstream)) {
                    downstream.setScheduledAt(now);
                    taskInstanceRepository.save(downstream);
                    logger.info("节点 {} 完成，调度下游节点 {}, taskInstanceId: {}",
                            completedInstance.getNodeCode(), downstream.getNodeCode(), downstream.getId());
                }
            }
        }
        wakeChainAfterCommit(completedInstance.getChainRunId());
    }

    private void finalCommitFence(SchedulingTaskInstance instance,boolean release) {
        org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
            new org.springframework.transaction.support.TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    taskInstanceRepository.flush();taskHistoryRepository.flush();
                    instanceAuthorization.require(instance,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.FINAL_COMMIT);
                    if(release)instanceAuthorization.relinquish(instance);
                }
            });
    }

    private void wakeChainAfterCommit(Long runId) {
        Runnable wake = () -> {
            try {
                if (chainControlRuntime != null) chainControlRuntime.advanceRun(runId);
                dispatchReadyChain(runId);
            } catch (Exception e) {
                logger.warn("下游即时派发失败，保留数据库恢复扫描: chainRunId={}", runId, e);
            }
        };
        dispatchDiagnostics.afterCommit(wake);
    }

    /**
     * 获取任务超时时间（秒）
     * 优先级：节点级 timeoutSec > 任务级 timeoutSec > 任务类型默认 timeoutSec
     */
    private int getTimeoutSec(SchedulingTaskInstance instance) {
        try {
            ExecutionTaskConfig taskConfig = resolveTaskConfig(instance);
            // 1. 尝试从节点定义中获取
            if (instance.getChainVersionId() != null && instance.getNodeCode() != null) {
                List<SchedulingChainNode> chainTasks = findChainTasksInRuntimeTenant(
                        instance.getChainVersionId(), instance.getTenantId());
                for (SchedulingChainNode chainTask : chainTasks) {
                    if (chainTask.getNodeCode().equals(instance.getNodeCode())) {
                        if (chainTask.getTimeoutSec() != null && chainTask.getTimeoutSec() > 0) {
                            return chainTask.getTimeoutSec();
                        }
                        break;
                    }
                }
            }

            // 2. 从任务快照/定义中获取
            if (taskConfig.timeoutSec() != null && taskConfig.timeoutSec() > 0) {
                return taskConfig.timeoutSec();
            }

            // 3. 从任务类型快照/定义中获取默认值
            ExecutionTaskTypeConfig taskTypeConfig = resolveTaskTypeConfig(instance, taskConfig);
            if (taskTypeConfig.defaultTimeoutSec() != null && taskTypeConfig.defaultTimeoutSec() > 0) {
                return taskTypeConfig.defaultTimeoutSec();
            }
        } catch (Exception e) {
            logger.warn("获取任务超时时间失败, instanceId: {}, 使用默认值 0（无限制）", instance.getId(), e);
        }
        
        // 默认无超时限制
        return 0;
    }

    /**
     * 序列化任务结果
     */
    private String serializeResult(Object result) {
        if (result == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(result);
        } catch (Exception e) {
            logger.warn("任务结果序列化失败，使用 toString 兜底: {}", e.getMessage());
            return result.toString();
        }
    }

    /**
     * 获取最大重试次数
     * 优先级：节点级 maxRetry > 任务级 maxRetry > 任务类型默认 maxRetry
     */
    private int getMaxRetry(SchedulingTaskInstance instance) {
        try {
            ExecutionTaskConfig taskConfig = resolveTaskConfig(instance);
            // 1. 尝试从节点定义中获取
            if (instance.getChainVersionId() != null && instance.getNodeCode() != null) {
                List<SchedulingChainNode> chainTasks = findChainTasksInRuntimeTenant(
                        instance.getChainVersionId(), instance.getTenantId());
                for (SchedulingChainNode chainTask : chainTasks) {
                    if (chainTask.getNodeCode().equals(instance.getNodeCode())) {
                        if (chainTask.getMaxRetry() != null && chainTask.getMaxRetry() > 0) {
                            return chainTask.getMaxRetry();
                        }
                        break;
                    }
                }
            }

            // 2. 从任务快照/定义中获取
            if (taskConfig.maxRetry() != null && taskConfig.maxRetry() > 0) {
                return taskConfig.maxRetry();
            }

            // 3. 从任务类型快照/定义中获取默认值
            ExecutionTaskTypeConfig taskTypeConfig = resolveTaskTypeConfig(instance, taskConfig);
            if (taskTypeConfig.defaultMaxRetry() != null && taskTypeConfig.defaultMaxRetry() > 0) {
                return taskTypeConfig.defaultMaxRetry();
            }
        } catch (Exception e) {
            logger.warn("获取最大重试次数失败, instanceId: {}, 使用默认值 0", instance.getId(), e);
        }
        
        // 默认不重试
        return 0;
    }

    /**
     * 从任务 retryPolicy（JSON）解析重试延迟秒数，支持最小字段 {"delaySec": 60}，默认 60 秒。
     */
    private int resolveRetryDelaySec(SchedulingTaskInstance instance) {
        try {
            ExecutionTaskConfig taskConfig = resolveTaskConfig(instance);
            if (!StringUtils.hasText(taskConfig.retryPolicy())) {
                return DEFAULT_RETRY_DELAY_SEC;
            }
            JsonNode node = objectMapper.readTree(taskConfig.retryPolicy());
            if (node != null && node.has("delaySec") && node.get("delaySec").isNumber()) {
                int sec = node.get("delaySec").asInt();
                return sec > 0 ? sec : DEFAULT_RETRY_DELAY_SEC;
            }
        } catch (Exception e) {
            logger.warn("解析 retryPolicy 失败, instanceId: {}, 使用默认延迟 {} 秒", instance.getId(), DEFAULT_RETRY_DELAY_SEC, e);
        }
        return DEFAULT_RETRY_DELAY_SEC;
    }

    /**
     * 获取异常堆栈
     */
    private String getStackTrace(Exception e) {
        java.io.StringWriter sw = new java.io.StringWriter();
        java.io.PrintWriter pw = new java.io.PrintWriter(sw);
        e.printStackTrace(pw);
        return sw.toString();
    }

    public record RunningTaskState(SchedulingTaskInstance instance, SchedulingTaskHistory history) {}

    private record ExecutionTaskConfig(
            Long taskTypeId,
            String params,
            Integer timeoutSec,
            Integer maxRetry,
            String retryPolicy) {}

    private record ExecutionTaskTypeConfig(
            Integer defaultTimeoutSec,
            Integer defaultMaxRetry) {}
}
