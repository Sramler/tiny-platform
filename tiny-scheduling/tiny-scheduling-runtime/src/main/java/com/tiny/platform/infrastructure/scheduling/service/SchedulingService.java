package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.tracing.TaskTrace;
import io.micrometer.tracing.Tracer;
import tools.jackson.core.type.TypeReference;

import tools.jackson.databind.ObjectMapper;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.infrastructure.auth.user.repository.TenantUserRepository;
import com.tiny.platform.infrastructure.scheduling.dto.*;
import com.tiny.platform.infrastructure.scheduling.exception.SchedulingExceptions;
import com.tiny.platform.infrastructure.scheduling.model.*;
import com.tiny.platform.infrastructure.scheduling.security.SchedulingErrorSanitizer;
import com.tiny.platform.infrastructure.scheduling.repository.*;
import com.tiny.platform.tenantmanagement.application.TenantWriteGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.quartz.CronExpression;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import jakarta.persistence.criteria.Predicate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 企业级 CHAIN 调度服务（基于新表结构）
 */
@Service
@ConditionalOnProperty(prefix = "tiny.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingService implements SchedulingChainExecutionPort {
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private Tracer tracer;
    @org.springframework.beans.factory.annotation.Autowired
    private com.tiny.platform.infrastructure.scheduling.delegation.SchedulingInstanceAuthorization instanceAuthorization;
    @org.springframework.beans.factory.annotation.Autowired
    private SchedulingDispatchDiagnostics dispatchDiagnostics;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private ChainControlRuntime controlRuntime;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private SchedulingExecutionLogStore executionLogs;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private WorkerRoutingService workerRoutingService;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private TaskWorkerService taskWorkerService;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private ChainControlRuntime chainControlRuntime;

    private static final Logger logger = LoggerFactory.getLogger(SchedulingService.class);

    private final SchedulingTaskTypeRepository taskTypeRepository;
    private final SchedulingTaskRepository taskRepository;
    private final SchedulingChainRepository chainRepository;
    private final SchedulingChainVersionRepository chainVersionRepository;
    private final SchedulingChainNodeRepository chainTaskRepository;
    private final SchedulingChainEdgeRepository chainEdgeRepository;
    private final SchedulingChainRunRepository chainRunRepository;
    private final SchedulingTaskInstanceRepository taskInstanceRepository;
    private final SchedulingTaskHistoryRepository taskHistoryRepository;
    private final SchedulingAuditRepository auditRepository;
    private final TenantUserRepository tenantUserRepository;
    private final QuartzSchedulerService quartzSchedulerService;
    private final TaskExecutorRegistry taskExecutorRegistry;
    private final JsonSchemaValidationService jsonSchemaValidationService;
    private final ObjectMapper objectMapper;
    private final TenantWriteGuard tenantLifecycleGuard;

    public SchedulingService(
            SchedulingTaskTypeRepository taskTypeRepository,
            SchedulingTaskRepository taskRepository,
            SchedulingChainRepository chainRepository,
            SchedulingChainVersionRepository chainVersionRepository,
            SchedulingChainNodeRepository chainTaskRepository,
            SchedulingChainEdgeRepository chainEdgeRepository,
            SchedulingChainRunRepository chainRunRepository,
            SchedulingTaskInstanceRepository taskInstanceRepository,
            SchedulingTaskHistoryRepository taskHistoryRepository,
            SchedulingAuditRepository auditRepository,
            TenantUserRepository tenantUserRepository,
            QuartzSchedulerService quartzSchedulerService,
            TaskExecutorRegistry taskExecutorRegistry,
            JsonSchemaValidationService jsonSchemaValidationService,
            ObjectMapper objectMapper,
            TenantWriteGuard tenantLifecycleGuard) {
        this.taskTypeRepository = taskTypeRepository;
        this.taskRepository = taskRepository;
        this.chainRepository = chainRepository;
        this.chainVersionRepository = chainVersionRepository;
        this.chainTaskRepository = chainTaskRepository;
        this.chainEdgeRepository = chainEdgeRepository;
        this.chainRunRepository = chainRunRepository;
        this.taskInstanceRepository = taskInstanceRepository;
        this.taskHistoryRepository = taskHistoryRepository;
        this.auditRepository = auditRepository;
        this.tenantUserRepository = tenantUserRepository;
        this.quartzSchedulerService = quartzSchedulerService;
        this.taskExecutorRegistry = taskExecutorRegistry;
        this.jsonSchemaValidationService = jsonSchemaValidationService;
        this.objectMapper = objectMapper;
        this.tenantLifecycleGuard = tenantLifecycleGuard;
    }

    /**
     * MySQL JSON 列不接受空字符串，只接受合法 JSON 或 NULL。将空/空白字符串规范为 null，避免 Data truncation: Invalid JSON text.
     */
    private static String normalizeJsonColumn(String value) {
        return (value == null || value.isBlank()) ? null : value;
    }

    private Long requireCurrentTenantId() {
        Long tenantId = TenantContext.getActiveTenantId();
        if (tenantId != null && tenantId > 0) {
            return tenantId;
        }
        if (TenantContext.isPlatformScope()) {
            return null;
        }
        throw SchedulingExceptions.operationNotAllowed("当前请求未解析到有效租户上下文");
    }

    /**
     * 冻结租户写保护：当租户生命周期为 FROZEN 时禁止执行调度写操作。
     */
    private void assertTenantNotFrozenForWrite() {
        if (TenantContext.isPlatformScope()) {
            return;
        }
        tenantLifecycleGuard.assertNotFrozenForWrite("scheduling", "write");
    }

    private Predicate tenantPredicate(jakarta.persistence.criteria.Expression<?> tenantPath,
                                      jakarta.persistence.criteria.CriteriaBuilder cb,
                                      Long tenantId) {
        return tenantId == null ? cb.isNull(tenantPath) : cb.equal(tenantPath, tenantId);
    }

    /**
     * 平台侧调度是 PLATFORM 作用域的原生运行域，不是“平台代管某个租户”。
     * 因此 tenantId == null 时必须只命中 tenant_id IS NULL 的平台数据，不能把 null 直接传给
     * findBy...TenantId 并依赖 Spring Data 的空值推断，也不能退化为不带租户条件的全局查询。
     */
    private boolean sameRuntimeTenant(Long actualTenantId, Long expectedTenantId) {
        return expectedTenantId == null ? actualTenantId == null : expectedTenantId.equals(actualTenantId);
    }

    private Optional<SchedulingTaskType> findTaskTypeByRuntimeTenant(Long taskTypeId, Long tenantId) {
        if (tenantId != null) {
            return taskTypeRepository.findByIdAndTenantId(taskTypeId, tenantId);
        }
        return taskTypeRepository.findById(taskTypeId)
                .filter(taskType -> taskType.getTenantId() == null);
    }

    private Optional<SchedulingTask> findTaskByRuntimeTenant(Long taskId, Long tenantId) {
        if (tenantId != null) {
            return taskRepository.findByIdAndTenantId(taskId, tenantId);
        }
        return taskRepository.findById(taskId)
                .filter(task -> task.getTenantId() == null);
    }

    private Optional<SchedulingTask> findTaskByCodeInRuntimeTenant(Long tenantId, String code) {
        if (tenantId != null) {
            return taskRepository.findByTenantIdAndCode(tenantId, code);
        }
        return taskRepository.findOne((root, query, cb) ->
                cb.and(cb.isNull(root.get("tenantId")), cb.equal(root.get("code"), code)));
    }

    private Optional<SchedulingChain> findChainByRuntimeTenant(Long chainId, Long tenantId) {
        if (tenantId != null) {
            return chainRepository.findByIdAndTenantId(chainId, tenantId);
        }
        return chainRepository.findById(chainId)
                .filter(chain -> chain.getTenantId() == null);
    }

    private Optional<SchedulingChain> findChainByCodeInRuntimeTenant(Long tenantId, String code) {
        if (tenantId != null) {
            return chainRepository.findByTenantIdAndCode(tenantId, code);
        }
        return chainRepository.findOne((root, query, cb) ->
                cb.and(cb.isNull(root.get("tenantId")), cb.equal(root.get("code"), code)));
    }

    private Optional<SchedulingChainVersion> findChainVersionByRuntimeTenant(Long versionId, Long tenantId) {
        if (tenantId != null) {
            return chainVersionRepository.findByIdAndTenantId(versionId, tenantId);
        }
        return chainVersionRepository.findById(versionId)
                .filter(version -> version.getTenantId() == null);
    }

    private List<SchedulingChainVersion> findChainVersionsByRuntimeTenant(Long chainId, Long tenantId) {
        if (tenantId != null) {
            return chainVersionRepository.findByChainIdAndTenantId(chainId, tenantId);
        }
        return chainVersionRepository.findByChainId(chainId).stream()
                .filter(version -> version.getTenantId() == null)
                .toList();
    }

    private Optional<SchedulingChainVersion> findActiveChainVersionByRuntimeTenant(Long chainId, Long tenantId) {
        if (tenantId != null) {
            return chainVersionRepository.findByChainIdAndStatusAndTenantId(chainId, "ACTIVE", tenantId);
        }
        return chainVersionRepository.findByChainIdAndStatus(chainId, "ACTIVE")
                .filter(version -> version.getTenantId() == null);
    }

    private List<SchedulingChainVersion> findActiveChainVersionsByRuntimeTenant(List<Long> chainIds, Long tenantId) {
        if (tenantId != null) {
            return chainVersionRepository.findByChainIdInAndStatusAndTenantId(chainIds, "ACTIVE", tenantId);
        }
        return chainVersionRepository.findByChainIdInAndStatus(chainIds, "ACTIVE").stream()
                .filter(version -> version.getTenantId() == null)
                .toList();
    }

    private Optional<SchedulingChainNode> findChainTaskByRuntimeTenant(Long nodeId, Long tenantId) {
        if (tenantId != null) {
            return chainTaskRepository.findByIdAndTenantId(nodeId, tenantId);
        }
        return chainTaskRepository.findById(nodeId)
                .filter(node -> node.getTenantId() == null);
    }

    private List<SchedulingChainNode> findChainTasksByRuntimeTenant(Long versionId, Long tenantId) {
        if (tenantId != null) {
            return chainTaskRepository.findByChainVersionIdAndTenantId(versionId, tenantId);
        }
        return chainTaskRepository.findByChainVersionId(versionId).stream()
                .filter(node -> node.getTenantId() == null)
                .toList();
    }

    private Optional<SchedulingChainNode> findChainTaskByNodeCodeInRuntimeTenant(Long versionId,
                                                                             String nodeCode,
                                                                             Long tenantId) {
        if (tenantId != null) {
            return chainTaskRepository.findByChainVersionIdAndNodeCodeAndTenantId(versionId, nodeCode, tenantId);
        }
        return chainTaskRepository.findByChainVersionIdAndNodeCode(versionId, nodeCode)
                .filter(node -> node.getTenantId() == null);
    }

    private Optional<SchedulingChainRun> findChainRunByRuntimeTenant(Long runId, Long tenantId) {
        if (tenantId != null) {
            return chainRunRepository.findByIdAndTenantId(runId, tenantId);
        }
        return chainRunRepository.findById(runId)
                .filter(run -> run.getTenantId() == null);
    }

    private List<SchedulingTaskInstance> findTaskInstancesByChainRunInRuntimeTenant(Long runId, Long tenantId) {
        if (tenantId != null) {
            return taskInstanceRepository.findByChainRunIdAndTenantId(runId, tenantId);
        }
        return taskInstanceRepository.findByChainRunId(runId).stream()
                .filter(instance -> instance.getTenantId() == null)
                .toList();
    }

    private Optional<SchedulingTaskInstance> findTaskInstanceByRuntimeTenant(Long instanceId, Long tenantId) {
        if (tenantId != null) {
            return taskInstanceRepository.findByIdAndTenantId(instanceId, tenantId)
                    .or(() -> taskInstanceRepository.findById(instanceId)
                            .filter(instance -> sameRuntimeTenant(instance.getTenantId(), tenantId)));
        }
        return taskInstanceRepository.findById(instanceId)
                .filter(instance -> instance.getTenantId() == null);
    }

    private Optional<SchedulingTaskHistory> findTaskHistoryByRuntimeTenant(Long historyId, Long tenantId) {
        if (tenantId != null) {
            return taskHistoryRepository.findByIdAndTenantId(historyId, tenantId)
                    .or(() -> taskHistoryRepository.findById(historyId)
                            .filter(history -> sameRuntimeTenant(history.getTenantId(), tenantId)));
        }
        return taskHistoryRepository.findById(historyId)
                .filter(history -> history.getTenantId() == null);
    }

    private Optional<SchedulingTaskHistory> findLatestTaskHistoryByInstanceInRuntimeTenant(Long instanceId,
                                                                                           Long tenantId) {
        if (tenantId != null) {
            return taskHistoryRepository.findTopByTaskInstanceIdAndTenantIdOrderByIdDesc(instanceId, tenantId);
        }
        return taskHistoryRepository.findByTaskInstanceId(instanceId).stream()
                .filter(history -> history.getTenantId() == null)
                .max(Comparator.comparing(SchedulingTaskHistory::getId, Comparator.nullsLast(Long::compareTo)));
    }

    private List<SchedulingChainEdge> findChainEdgesByRuntimeTenant(Long versionId, Long tenantId) {
        if (tenantId != null) {
            return chainEdgeRepository.findByChainVersionIdAndTenantId(versionId, tenantId);
        }
        return chainEdgeRepository.findByChainVersionId(versionId).stream()
                .filter(edge -> edge.getTenantId() == null)
                .toList();
    }

    private List<SchedulingChainEdge> findChainEdgesByFromNodeInRuntimeTenant(Long versionId,
                                                                           String fromNodeCode,
                                                                           Long tenantId) {
        if (tenantId != null) {
            return chainEdgeRepository.findByChainVersionIdAndFromNodeCodeAndTenantId(
                    versionId, fromNodeCode, tenantId);
        }
        return chainEdgeRepository.findByChainVersionIdAndFromNodeCode(versionId, fromNodeCode).stream()
                .filter(edge -> edge.getTenantId() == null)
                .toList();
    }

    private List<SchedulingChainEdge> findChainEdgesByToNodeInRuntimeTenant(Long versionId,
                                                                         String toNodeCode,
                                                                         Long tenantId) {
        if (tenantId != null) {
            return chainEdgeRepository.findByChainVersionIdAndToNodeCodeAndTenantId(
                    versionId, toNodeCode, tenantId);
        }
        return chainEdgeRepository.findByChainVersionIdAndToNodeCode(versionId, toNodeCode).stream()
                .filter(edge -> edge.getTenantId() == null)
                .toList();
    }

    private String resolveCurrentActor() {
        Long actor=com.tiny.platform.core.oauth.security.CurrentSubjectIdentity.resolveUserId(SecurityContextHolder.getContext().getAuthentication());
        if(actor==null||actor<=0)throw new org.springframework.security.access.AccessDeniedException("Stable authenticated scheduling actor required");
        return actor.toString();
    }

    private SchedulingTaskType requireTaskTypeInTenant(Long taskTypeId, Long tenantId) {
        return findTaskTypeByRuntimeTenant(taskTypeId, tenantId)
                .orElseThrow(() -> SchedulingExceptions.notFound("任务类型不存在: %s", taskTypeId));
    }

    private SchedulingTask requireTaskInTenant(Long taskId, Long tenantId) {
        return findTaskByRuntimeTenant(taskId, tenantId)
                .orElseThrow(() -> SchedulingExceptions.notFound("任务不存在: %s", taskId));
    }

    private SchedulingChain requireChainInTenant(Long chainId, Long tenantId) {
        return findChainByRuntimeTenant(chainId, tenantId)
                .orElseThrow(() -> SchedulingExceptions.notFound("CHAIN不存在: %s", chainId));
    }

    private SchedulingChainVersion requireChainVersionInTenant(Long chainId, Long versionId, Long tenantId) {
        requireChainInTenant(chainId, tenantId);
        SchedulingChainVersion version = findChainVersionByRuntimeTenant(versionId, tenantId)
                .filter(candidate -> Objects.equals(candidate.getChainId(), chainId))
                .orElseThrow(() -> SchedulingExceptions.notFound("CHAIN版本不存在: %s", versionId));
        return version;
    }

    private SchedulingChainNode requireChainNodeInTenant(Long chainId, Long versionId, Long nodeId, Long tenantId) {
        requireChainVersionInTenant(chainId, versionId, tenantId);
        return findChainTaskByRuntimeTenant(nodeId, tenantId)
                .filter(node -> Objects.equals(node.getChainVersionId(), versionId))
                .orElseThrow(() -> SchedulingExceptions.notFound("节点不存在: %s", nodeId));
    }









    private SchedulingChainRun requireChainRunInTenant(Long chainId, Long runId, Long tenantId) {
        requireChainInTenant(chainId, tenantId);
        return findChainRunByRuntimeTenant(runId, tenantId)
                .filter(run -> Objects.equals(run.getChainId(), chainId))
                .orElseThrow(() -> SchedulingExceptions.notFound("CHAIN运行实例不存在: %s", runId));
    }

    private SchedulingTaskInstance requireTaskInstanceInTenant(Long instanceId, Long tenantId) {
        return findTaskInstanceByRuntimeTenant(instanceId, tenantId)
                .orElseThrow(() -> SchedulingExceptions.notFound("任务实例不存在: %s", instanceId));
    }

    private Optional<SchedulingTaskHistory> findTaskHistoryInTenant(Long historyId, Long tenantId) {
        Optional<SchedulingTaskHistory> directHit = findTaskHistoryByRuntimeTenant(historyId, tenantId);
        if (directHit.isPresent()) {
            return directHit;
        }
        return taskHistoryRepository.findById(historyId)
                .filter(history -> {
                    if (history.getTaskInstanceId() != null
                            && findTaskInstanceByRuntimeTenant(history.getTaskInstanceId(), tenantId).isPresent()) {
                        return true;
                    }
                    return history.getChainRunId() != null
                            && findChainRunByRuntimeTenant(history.getChainRunId(), tenantId).isPresent();
                });
    }

    private String serializeExecutionSnapshot(
            SchedulingTask task,
            SchedulingTaskType taskType) {
        try {
            return objectMapper.writeValueAsString(SchedulingTaskExecutionSnapshot.from(task, taskType));
        } catch (Exception e) {
            throw SchedulingExceptions.systemError("序列化任务执行快照失败", e);
        }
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

    // ==================== Task 相关 ====================

    /** Internal scanner entry; task lock makes cursor advancement and snapshot enqueue atomic across nodes. */
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public void fireScheduledTask(Long id, Long tenantId) {
        SchedulingTask task = taskRepository.lockForDispatch(id, tenantId).orElse(null);
        LocalDateTime now = LocalDateTime.now();
        if (task == null || !Boolean.TRUE.equals(task.getEnabled()) || !Boolean.TRUE.equals(task.getAutoScheduleEnabled())
                || task.getNextTriggerAt() == null || task.getNextTriggerAt().isAfter(now)) return;
        Long previousTenantId = TenantContext.getActiveTenantId();
        String previousSource = TenantContext.getTenantSource();
        try {
            applyExecutionContextTenant(SchedulingExecutionContext.builder().executionTenantId(tenantId).build());
            tenantLifecycleGuard.assertNotFrozenForWrite("scheduling", "scheduledTrigger");
            boolean fire = TaskSchedulePolicy.shouldFire(task, now, 5);
            LocalDateTime scheduled = task.getNextTriggerAt();
            task.setNextTriggerAt(TaskSchedulePolicy.next(task, now));
            if (fire) {
                SchedulingTaskInstance instance = new SchedulingTaskInstance();
                instance.setTaskId(id);
                instance.setTenantId(tenantId);
                instance.setAttemptNo(1);
                instance.setStatus("PENDING");
                instance.setTriggerType("SCHEDULED");
                instance.setScheduledAt(now);
                instance.setParams(task.getParams());
                instance.setExecutionSnapshot(serializeExecutionSnapshot(task, resolveExecutionDefinition(task, tenantId)));
                taskInstanceRepository.saveAndFlush(instance);
                instanceAuthorization.scheduled(instance,UUID.randomUUID());
                taskInstanceRepository.saveAndFlush(instance);
                dispatchAfterCommit(instance.getId(), null);
                recordAudit("task", id, "SCHEDULE", Map.of("scheduledAt", scheduled.toString(), "taskInstanceId", instance.getId()), tenantId);
            } else recordAudit("task", id, "MISFIRE_IGNORED", Map.of("scheduledAt", scheduled.toString()), tenantId);
            taskRepository.save(task);
        } finally { restoreTenantContext(previousTenantId, previousSource); }
    }

    /** 手动执行任务定义的当前快照，不创建隐式 CHAIN，也不修改该任务参与的编排。 */
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public SchedulingTaskInstance triggerTask(Long id) {
        assertTenantNotFrozenForWrite();
        Long tenantId = requireCurrentTenantId();
        SchedulingTask task = taskRepository.lockForDispatch(id,tenantId).orElseThrow(()->SchedulingExceptions.notFound("任务不存在"));
        SchedulingTaskType definition = resolveExecutionDefinition(task, tenantId);
        requireCompatibleWorker(definition.getExecutor(), tenantId);
        SchedulingTaskInstance instance = new SchedulingTaskInstance();
        instance.setTaskId(task.getId());
        instance.setTriggerType("MANUAL");
        instance.setOriginTraceparent(TaskTrace.capture(tracer));
        instance.setTenantId(tenantId);
        instance.setAttemptNo(1);
        instance.setStatus("PENDING");
        instance.setScheduledAt(LocalDateTime.now());
        instance.setParams(task.getParams());
        instance.setExecutionSnapshot(serializeExecutionSnapshot(task, definition));
        SchedulingTaskInstance saved = taskInstanceRepository.saveAndFlush(instance);
        instanceAuthorization.submit(saved,UUID.randomUUID());
        taskInstanceRepository.saveAndFlush(saved);
        dispatchAfterCommit(saved.getId(), null);
        recordAudit("task", id, "TRIGGER", Map.of("taskInstanceId", saved.getId(),
                "triggerType", "MANUAL"), tenantId);
        return saved;
    }

    private void requireCompatibleWorker(String executor, Long tenantId) {
        if (workerRoutingService != null && !workerRoutingService.hasCompatibleWorker(executor, tenantId)) {
            throw SchedulingExceptions.operationNotAllowed("没有在线 Worker 支持执行器 " + executor + "，请启动执行介质和对应 Handler 后重试");
        }
    }

    /** 正常触发走提交后即时派发；定时扫描只保留为跨节点及故障恢复兜底。 */
    private void dispatchAfterCommit(Long instanceId, Long chainRunId) {
        if (taskWorkerService == null) return;
        Runnable dispatch = () -> {
            try {
                if (chainRunId != null) {
                    if (chainControlRuntime != null) chainControlRuntime.advanceRun(chainRunId);
                    taskWorkerService.dispatchReadyChain(chainRunId);
                } else taskWorkerService.dispatchReadyInstance(instanceId);
            } catch (Exception e) {
                logger.warn("即时派发未完成，保留数据库待执行实例供恢复扫描处理: instanceId={}, chainRunId={}", instanceId, chainRunId, e);
            }
        };
        dispatchDiagnostics.afterCommit(dispatch);
    }













    private void recordAudit(String objectType, Object objectId, String action, Object detail, Long tenantId) {
        try {
            SchedulingAudit audit = new SchedulingAudit();
            audit.setObjectType(objectType);
            audit.setObjectId(objectId != null ? String.valueOf(objectId) : null);
            audit.setAction(action);
            audit.setTenantId(tenantId);
            audit.setPerformedBy(resolveCurrentActor());
            if (detail != null) {
                try {
                    audit.setDetail(objectMapper.writeValueAsString(detail));
                } catch (Exception serializationException) {
                    audit.setDetail(objectMapper.rebuild().findAndAddModules().build()
                            .writeValueAsString(detail));
                }
            }
            auditRepository.save(audit);
        } catch (Exception e) {
            logger.warn("记录审计日志失败, objectType: {}, action: {}, error: {}", objectType, action, e.getMessage());
        }
    }

    private SchedulingTaskType resolveExecutionDefinition(SchedulingTask task, Long tenantId) {
        if (Boolean.FALSE.equals(task.getEnabled())) {
            throw SchedulingExceptions.operationNotAllowed("任务已禁用: %s", task.getId());
        }
        if (!StringUtils.hasText(task.getExecutor())) {
            throw SchedulingExceptions.validation("任务缺少原生执行定义，禁止回退历史任务类型: %s",task.getId());
        }
        // Native task definitions carry their executor/schema directly; historical type_id is not an execution source.
        SchedulingTaskType definition = new SchedulingTaskType();
        definition.setExecutor(task.getExecutor());
        definition.setParamSchema(task.getParamSchema());
        definition.setEnabled(task.getEnabled());
        return definition;
    }

    private void validateCronTimezone(String cronTimezone) {
        if (!StringUtils.hasText(cronTimezone)) {
            return;
        }
        try {
            java.time.ZoneId.of(cronTimezone.trim());
        } catch (Exception e) {
            throw SchedulingExceptions.validation("Cron 时区无效: %s", cronTimezone.trim());
        }
    }

    private void validateJsonDocument(String json, String fieldName) {
        if (!StringUtils.hasText(json)) {
            return;
        }
        try {
            objectMapper.readTree(json);
        } catch (Exception e) {
            throw SchedulingExceptions.validation("%s 不是合法 JSON，请检查格式", fieldName);
        }
    }



    @FunctionalInterface
    private interface QuartzOperation {
        void run() throws Exception;
    }

    private void runQuartzOperation(String actionDescription, QuartzOperation operation) {
        try {
            operation.run();
        } catch (Exception e) {
            logger.error("{} 失败", actionDescription, e);
            throw SchedulingExceptions.systemError("操作失败，请稍后重试", e);
        }
    }

    private void runQuartzOperationAfterCommit(String actionDescription, QuartzOperation operation) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try {
                        operation.run();
                    } catch (Exception e) {
                        logger.error("{}（事务已提交）失败: {}", actionDescription, e.getMessage(), e);
                    }
                }
            });
            return;
        }
        runQuartzOperation(actionDescription, operation);
    }

    private void triggerChainExecutionAfterCommit(
            SchedulingChain chain,
            SchedulingExecutionContext executionContext,
            Long chainRunId,
            String failureActionDescription) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try {
                        quartzSchedulerService.triggerChainNow(chain, executionContext);
                    } catch (Exception e) {
                        markChainRunTriggerFailed(chainRunId, failureActionDescription, e);
                    }
                }
            });
            return;
        }
        try {
            quartzSchedulerService.triggerChainNow(chain, executionContext);
        } catch (Exception e) {
            markChainRunTriggerFailed(chainRunId, failureActionDescription, e);
            throw SchedulingExceptions.systemError("触发执行失败，请稍后重试", e);
        }
    }

    private void markChainRunTriggerFailed(Long chainRunId, String failureActionDescription, Exception e) {
        try {
            chainRunRepository.findById(chainRunId).ifPresent(run -> {
                run.setStatus("FAILED");
                if (run.getStartTime() == null) {
                    run.setStartTime(LocalDateTime.now());
                }
                run.setEndTime(LocalDateTime.now());
                chainRunRepository.save(run);
            });
        } catch (Exception saveException) {
            logger.error("触发失败后回写 CHAIN Run 状态失败, chainRunId: {}, message: {}", chainRunId, saveException.getMessage(), saveException);
        }
        logger.error("{}失败, chainRunId: {}, message: {}", failureActionDescription, chainRunId, e.getMessage(), e);
    }

    // ==================== CHAIN 相关 ====================

    private SchedulingChain enrichChainCurrentVersionId(SchedulingChain chain) {
        if (chain == null || chain.getId() == null) {
            return chain;
        }
        Long tenantId = chain.getTenantId();
        var activeVersion = findActiveChainVersionByRuntimeTenant(chain.getId(), tenantId);
        chain.setCurrentVersionId(activeVersion.map(SchedulingChainVersion::getId).orElse(null));
        chain.setCurrentVersionNo(activeVersion.map(SchedulingChainVersion::getVersionNo).orElse(null));
        chain.setDraftVersionNo(chainVersionRepository.findByChainIdInAndStatusAndTenantId(List.of(chain.getId()), "DRAFT", tenantId)
                .stream().map(SchedulingChainVersion::getVersionNo).filter(Objects::nonNull).max(Integer::compareTo).orElse(null));
        List<SchedulingChainRun> relevantRuns = chainRunRepository.findByChainIdInAndStatusInOrderByIdDesc(
                List.of(chain.getId()),
                List.of("RUNNING", "FAILED", "PARTIAL_FAILED"));
        Set<String> statuses = relevantRuns.stream()
                .map(SchedulingChainRun::getStatus)
                .collect(Collectors.toSet());
        chain.setHasRunningRun(statuses.contains("RUNNING"));
        chain.setHasRetryableRun(statuses.contains("FAILED") || statuses.contains("PARTIAL_FAILED"));
        return chain;
    }

    private void enrichChainCurrentVersionIds(List<SchedulingChain> chains) {
        if (chains == null || chains.isEmpty()) {
            return;
        }
        List<Long> chainIds = chains.stream()
                .map(SchedulingChain::getId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (chainIds.isEmpty()) {
            return;
        }
        Long currentTenantId = requireCurrentTenantId();
        Map<Long, SchedulingChainVersion> activeVersionByChainId = findActiveChainVersionsByRuntimeTenant(chainIds, currentTenantId)
                .stream()
                .collect(Collectors.toMap(
                        SchedulingChainVersion::getChainId,
                        version -> version,
                        (left, right) -> right));
        Map<Long, Integer> draftVersionByChainId = chainVersionRepository.findByChainIdInAndStatusAndTenantId(chainIds, "DRAFT", currentTenantId)
                .stream().filter(version -> version.getVersionNo() != null)
                .collect(Collectors.toMap(SchedulingChainVersion::getChainId, SchedulingChainVersion::getVersionNo, Integer::max));
        Map<Long, Set<String>> chainRunStatuses = chainRunRepository
                .findByChainIdInAndStatusInOrderByIdDesc(chainIds, List.of("RUNNING", "FAILED", "PARTIAL_FAILED"))
                .stream()
                .collect(Collectors.groupingBy(
                        SchedulingChainRun::getChainId,
                        Collectors.mapping(SchedulingChainRun::getStatus, Collectors.toSet())));
        for (SchedulingChain chain : chains) {
            SchedulingChainVersion active = activeVersionByChainId.get(chain.getId());
            chain.setCurrentVersionId(active == null ? null : active.getId());
            chain.setCurrentVersionNo(active == null ? null : active.getVersionNo());
            chain.setDraftVersionNo(draftVersionByChainId.get(chain.getId()));
            Set<String> statuses = chainRunStatuses.getOrDefault(chain.getId(), Collections.emptySet());
            chain.setHasRunningRun(statuses.contains("RUNNING"));
            chain.setHasRetryableRun(statuses.contains("FAILED") || statuses.contains("PARTIAL_FAILED"));
        }
    }



    // ==================== CHAIN 调度触发/控制 ====================

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public SchedulingChainRun triggerChain(Long chainId) {
        SchedulingChain chain = requireChainInTenant(chainId, requireCurrentTenantId());
        if (!"NEW".equals(chain.getExecutionStrategy())) {
            chain = chainRepository.lockForDispatch(chainId, chain.getTenantId()).orElseThrow();
            SchedulingChainRun resumed = resumeChainIfEligible(chain);
            if (resumed != null) return resumed;
        }
        // 获取当前激活版本
        SchedulingChainVersion version = findActiveChainVersionByRuntimeTenant(chainId, chain.getTenantId())
                .orElseThrow(() -> SchedulingExceptions.notFound("CHAIN没有激活版本"));
        Long chainTenantId = chain.getTenantId();
        findChainTasksByRuntimeTenant(version.getId(), chainTenantId).stream()
                .filter(node -> "TASK".equals(node.getNodeType()))
                .map(SchedulingChainNode::getTaskId).distinct()
                .forEach(taskId -> {
                    SchedulingTask task = requireTaskInTenant(taskId, chainTenantId);
                    requireCompatibleWorker(resolveExecutionDefinition(task, chainTenantId).getExecutor(), chainTenantId);
                });
        String currentActor = resolveCurrentActor();
        
        // 先创建运行实例
        SchedulingChainRun run = new SchedulingChainRun();
        run.setChainId(chainId);
        run.setChainVersionId(version.getId());
        run.setRunNo(UUID.randomUUID().toString());
        run.setTenantId(chain.getTenantId());
        run.setTriggerType("MANUAL");
        run.setTriggeredBy(StringUtils.hasText(currentActor) ? currentActor : "system");
        run.setStatus("RUNNING");
        run.setStartTime(LocalDateTime.now());
        TaskChainPolicy.snapshot(chain, run, objectMapper, java.time.Instant.now());
        run = chainRunRepository.saveAndFlush(run);
        var submittedInstances=createChainTaskInstances(run,version);
        taskInstanceRepository.saveAllAndFlush(submittedInstances);
        instanceAuthorization.submitGraph(run,submittedInstances,UUID.randomUUID());
        chainRunRepository.saveAndFlush(run);
        taskInstanceRepository.saveAllAndFlush(submittedInstances);

        logger.info("手动触发 CHAIN, chainId: {}, runId: {}, triggeredBy: {}", chainId, run.getId(), run.getTriggeredBy());

        dispatchAfterCommit(null,run.getId());
        
        Map<String, Object> detail = new HashMap<>();
        detail.put("runId", run.getId());
        if (run.getTriggeredBy() != null) {
            detail.put("triggeredBy", run.getTriggeredBy());
        }
        recordAudit("chain", chainId, "TRIGGER", detail, chain.getTenantId());

        return run;
    }







    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public void stopChainRun(Long chainId, Long runId) {
        com.tiny.platform.infrastructure.scheduling.delegation.NativeControlTransition.requireAuthorized("run-stop",runId);
        Long tenantId = requireCurrentTenantId();
        SchedulingChain chain = requireChainInTenant(chainId, tenantId);
        SchedulingChainRun run = requireChainRunInTenant(chainId, runId, tenantId);
        if (!"RUNNING".equals(run.getStatus())) {
            throw SchedulingExceptions.operationNotAllowed("仅支持停止 RUNNING 的运行实例");
        }

        int cancelledInstances = cancelChainRun(run);
        recordAudit("chain_run", runId, "STOP",
                Map.of("chainId", chainId, "runId", runId, "cancelledInstances", cancelledInstances),
                chain.getTenantId());
    }



    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public SchedulingChainRun retryChainRun(Long chainId, Long runId) {
        com.tiny.platform.infrastructure.scheduling.delegation.NativeControlTransition.requireAuthorized("run-retry",runId);
        Long tenantId = requireCurrentTenantId();
        SchedulingChain chain = requireChainInTenant(chainId, tenantId);
        SchedulingChainRun failedRun = requireChainRunInTenant(chainId, runId, tenantId);
        if (!isRetryableChainRunStatus(failedRun.getStatus())) {
            throw SchedulingExceptions.operationNotAllowed("仅支持重试失败的运行实例");
        }
        return retryChainRunInternal(chain, failedRun);
    }

    /**
     * 执行 CHAIN（由 Quartz Job 调用，确保事务一致性）
     * @param chainId CHAIN ID
     * @param chainRunId CHAIN 运行实例 ID（手动触发时传递，定时触发时为 null）
     * @param chainVersionId CHAIN 版本 ID（手动触发时传递，定时触发时为 null）
     */
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public void executeChain(Long chainId, Long chainRunId, Long chainVersionId) {
        executeChain(SchedulingExecutionContext.builder()
                .executionTenantId(TenantContext.getActiveTenantId())
                .chainId(chainId)
                .chainRunId(chainRunId)
                .chainVersionId(chainVersionId)
                .triggerType(chainRunId != null && chainRunId > 0 ? "MANUAL" : "SCHEDULE")
                .build());
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public void executeChain(SchedulingExecutionContext executionContext) {
        if (executionContext == null || executionContext.getChainId() == null) {
            throw SchedulingExceptions.validation("执行 CHAIN 缺少 chainId");
        }
        Long previousTenantId = TenantContext.getActiveTenantId();
        String previousTenantSource = TenantContext.getTenantSource();
        try {
            applyExecutionContextTenant(executionContext);
            doExecuteChain(executionContext);
        } finally {
            restoreTenantContext(previousTenantId, previousTenantSource);
        }
    }

    private void doExecuteChain(SchedulingExecutionContext executionContext) {
        Long chainId = executionContext.getChainId();
        Long chainRunId = executionContext.getChainRunId();
        Long chainVersionId = executionContext.getChainVersionId();
        Long executionTenantId = executionContext.getExecutionTenantId();
        boolean isManualTrigger = (chainRunId != null && chainRunId > 0);
        logger.info("开始执行 CHAIN, executionTenantId: {}, chainId: {}, chainRunId: {}, triggerType: {}, isManualTrigger: {}",
                executionTenantId,
                chainId,
                chainRunId,
                executionContext.getTriggerType(),
                isManualTrigger);

        SchedulingChain chain = findChainByRuntimeTenant(chainId, executionTenantId)
                .orElseThrow(() -> SchedulingExceptions.notFound("CHAIN不存在: %s", chainId));

        if (!isManualTrigger && !chain.getEnabled()) {
            logger.warn("CHAIN已禁用，跳过执行, chainId: {}", chainId);
            if (isManualTrigger && chainRunId != null && chainRunId > 0) {
                Optional<SchedulingChainRun> existingRun = findChainRunByRuntimeTenant(chainRunId, executionTenantId);
                existingRun.ifPresent(run -> {
                    run.setStatus("CANCELLED");
                    run.setEndTime(LocalDateTime.now());
                    chainRunRepository.save(run);
                });
            }
            return;
        }

        if (!isManualTrigger && chain.getFixedRateSeconds()==null && (chain.getCronExpression()==null || chain.getCronExpression().isBlank())) return;
        if (!isManualTrigger && chainRunRepository.countUnhandledScheduleFailures(chainId, executionTenantId) > 0) return;
        SchedulingChainVersion version;
        SchedulingChainRun run;

        if (isManualTrigger) {
            // 手动触发：使用已存在的 chainRun 和 chainVersion
            if (chainRunId == null || chainRunId <= 0) {
                throw SchedulingExceptions.validation("手动触发时 chainRunId 不能为空");
            }
            run = findChainRunByRuntimeTenant(chainRunId, executionTenantId)
                    .orElseThrow(() -> SchedulingExceptions.notFound("CHAIN运行实例不存在: %s", chainRunId));
            Long versionId = (chainVersionId != null && chainVersionId > 0) ? chainVersionId : run.getChainVersionId();
            if (versionId == null) {
                throw SchedulingExceptions.validation("CHAIN版本ID不能为空");
            }
            version = findChainVersionByRuntimeTenant(versionId, executionTenantId)
                    .filter(candidate -> Objects.equals(candidate.getChainId(), chainId))
                    .orElseThrow(() -> SchedulingExceptions.notFound("CHAIN版本不存在: %s", versionId));

            // 更新运行状态
            run.setStatus("RUNNING");
            run.setStartTime(LocalDateTime.now());
            run = chainRunRepository.save(run);
        } else {
            // 定时触发：创建新的 chainRun
            if (!"NEW".equals(chain.getExecutionStrategy())) {
                chain = chainRepository.lockForDispatch(chainId, executionTenantId).orElseThrow();
                if (resumeChainIfEligible(chain) != null) return;
            }
            version = findActiveChainVersionByRuntimeTenant(chainId, chain.getTenantId())
                    .orElseThrow(() -> SchedulingExceptions.notFound("CHAIN没有激活版本: %s", chainId));

            run = new SchedulingChainRun();
            run.setChainId(chainId);
            run.setChainVersionId(version.getId());
            run.setRunNo(UUID.randomUUID().toString());
            run.setTenantId(chain.getTenantId());
            run.setTriggerType(StringUtils.hasText(executionContext.getTriggerType()) ? executionContext.getTriggerType() : "SCHEDULE");
            run.setTriggeredBy(StringUtils.hasText(executionContext.getUsername()) ? executionContext.getUsername() : "Quartz Scheduler");
            run.setStatus("RUNNING");
            run.setStartTime(LocalDateTime.now());
            TaskChainPolicy.snapshot(chain, run, objectMapper, java.time.Instant.now());
            run = chainRunRepository.save(run);
        }

        // 创建任务实例（根据 CHAIN 节点和依赖关系创建）
        List<SchedulingTaskInstance> instances = createChainTaskInstances(run, version);
        taskInstanceRepository.saveAllAndFlush(instances);
        if(isManualTrigger)instanceAuthorization.deriveGraph(run,instances);
        else instanceAuthorization.scheduledGraph(run,instances);
        chainRunRepository.saveAndFlush(run);
        taskInstanceRepository.saveAllAndFlush(instances);
        dispatchAfterCommit(null, run.getId());

        logger.info("CHAIN执行完成, chainId: {}, runId: {}", chainId, run.getId());
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public void pauseFailedChainSchedule(Long runId, Long tenantId) {
        SchedulingChainRun run = findChainRunByRuntimeTenant(runId, tenantId).orElseThrow();
        SchedulingChain chain = chainRepository.lockForDispatch(run.getChainId(), tenantId).orElseThrow();
        if (run.isFailureScheduleHandled() || !Set.of("FAILED","PARTIAL_FAILED").contains(run.getStatus())
                || !"STOP".equals(run.getFailureScheduleStrategySnapshot())) return;
        chain.setEnabled(false);
        chainRepository.save(chain);
        run.setFailureScheduleHandled(true);
        chainRunRepository.save(run);
        runQuartzOperationAfterCommit("关闭失败任务链自动调度失败", () -> quartzSchedulerService.deleteChainJob(chain.getId()));
        recordAudit("chain", chain.getId(), "FAILURE_STOP_SCHEDULE", Map.of("runId",runId), tenantId);
    }

    /** Caller holds the chain row lock. Never reconstruct completed nodes from current definitions. */
    private SchedulingChainRun resumeChainIfEligible(SchedulingChain chain) {
        List<SchedulingChainRun> candidates = chainRunRepository.findResumeCandidates(chain.getId(), chain.getTenantId(), org.springframework.data.domain.PageRequest.of(0, 1));
        if (candidates.isEmpty()) return null;
        SchedulingChainRun run = candidates.get(0);
        if ("RESUME_TODAY".equals(chain.getExecutionStrategy()) && !TaskChainPolicy.isToday(run, chain, java.time.Instant.now())) return null;
        List<SchedulingTaskInstance> instances = taskInstanceRepository.findByChainRunId(run.getId());
        if (instances.isEmpty()) throw SchedulingExceptions.operationNotAllowed("原批次缺少节点快照，不能安全恢复");
        if (instances.stream().anyMatch(i -> i.isExecutionActive() || Set.of("RUNNING","RESERVED").contains(i.getStatus())))
            throw SchedulingExceptions.operationNotAllowed("旧执行尚未确认退出，不能恢复批次");
        Set<String> hasUpstream = findChainEdgesByRuntimeTenant(run.getChainVersionId(), run.getTenantId()).stream()
                .map(SchedulingChainEdge::getToNodeCode).collect(Collectors.toSet());
        for (SchedulingTaskInstance instance : instances) {
            if ("SUCCESS".equals(instance.getStatus())) continue;
            instanceAuthorization.authorize(instance,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.DISPATCH);
            instance.setStatus("PENDING");
            instance.setScheduledAt(hasUpstream.contains(instance.getNodeCode()) ? null : LocalDateTime.now());
            instance.setNextRetryAt(null); instance.setLockedBy(null); instance.setLockTime(null);
            instance.setErrorMessage(null);
            instance.setAttemptNo(instance.getAttemptNo() == null ? 1 : instance.getAttemptNo() + 1);
        }
        taskInstanceRepository.saveAll(instances);
        run.setStatus("RUNNING"); run.setEndTime(null);
        run.setFailureScheduleHandled(false);
        chainRunRepository.save(run);
        recordAudit("chain", chain.getId(), "RESUME", Map.of("runId", run.getId(), "strategy", chain.getExecutionStrategy()), chain.getTenantId());
        return run;
    }

    /**
     * 创建 CHAIN 任务实例
     * 根据 CHAIN 版本中的节点和依赖关系创建任务实例
     */
    private List<SchedulingTaskInstance> createChainTaskInstances(
            SchedulingChainRun run,
            SchedulingChainVersion version) {

        // 1. 获取版本下的所有节点。平台运行域只读取 tenant_id IS NULL 的节点。
        Long tenantId = run.getTenantId();
        List<SchedulingChainNode> nodes = findChainTasksByRuntimeTenant(version.getId(), tenantId);
        if (nodes.isEmpty()) {
            logger.warn("CHAIN版本 {} 没有节点", version.getId());
            return List.of();
        }

        // 2. 获取所有边（依赖关系）。平台运行域只读取 tenant_id IS NULL 的边。
        List<SchedulingChainEdge> edges = findChainEdgesByRuntimeTenant(version.getId(), tenantId);

        // 3. 构建依赖图：找出每个节点的上游节点
        Map<String, List<String>> upstreamMap = new HashMap<>();
        Set<String> allNodeCodes = nodes.stream()
                .map(SchedulingChainNode::getNodeCode)
                .collect(Collectors.toSet());

        for (SchedulingChainEdge edge : edges) {
            upstreamMap.computeIfAbsent(edge.getToNodeCode(), k -> new ArrayList<>())
                    .add(edge.getFromNodeCode());
        }

        // 4. 找出没有上游节点的节点（起始节点）
        Set<String> startNodes = allNodeCodes.stream()
                .filter(nodeCode -> !upstreamMap.containsKey(nodeCode) || upstreamMap.get(nodeCode).isEmpty())
                .collect(Collectors.toSet());

        // 5. 为每个节点创建任务实例
        List<SchedulingTaskInstance> instances = new ArrayList<>();
        String originTraceparent = TaskTrace.capture(tracer);
        LocalDateTime now = LocalDateTime.now();
        Map<Long, SchedulingTask> tasksById = nodes.stream()
                .filter(n->"TASK".equals(n.getNodeType()))
                .map(SchedulingChainNode::getTaskId)
                .distinct()
                .collect(Collectors.toMap(taskId -> taskId, taskId -> requireTaskInTenant(taskId, run.getTenantId())));

        for (SchedulingChainNode node : nodes) {
            if(!"TASK".equals(node.getNodeType())) {
                SchedulingTaskInstance control=new SchedulingTaskInstance();
                control.setOriginTraceparent(originTraceparent);
                control.setChainRunId(run.getId()); control.setChainId(run.getChainId()); control.setChainVersionId(version.getId());
                control.setNodeCode(node.getNodeCode()); control.setTenantId(run.getTenantId()); control.setNodeType(node.getNodeType());
                var snapshot=objectMapper.createObjectNode().put("nodeType",node.getNodeType());
                if(node.getChildVersionId()!=null) snapshot.put("childVersionId",node.getChildVersionId());
                if(node.getTimeoutSec()!=null) snapshot.put("timeoutSec",node.getTimeoutSec());
                snapshot.set("config",objectMapper.readTree(Objects.requireNonNullElse(node.getControlConfig(),"{}")));
                control.setExecutionSnapshot(objectMapper.writeValueAsString(snapshot));
                control.setParams(TaskChainPolicy.nodeParams(run,"{}",node.getOverrideParams(),objectMapper));
                instances.add(control); continue;
            }
            SchedulingTask task = tasksById.get(node.getTaskId());
            SchedulingTaskType taskType = resolveExecutionDefinition(task, run.getTenantId());
            SchedulingTaskInstance instance = new SchedulingTaskInstance();
            instance.setOriginTraceparent(originTraceparent);
            instance.setChainRunId(run.getId());
            instance.setChainId(run.getChainId());
            instance.setChainVersionId(version.getId());
            instance.setNodeCode(node.getNodeCode());
            instance.setConcurrencyKey(resolveConcurrencyKey(node, node.getTaskId()));
            instance.setTaskId(node.getTaskId());
            instance.setTenantId(run.getTenantId());
            instance.setAttemptNo(1);
            instance.setExecutionSnapshot(serializeExecutionSnapshot(task, taskType));

            // 如果是起始节点，立即调度；否则等待依赖完成
            if (startNodes.contains(node.getNodeCode())) {
                instance.setStatus("PENDING");
                instance.setScheduledAt(now);
            } else {
                instance.setStatus("PENDING");
                instance.setScheduledAt(null); // 等待依赖完成后再调度
            }

            // 设置参数（合并节点覆盖参数和任务默认参数）
            instance.setParams(TaskChainPolicy.nodeParams(run, task.getParams(), node.getOverrideParams(), objectMapper));

            instances.add(instance);
        }

        logger.info("为 CHAIN Run {} 创建了 {} 个任务实例", run.getId(), instances.size());
        return instances;
    }

    // ==================== CHAIN 节点调度 ====================

    /** Called by the control coordinator while holding the parent instance row lock. */
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public SchedulingChainRun startChildRun(SchedulingTaskInstance parent,Long versionId) {
        instanceAuthorization.require(parent,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.DOWNSTREAM);
        var version=findChainVersionByRuntimeTenant(versionId,parent.getTenantId())
            .filter(v->v.getActivatedAt()!=null).orElseThrow(()->SchedulingExceptions.validation("子链发布版本不存在"));
        var chain=findChainByRuntimeTenant(version.getChainId(),parent.getTenantId()).orElseThrow();
        var run=new SchedulingChainRun(); run.setTenantId(parent.getTenantId()); run.setChainId(chain.getId()); run.setChainVersionId(versionId);
        run.setRunNo(UUID.randomUUID().toString()); run.setStatus("RUNNING"); run.setStartTime(LocalDateTime.now());
        run.setTriggerType("SUBCHAIN"); run.setTriggeredBy("parent-instance:"+parent.getId());
        TaskChainPolicy.snapshot(chain,run,objectMapper,java.time.Instant.now());
        var params=TaskChainPolicy.object(run.getChainParamsSnapshot(),objectMapper);
        params.putAll(TaskChainPolicy.object(parent.getParams(),objectMapper));
        run.setChainParamsSnapshot(objectMapper.writeValueAsString(params));
        run=chainRunRepository.saveAndFlush(run);
        var instances=createChainTaskInstances(run,version);
        taskInstanceRepository.saveAllAndFlush(instances);
        instanceAuthorization.inheritGraph(parent,run,instances);
        chainRunRepository.saveAndFlush(run);
        taskInstanceRepository.saveAllAndFlush(instances);
        return run;
    }



    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public void triggerNode(Long chainId, Long runId, Long nodeId) {
        com.tiny.platform.infrastructure.scheduling.delegation.NativeControlTransition.requireAuthorized("node-trigger",runId);
        Long tenantId = requireCurrentTenantId();
        SchedulingChain chain = requireChainInTenant(chainId, tenantId);
        SchedulingChainNode node = requireChainNodeForChain(chainId, nodeId, tenantId);
        SchedulingChainVersion version = requireChainVersionInTenant(chainId, node.getChainVersionId(), tenantId);
        SchedulingChainRun run = requireChainRunInTenant(chainId, runId, tenantId);
        if (!"RUNNING".equals(run.getStatus())) {
            throw SchedulingExceptions.operationNotAllowed("仅支持在RUNNING运行中触发节点");
        }
        triggerNodeInternal(chain, node, version, run);
    }



    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public void retryNode(Long chainId, Long runId, Long nodeId) {
        com.tiny.platform.infrastructure.scheduling.delegation.NativeControlTransition.requireAuthorized("node-retry",runId);
        Long tenantId = requireCurrentTenantId();
        SchedulingChain chain = requireChainInTenant(chainId, tenantId);
        SchedulingChainNode node = requireChainNodeForChain(chainId, nodeId, tenantId);
        SchedulingChainVersion version = requireChainVersionInTenant(chainId, node.getChainVersionId(), tenantId);
        SchedulingChainRun run = requireChainRunInTenant(chainId, runId, tenantId);
        retryNodeInternal(chain, node, version, run);
    }



    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public void pauseNode(Long chainId, Long runId, Long nodeId) {
        com.tiny.platform.infrastructure.scheduling.delegation.NativeControlTransition.requireAuthorized("node-pause",runId);
        Long tenantId = requireCurrentTenantId();
        SchedulingChain chain = requireChainInTenant(chainId, tenantId);
        SchedulingChainNode node = requireChainNodeForChain(chainId, nodeId, tenantId);
        SchedulingChainRun run = requireChainRunInTenant(chainId, runId, tenantId);
        pauseNodeInternal(chain, node, run);
    }



    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public void resumeNode(Long chainId, Long runId, Long nodeId) {
        com.tiny.platform.infrastructure.scheduling.delegation.NativeControlTransition.requireAuthorized("node-resume",runId);
        Long tenantId = requireCurrentTenantId();
        SchedulingChain chain = requireChainInTenant(chainId, tenantId);
        SchedulingChainNode node = requireChainNodeForChain(chainId, nodeId, tenantId);
        SchedulingChainRun run = requireChainRunInTenant(chainId, runId, tenantId);
        resumeNodeInternal(chain, node, run);
    }

    private SchedulingChainNode requireChainNodeForChain(Long chainId, Long nodeId, Long tenantId) {
        SchedulingChainNode node = chainTaskRepository.findById(nodeId)
                .orElseThrow(() -> SchedulingExceptions.notFound("节点不存在: %s", nodeId));
        requireChainVersionInTenant(chainId, node.getChainVersionId(), tenantId);
        return node;
    }

    private SchedulingChainRun createManualNodeTriggerRun(SchedulingChain chain, SchedulingChainVersion version) {
        SchedulingChainRun newRun = new SchedulingChainRun();
        newRun.setChainId(chain.getId());
        newRun.setChainVersionId(version.getId());
        newRun.setRunNo(UUID.randomUUID().toString());
        newRun.setTenantId(chain.getTenantId());
        newRun.setTriggerType("MANUAL");
        newRun.setTriggeredBy(resolveCurrentActor());
        newRun.setStatus("RUNNING");
        newRun.setStartTime(LocalDateTime.now());
        return chainRunRepository.save(newRun);
    }

    private void triggerNodeInternal(
            SchedulingChain chain,
            SchedulingChainNode node,
            SchedulingChainVersion version,
            SchedulingChainRun run) {
        if(!"TASK".equals(node.getNodeType())) throw SchedulingExceptions.operationNotAllowed("控制节点由编排自动推进，不能单独触发");
        if(controlRuntime!=null) controlRuntime.assertNotConsumed(run.getId(),node.getNodeCode(),run.getTenantId());
        SchedulingTaskInstance instance=taskInstanceRepository.findTopByChainRunIdAndNodeCodeOrderByIdDesc(run.getId(),node.getNodeCode()).filter(existing->"PENDING".equals(existing.getStatus())).orElseThrow(()->SchedulingExceptions.operationNotAllowed("仅可派发固定运行中已有的 PENDING 尝试；失败重跑使用独立 retry 命令"));
        var recovered=dispatchDiagnostics.recoverNodeTrigger(instance);
        instance.setScheduledAt(LocalDateTime.now());instance.setLockedBy(null);instance.setLockTime(null);instance.setNextRetryAt(null);
        instance=taskInstanceRepository.saveAndFlush(instance);
        dispatchAfterCommit(instance.getId(),null);

        logger.info("节点触发成功, chainId: {}, chainRunId: {}, nodeId: {}, instanceId: {}",
                chain.getId(), run.getId(), node.getId(), instance.getId());
        Map<String, Object> detail = new HashMap<>();
        detail.put("chainRunId", run.getId());
        detail.put("instanceId", instance.getId());
        recovered.ifPresent(value->{detail.put("dispatchRecovery",true);detail.put("previousDispatchReason",value.previousReason());detail.put("dispatchRevision",Long.toString(value.revision()));});
        recordAudit("chain_node", node.getId(), "TRIGGER_NODE", detail, chain.getTenantId());
    }

    private void retryNodeInternal(
            SchedulingChain chain,
            SchedulingChainNode node,
            SchedulingChainVersion version,
            SchedulingChainRun run) {
        if(!"TASK".equals(node.getNodeType())) throw SchedulingExceptions.operationNotAllowed("控制节点不支持隐式重跑子链，请发起新的任务链运行");
        if(controlRuntime!=null) controlRuntime.assertNotConsumed(run.getId(),node.getNodeCode(),run.getTenantId());
        SchedulingTaskInstance failedInstance = taskInstanceRepository
                .findTopByChainRunIdAndNodeCodeOrderByIdDesc(run.getId(), node.getNodeCode())
                .filter(instance -> "FAILED".equals(instance.getStatus()))
                .orElseThrow(() -> SchedulingExceptions.notFound("未找到最新失败的任务实例"));

        SchedulingTaskInstance retryInstance = new SchedulingTaskInstance();
        String retryOrigin = TaskTrace.capture(tracer);
        retryInstance.setOriginTraceparent(retryOrigin == null ? failedInstance.getOriginTraceparent() : retryOrigin);
        retryInstance.setChainRunId(run.getId());
        retryInstance.setChainId(chain.getId());
        retryInstance.setChainVersionId(version.getId());
        retryInstance.setNodeCode(node.getNodeCode());
        retryInstance.setNodeType(failedInstance.getNodeType());
        retryInstance.setConcurrencyKey(resolveConcurrencyKey(node, node.getTaskId()));
        retryInstance.setTaskId(node.getTaskId());
        retryInstance.setTenantId(run.getTenantId());
        retryInstance.setAttemptNo((failedInstance.getAttemptNo() != null ? failedInstance.getAttemptNo() : 0) + 1);
        retryInstance.setStatus("PENDING");
        retryInstance.setScheduledAt(LocalDateTime.now());
        retryInstance.setParams(failedInstance.getParams());
        retryInstance.setExecutionSnapshot(failedInstance.getExecutionSnapshot());
        retryInstance = taskInstanceRepository.saveAndFlush(retryInstance);
        instanceAuthorization.deriveGraph(run, List.of(retryInstance));
        taskInstanceRepository.saveAndFlush(retryInstance);

        if (!"RUNNING".equals(run.getStatus())) {
            run.setStatus("RUNNING");
            run.setEndTime(null);
            chainRunRepository.save(run);
        }

        List<String> downstreamNodeCodes = chainEdgeRepository
                .findByChainVersionIdAndFromNodeCode(version.getId(), node.getNodeCode())
                .stream()
                .map(SchedulingChainEdge::getToNodeCode)
                .collect(Collectors.toList());
        if (!downstreamNodeCodes.isEmpty()) {
            List<SchedulingTaskInstance> runInstances = taskInstanceRepository.findByChainRunId(run.getId());
            Set<String> downstreamSet = new HashSet<>(downstreamNodeCodes);
            for (SchedulingTaskInstance inst : runInstances) {
                if ("SKIPPED".equals(inst.getStatus()) && inst.getNodeCode() != null && downstreamSet.contains(inst.getNodeCode())) {
                    instanceAuthorization.authorize(inst,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.DISPATCH);
                    inst.setStatus("PENDING");
                    inst.setScheduledAt(null);
                    inst.setNextRetryAt(null);
                    taskInstanceRepository.save(inst);
                    logger.info("节点重试时恢复下游实例为 PENDING, instanceId: {}, nodeCode: {}", inst.getId(), inst.getNodeCode());
                }
            }
        }

        logger.info("节点重试成功, chainId: {}, chainRunId: {}, nodeId: {}, instanceId: {}",
                chain.getId(), run.getId(), node.getId(), retryInstance.getId());
        Map<String, Object> detail = new HashMap<>();
        detail.put("chainRunId", run.getId());
        detail.put("instanceId", retryInstance.getId());
        recordAudit("chain_node", node.getId(), "RETRY_NODE", detail, chain.getTenantId());
    }

    private void pauseNodeInternal(
            SchedulingChain chain,
            SchedulingChainNode node,
            SchedulingChainRun run) {
        SchedulingTaskInstance instance = taskInstanceRepository
                .findTopByChainRunIdAndNodeCodeAndStatusInOrderByIdDesc(
                        run.getId(),
                        node.getNodeCode(),
                        List.of("PENDING", "RESERVED", "PAUSED"))
                .orElseThrow(() -> SchedulingExceptions.notFound("未找到可暂停的任务实例"));
        int pausedCount = 1;
        if ("PENDING".equals(instance.getStatus()) || "RESERVED".equals(instance.getStatus())) {
            instance.setLockedBy(null);
            instance.setLockTime(null);
            instanceAuthorization.invalidateExecutionLease(instance);
            instance.setStatus("PAUSED");
            taskInstanceRepository.save(instance);
        }

        logger.info("节点暂停成功, chainId: {}, chainRunId: {}, nodeId: {}, 暂停实例数: {}",
                chain.getId(), run.getId(), node.getId(), pausedCount);
        recordAudit("chain_node", node.getId(), "PAUSE_NODE",
                Map.of("chainRunId", run.getId(), "pausedInstances", pausedCount), chain.getTenantId());
    }

    private void resumeNodeInternal(
            SchedulingChain chain,
            SchedulingChainNode node,
            SchedulingChainRun run) {
        SchedulingTaskInstance instance = taskInstanceRepository
                .findTopByChainRunIdAndNodeCodeAndStatusOrderByIdDesc(run.getId(), node.getNodeCode(), "PAUSED")
                .orElseThrow(() -> SchedulingExceptions.notFound("未找到可恢复的任务实例"));
        instanceAuthorization.authorize(instance,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.DISPATCH);
        instance.setStatus("PENDING");
        instance.setScheduledAt(LocalDateTime.now());
        instance.setLockedBy(null);
        instance.setLockTime(null);
        taskInstanceRepository.save(instance);
        int resumedCount = 1;

        logger.info("节点恢复成功, chainId: {}, chainRunId: {}, nodeId: {}, 恢复实例数: {}",
                chain.getId(), run.getId(), node.getId(), resumedCount);
        recordAudit("chain_node", node.getId(), "RESUME_NODE",
                Map.of("chainRunId", run.getId(), "resumedInstances", resumedCount), chain.getTenantId());
    }

    // ==================== 运行历史 ====================















    // ==================== 审计与监控 ====================



    /**
     * 同步 CHAIN 的 Cron 配置到 Quartz（以数据库为准）。
     * 任务链禁用或无调度配置时删除 Quartz Job；未发布时不注册调度。
     * 事务存在时在 afterCommit 执行，避免 DB 回滚但 Quartz 已经更新。
     */
    private void syncChainCronToQuartz(SchedulingChain chain) {
        runQuartzOperationAfterCommit("同步定时调度失败", () -> {
            if (!Boolean.TRUE.equals(chain.getEnabled())) {
                quartzSchedulerService.deleteChainJob(chain.getId());
                return;
            }
            String cronExpression = chain.getCronExpression();
            if (chain.getFixedRateSeconds()==null && (cronExpression == null || cronExpression.trim().isEmpty())) {
                // 删除 Quartz Job
                quartzSchedulerService.deleteChainJob(chain.getId());
            } else {
                if (!hasActiveChainVersion(chain.getId())) {
                    logger.warn("CHAIN {} 未找到 ACTIVE 版本，跳过 Quartz 定时调度同步并删除已有 Job", chain.getId());
                    quartzSchedulerService.deleteChainJob(chain.getId());
                    return;
                }
                // 创建或更新 Quartz Job（从 DB 读取）
                quartzSchedulerService.createOrUpdateChainJob(chain, cronExpression, chain.getCronTimezone());
            }
        });
    }

    private void ensureChainHasActiveVersion(Long chainId) {
        if (!hasActiveChainVersion(chainId)) {
            throw SchedulingExceptions.operationNotAllowed("CHAIN尚无ACTIVE版本，无法启用定时调度，请先创建并激活版本");
        }
    }

    private boolean hasActiveChainVersion(Long chainId) {
        return findActiveChainVersionByRuntimeTenant(chainId, requireCurrentTenantId()).isPresent();
    }


    private boolean isRetryableChainRunStatus(String status) {
        return "FAILED".equals(status) || "PARTIAL_FAILED".equals(status);
    }

    private int cancelChainRun(SchedulingChainRun run) {
        run.setStatus("CANCELLED");
        run.setEndTime(LocalDateTime.now());
        chainRunRepository.save(run);

        List<SchedulingTaskInstance> instances = taskInstanceRepository.findByChainRunId(run.getId());
        int cancelledInstances = 0;
        for (SchedulingTaskInstance inst : instances) {
            String s = inst.getStatus();
            if (!Set.of("SUCCESS","FAILED","CANCELLED","SKIPPED").contains(s)) {
                inst.setStatus("CANCELLED");
                inst.setLockedBy(null);
                inst.setLockTime(null);
                inst.setScheduledAt(null);
                inst.setNextRetryAt(null);
                instanceAuthorization.invalidateExecutionLease(inst);
                cancelledInstances++;
            }
        }
        if (!instances.isEmpty()) {
            taskInstanceRepository.saveAll(instances);
        }
        return cancelledInstances;
    }

    private SchedulingChainRun retryChainRunInternal(SchedulingChain chain, SchedulingChainRun failedRun) {
        String actor = resolveCurrentActor();
        if (!StringUtils.hasText(actor)) {
            actor = failedRun.getTriggeredBy();
        }
        SchedulingChainRun retryRun = new SchedulingChainRun();
        retryRun.setChainId(chain.getId());
        retryRun.setChainVersionId(failedRun.getChainVersionId());
        retryRun.setRunNo(UUID.randomUUID().toString());
        retryRun.setTenantId(failedRun.getTenantId());
        retryRun.setTriggerType("RETRY");
        retryRun.setTriggeredBy(actor);
        retryRun.setStatus("RUNNING");
        retryRun.setStartTime(LocalDateTime.now());
        retryRun.setAuthorizationParentId(failedRun.getAuthorizationParentId());
        retryRun.setAuthorizationSubjectId(failedRun.getAuthorizationSubjectId());
        retryRun.setBatchDate(failedRun.getBatchDate());
        retryRun.setChainParamsSnapshot(failedRun.getChainParamsSnapshot());
        retryRun.setFailureScheduleStrategySnapshot(failedRun.getFailureScheduleStrategySnapshot());
        retryRun = chainRunRepository.save(retryRun);

        logger.info("开始重试 CHAIN, chainId: {}, sourceRunId: {}, retryRunId: {}", chain.getId(), failedRun.getId(), retryRun.getId());

        SchedulingChainVersion fixed=chainVersionRepository.findByIdAndTenantId(failedRun.getChainVersionId(),failedRun.getTenantId()).orElseThrow(()->SchedulingExceptions.notFound("固定发布版本不存在"));
        if(fixed.getActivatedAt()==null||!Set.of("ACTIVE","ARCHIVED").contains(fixed.getStatus()))throw SchedulingExceptions.operationNotAllowed("仅可重试固定已发布版本");
        retryRun=chainRunRepository.saveAndFlush(retryRun);
        var delegated=createChainTaskInstances(retryRun,fixed);taskInstanceRepository.saveAllAndFlush(delegated);
        instanceAuthorization.deriveGraph(retryRun,delegated);
        taskInstanceRepository.saveAllAndFlush(delegated);chainRunRepository.saveAndFlush(retryRun);
        dispatchAfterCommit(null,retryRun.getId());

        Map<String, Object> detail = new HashMap<>();
        detail.put("retryRunId", retryRun.getId());
        detail.put("sourceRunId", failedRun.getId());
        recordAudit("chain", chain.getId(), "RETRY", detail, chain.getTenantId());
        return retryRun;
    }

    /**
     * 判断加入边 (fromNodeCode, toNodeCode) 是否会在当前版本的 CHAIN 中形成环。
     * 策略：加载当前版本所有边并加上新边构建有向图，仅从 toNode 做 DFS（不遍历全图），
     * 若能到达 fromNode 则存在环。图很大时可考虑按 versionId 缓存邻接表并在增删边时失效。
     */
    private boolean wouldCreateCycle(Long versionId, String fromNodeCode, String toNodeCode) {
        List<SchedulingChainEdge> edges = chainEdgeRepository.findByChainVersionId(versionId);
        Map<String, List<String>> adj = new HashMap<>();
        for (SchedulingChainEdge e : edges) {
            adj.computeIfAbsent(e.getFromNodeCode(), k -> new ArrayList<>()).add(e.getToNodeCode());
        }
        adj.computeIfAbsent(fromNodeCode, k -> new ArrayList<>()).add(toNodeCode);

        Set<String> visited = new HashSet<>();
        Deque<String> stack = new ArrayDeque<>();
        stack.push(toNodeCode);
        while (!stack.isEmpty()) {
            String u = stack.pop();
            if (u.equals(fromNodeCode)) {
                return true;
            }
            if (visited.add(u)) {
                for (String v : adj.getOrDefault(u, Collections.emptyList())) {
                    if (!visited.contains(v)) {
                        stack.push(v);
                    }
                }
            }
        }
        return false;
    }

    /**
     * 解析 KEYED 并发键：parallelGroup 优先，否则 nodeCode，否则 TASK-&lt;taskId&gt;。最长 128 字符。
     */
    private static String resolveConcurrencyKey(SchedulingChainNode node, Long taskId) {
        String key = null;
        if (node.getParallelGroup() != null && !node.getParallelGroup().isBlank()) {
            key = node.getParallelGroup();
        } else if (node.getNodeCode() != null && !node.getNodeCode().isBlank()) {
            key = node.getNodeCode();
        } else if (taskId != null) {
            key = "TASK-" + taskId;
        }
        if (key == null) {
            return null;
        }
        return key.length() > 128 ? key.substring(0, 128) : key;
    }

    /**
     * 使用 Quartz CronExpression 校验，与 Quartz 调度器及前端设计器（Quartz 风格，含 L/? 等）一致。
     */
    private void validateCronExpression(String cronExpression) {
        if (cronExpression == null || cronExpression.trim().isEmpty()) {
            return;
        }
        String trimmed = cronExpression.trim();
        if (!CronExpression.isValidExpression(trimmed)) {
            throw SchedulingExceptions.validation("Cron 表达式无效: %s", trimmed);
        }
    }
}
