package com.tiny.platform.infrastructure.scheduling.service;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.infrastructure.scheduling.exception.SchedulingExceptions;
import com.tiny.platform.infrastructure.scheduling.security.SchedulingErrorSanitizer;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskExecutionSnapshot;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingTask;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskInstance;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskType;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingChainNode;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingTaskRepository;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingTaskTypeRepository;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingChainNodeRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import io.micrometer.tracing.Tracer;
import com.tiny.platform.tracing.TaskTrace;
import io.micrometer.tracing.Span;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Service;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;

/**
 * 任务执行器服务
 * 负责执行具体的任务
 */
@Service
@ConditionalOnProperty(prefix = "tiny.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class TaskExecutorService {
    @Autowired
    private com.tiny.platform.infrastructure.scheduling.delegation.SchedulingInstanceAuthorization instanceAuthorization;
    @Autowired
    private org.springframework.transaction.PlatformTransactionManager authorizationTransactions;
    private void authorizedBoundary(SchedulingTaskInstance instance,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage stage,Runnable action){
        var tx=new org.springframework.transaction.support.TransactionTemplate(authorizationTransactions);
        tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tx.setTimeout(5);
        tx.executeWithoutResult(status->{instanceAuthorization.require(instance,stage);action.run();});
    }
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private SchedulingExecutionLogStore executionLogs;
    @Autowired(required = false)
    private Tracer tracer;

    private static final Logger logger = LoggerFactory.getLogger(TaskExecutorService.class);

    private final SchedulingTaskRepository taskRepository;
    private final SchedulingTaskTypeRepository taskTypeRepository;
    private final SchedulingChainNodeRepository chainTaskRepository;
    private final ApplicationContext applicationContext;
    private final ObjectMapper objectMapper;
    private final JsonSchemaValidationService jsonSchemaValidationService;
    private final TaskExecutorRegistry taskExecutorRegistry;
    @Autowired(required = false)
    private HandlerExecutionService handlerExecutions;

    @Autowired
    public TaskExecutorService(
            SchedulingTaskRepository taskRepository,
            SchedulingTaskTypeRepository taskTypeRepository,
            SchedulingChainNodeRepository chainTaskRepository,
            ApplicationContext applicationContext,
            ObjectMapper objectMapper,
            JsonSchemaValidationService jsonSchemaValidationService,
            TaskExecutorRegistry taskExecutorRegistry) {
        this.taskRepository = taskRepository;
        this.taskTypeRepository = taskTypeRepository;
        this.chainTaskRepository = chainTaskRepository;
        this.applicationContext = applicationContext;
        this.objectMapper = objectMapper;
        this.jsonSchemaValidationService = jsonSchemaValidationService;
        this.taskExecutorRegistry = taskExecutorRegistry;
    }

    /**
     * 执行任务实例
     */
    public TaskExecutionResult execute(SchedulingTaskInstance instance) {
        return execute(SchedulingExecutionContext.builder()
                .executionTenantId(instance.getTenantId())
                .chainId(instance.getChainId())
                .chainRunId(instance.getChainRunId())
                .chainVersionId(instance.getChainVersionId())
                .build(), instance);
    }

    public TaskExecutionResult execute(SchedulingExecutionContext proposedContext, SchedulingTaskInstance instance) {
        final SchedulingExecutionContext executionContext=com.tiny.platform.infrastructure.scheduling.delegation.NativeInvocationBinding.context(instance,proposedContext);
        authorizedBoundary(instance,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.START,()->{});
        Span executionSpan = null;
        if (tracer != null) {
            var builder = tracer.currentSpan() == null
                    ? TaskTrace.execution(tracer, instance.getOriginTraceparent()) : tracer.spanBuilder();
            executionSpan = builder.name("scheduling.task.execute")
                    .tag("scheduling.instance.id", String.valueOf(instance.getId()))
                    .tag("scheduling.attempt", String.valueOf(instance.getAttemptNo()))
                    .start();
        }
        try (Tracer.SpanInScope scope = executionSpan == null ? null : tracer.withSpan(executionSpan)) {
            return executeInTrace(executionContext, instance, executionSpan);
        } finally {
            if (executionSpan != null) executionSpan.end();
        }
    }

    private TaskExecutionResult executeInTrace(SchedulingExecutionContext executionContext,
            SchedulingTaskInstance instance, Span executionSpan) {
        logger.info("开始执行任务实例, executionTenantId: {}, runId: {}, instanceId: {}, taskId: {}, nodeCode: {}",
                executionContext != null ? executionContext.getExecutionTenantId() : null,
                executionContext != null ? executionContext.getChainRunId() : null,
                instance.getId(), instance.getTaskId(), instance.getNodeCode());

        final Long logInstanceId = instance.getId(), logTenantId = instance.getTenantId();
        final int logAttempt = instance.getAttemptNo();
        try (var logScope = JobExecutionLog.bind(message -> {
            authorizedBoundary(instance,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.CHECKPOINT,()->{
                if (executionLogs != null) executionLogs.append(logInstanceId,logAttempt,logTenantId,"OUTPUT",message);
            });
        })) {
            Object result = runWithTenantContext(executionContext, () -> {
                Long executionTenantId = executionContext != null ? executionContext.getExecutionTenantId() : null;
                SchedulingTaskExecutionSnapshot snapshot = readExecutionSnapshot(instance);
                ExecutionTaskConfig taskConfig = resolveTaskConfig(instance, snapshot, executionTenantId);
                ExecutionTaskTypeConfig taskTypeConfig = resolveTaskTypeConfig(snapshot, taskConfig, executionTenantId);

                Map<String, Object> params = com.tiny.platform.infrastructure.scheduling.delegation.NativeInvocationBinding.params(instance);
                jsonSchemaValidationService.validate(taskTypeConfig.paramSchema(), params);

                String executor = taskTypeConfig.executor();
                if (executor == null || executor.isEmpty()) {
                    throw SchedulingExceptions.validation("任务类型未配置执行器: %s", taskConfig.taskId());
                }

                TaskExecutor executorBean = getExecutor(executor)
                        .orElseThrow(() -> SchedulingExceptions.notFound("找不到执行器: %s", executor));
                if (executionLogs != null) executionLogs.append(instance.getId(),instance.getAttemptNo(),instance.getTenantId(),
                        "EXECUTION_STARTED", "Worker 开始处理；" + SchedulingHandlerLogMessages.describe(executor));

                if (executorBean instanceof TaskExecutorRegistry.ManagedExecutor managed) {
                    if (!managed.allows(executionTenantId)) throw SchedulingExceptions.operationNotAllowed("JobHandler 不允许当前运行域");
                    if (handlerExecutions == null) throw new IllegalStateException("Managed execution lifecycle unavailable");
                    handlerExecutions.submit(instance, executionContext, executor, managed.handler(), params);
                    return ManagedPending.INSTANCE;
                }

                return executorBean.execute(executionContext, params);
            });

            if (result == ManagedPending.INSTANCE) return TaskExecutionResult.pending();
            authorizedBoundary(instance,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.FINAL_COMMIT,()->{if (executionLogs != null) executionLogs.append(instance.getId(),instance.getAttemptNo(),instance.getTenantId(),"RESULT",objectMapper.writeValueAsString(result));});
            logger.info("任务实例执行成功, instanceId: {}", instance.getId());
            return TaskExecutionResult.success(result);

        } catch (Exception e) {
            if (executionSpan != null) executionSpan.error(e);
            logger.error("任务实例执行失败, instanceId: {}", instance.getId(), e);
            return TaskExecutionResult.failure(SchedulingErrorSanitizer.sanitizeForPersistence(e.getMessage()), e);
        }
    }

    private SchedulingTask findTask(Long taskId, Long tenantId) {
        if (tenantId != null && tenantId > 0) {
            return taskRepository.findByIdAndTenantId(taskId, tenantId)
                    .orElseThrow(() -> SchedulingExceptions.notFound("任务不存在: %s", taskId));
        }
        return taskRepository.findById(taskId)
                .filter(task -> task.getTenantId() == null)
                .orElseThrow(() -> SchedulingExceptions.notFound("任务不存在: %s", taskId));
    }

    private SchedulingTaskType findTaskType(Long taskTypeId, Long tenantId) {
        if (tenantId != null && tenantId > 0) {
            return taskTypeRepository.findByIdAndTenantId(taskTypeId, tenantId)
                    .orElseThrow(() -> SchedulingExceptions.notFound("任务类型不存在: %s", taskTypeId));
        }
        return taskTypeRepository.findById(taskTypeId)
                .filter(taskType -> taskType.getTenantId() == null)
                .orElseThrow(() -> SchedulingExceptions.notFound("任务类型不存在: %s", taskTypeId));
    }

    private Optional<SchedulingChainNode> findChainTaskInRuntimeTenant(Long chainVersionId, String nodeCode, Long tenantId) {
        if (tenantId != null && tenantId > 0) {
            return chainTaskRepository.findByChainVersionIdAndNodeCodeAndTenantId(chainVersionId, nodeCode, tenantId);
        }
        return chainTaskRepository.findByChainVersionIdAndNodeCode(chainVersionId, nodeCode)
                .filter(chainTask -> chainTask.getTenantId() == null);
    }

    private SchedulingTaskExecutionSnapshot readExecutionSnapshot(SchedulingTaskInstance instance) {
        if (!StringUtils.hasText(instance.getExecutionSnapshot())) {
            throw SchedulingExceptions.validation("执行器缺少持久执行快照: %s",instance.getId());
        }
        try {
            var snapshot=com.tiny.platform.infrastructure.scheduling.delegation.NativeExecutionSnapshotCodec.read(instance.getExecutionSnapshot(),instance.getTaskId());
            if(snapshot==null || snapshot.getTask()==null || snapshot.getTaskType()==null
                    || !java.util.Objects.equals(instance.getTaskId(),snapshot.getTask().getTaskId())
                    || !StringUtils.hasText(snapshot.getTaskType().getExecutor()))
                throw SchedulingExceptions.validation("执行器快照不完整: %s",instance.getId());
            return snapshot;
        } catch (Exception e) {
            throw SchedulingExceptions.validation("任务实例执行快照损坏: %s", instance.getId());
        }
    }

    private ExecutionTaskConfig resolveTaskConfig(
            SchedulingTaskInstance instance,
            SchedulingTaskExecutionSnapshot snapshot,
            Long tenantId) {
        SchedulingTaskExecutionSnapshot.TaskSnapshot taskSnapshot = snapshot != null ? snapshot.getTask() : null;
        if (taskSnapshot != null) {
            return new ExecutionTaskConfig(
                    instance.getTaskId(),
                    taskSnapshot.getTaskTypeId(),
                    taskSnapshot.getParams(),
                    taskSnapshot.getTimeoutSec(),
                    taskSnapshot.getMaxRetry(),
                    taskSnapshot.getRetryPolicy(), null, null);
        }

        throw SchedulingExceptions.validation("执行器禁止读取当前定义兜底: %s",instance.getId());
    }

    private ExecutionTaskTypeConfig resolveTaskTypeConfig(
            SchedulingTaskExecutionSnapshot snapshot,
            ExecutionTaskConfig taskConfig,
            Long tenantId) {
        SchedulingTaskExecutionSnapshot.TaskTypeSnapshot taskTypeSnapshot = snapshot != null ? snapshot.getTaskType() : null;
        if (taskTypeSnapshot != null) {
            return new ExecutionTaskTypeConfig(
                    taskTypeSnapshot.getExecutor(),
                    taskTypeSnapshot.getParamSchema(),
                    taskTypeSnapshot.getDefaultTimeoutSec(),
                    taskTypeSnapshot.getDefaultMaxRetry());
        }

        throw SchedulingExceptions.validation("执行器禁止历史类型兜底");
    }

    private <T> T runWithTenantContext(SchedulingExecutionContext executionContext, Callable<T> callable) throws Exception {
        Long previousTenantId = TenantContext.getActiveTenantId();
        String previousTenantSource = TenantContext.getTenantSource();
        String previousScope=TenantContext.getActiveScopeType();Long previousScopeId=TenantContext.getActiveScopeId();
        try {
            TenantContext.clear();
            TenantContext.setActiveScopeType(executionContext.getExecutionTenantId()==null?"PLATFORM":"TENANT");TenantContext.setActiveScopeId(executionContext.getExecutionTenantId());
            if (executionContext != null && executionContext.getExecutionTenantId() != null) {
                TenantContext.setActiveTenantId(executionContext.getExecutionTenantId());
                TenantContext.setTenantSource(TenantContext.SOURCE_UNKNOWN);
            }
            return callable.call();
        } finally {
            TenantContext.clear();
            if (previousTenantId != null) {
                TenantContext.setActiveTenantId(previousTenantId);
            }
            TenantContext.setActiveScopeType(previousScope);TenantContext.setActiveScopeId(previousScopeId);
            if (previousTenantSource != null) {
                TenantContext.setTenantSource(previousTenantSource);
            }
        }
    }

    /**
     * 获取执行器 Bean：注册表（名称/类名） → Bean 名称 → 类名加载。
     */
    private Optional<TaskExecutor> getExecutor(String identifier) {
        return identifier==null||identifier.isBlank()?Optional.empty():taskExecutorRegistry.find(identifier);
    }

    /**
     * 解析并合并参数
     * 优先级：节点覆盖参数 > 任务默认参数
     */
    private Map<String, Object> parseAndMergeParams(
            SchedulingTaskInstance instance,
            ExecutionTaskConfig taskConfig) {

        Map<String, Object> mergedParams = new HashMap<>();

        // 1. 任务默认参数
        mergedParams.putAll(parseJsonToMap(taskConfig.params()));

        // 2. 节点定义覆盖参数（最高优先级）；无请求上下文时按租户过滤
        if (instance.getChainVersionId() != null && instance.getNodeCode() != null) {
            findChainTaskInRuntimeTenant(instance.getChainVersionId(), instance.getNodeCode(), instance.getTenantId())
                    .map(SchedulingChainNode::getOverrideParams)
                    .ifPresent(json -> mergedParams.putAll(parseJsonToMap(json)));
        }

        // 3. 运行时实例覆盖参数
        mergedParams.putAll(parseJsonToMap(instance.getParams()));

        return mergedParams;
    }

    private Map<String, Object> parseJsonToMap(String json) {
        if (json == null || json.trim().isEmpty()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            logger.warn("解析 JSON 参数失败", e);
            throw SchedulingExceptions.validation("解析参数失败，请检查参数格式");
        }
    }

    /**
     * 任务执行结果
     */
    public static class TaskExecutionResult {
        private boolean pending;
        public boolean isPending() { return pending; }
        public static TaskExecutionResult pending() {
            var value = new TaskExecutionResult(false,null,null,null);
            value.pending=true;
            return value;
        }
        private final boolean success;
        private final Object result;
        private final String errorMessage;
        private final Exception exception;

        private TaskExecutionResult(boolean success, Object result, String errorMessage, Exception exception) {
            this.success = success;
            this.result = result;
            this.errorMessage = errorMessage;
            this.exception = exception;
        }

        public static TaskExecutionResult success(Object result) {
            return new TaskExecutionResult(true, result, null, null);
        }

        public static TaskExecutionResult failure(String errorMessage, Exception exception) {
            return new TaskExecutionResult(false, null, errorMessage, exception);
        }

        public boolean isSuccess() {
            return success;
        }

        public Object getResult() {
            return result;
        }

        public String getErrorMessage() {
            return errorMessage;
        }

        public Exception getException() {
            return exception;
        }
    }

    private enum ManagedPending { INSTANCE }

    /**
     * 任务执行器接口
     */
    public interface TaskExecutor {
        default Object execute(SchedulingExecutionContext executionContext, Map<String, Object> params) throws Exception {
            return execute(params);
        }

        /**
         * 执行任务
         * @param params 任务参数
         * @return 执行结果
         */
        default Object execute(Map<String, Object> params) throws Exception {
            throw new UnsupportedOperationException("TaskExecutor must implement execute(context, params) or execute(params)");
        }
    }

    private record ExecutionTaskConfig(
            Long taskId,
            Long taskTypeId,
            String params,
            Integer timeoutSec,
            Integer maxRetry,
            String retryPolicy,
            String executor,
            String paramSchema) {}

    private record ExecutionTaskTypeConfig(
            String executor,
            String paramSchema,
            Integer defaultTimeoutSec,
            Integer defaultMaxRetry) {}
}
