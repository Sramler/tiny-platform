package com.tiny.platform.infrastructure.scheduling.repository;

import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskInstance;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Repository
public interface SchedulingTaskInstanceRepository extends JpaRepository<SchedulingTaskInstance, Long>, JpaSpecificationExecutor<SchedulingTaskInstance> {
    @Modifying
    @Query(value = """
            UPDATE scheduling_task_instance ti
            JOIN scheduling_task_instance blocker ON blocker.task_id = ti.task_id
              AND (blocker.status IN ('RESERVED', 'RUNNING') OR blocker.execution_active=TRUE) AND blocker.id <> ti.id
              AND blocker.tenant_id <=> ti.tenant_id
            SET ti.status = 'FAILED', ti.error_message = 'BLOCK_DISCARDED: 同一任务正在执行，本次调度已丢弃',
                ti.locked_by = NULL, ti.lock_time = NULL
            WHERE ti.id = :id AND ti.status = 'PENDING' AND ti.tenant_id <=> :tenantId
            """, nativeQuery = true)
    int discardBlockedSingleton(@Param("id") Long id, @Param("tenantId") Long tenantId);
    List<SchedulingTaskInstance> findByChainRunId(Long chainRunId);

    List<SchedulingTaskInstance> findByChainRunIdAndTenantId(Long chainRunId, Long tenantId);
    
    List<SchedulingTaskInstance> findByChainRunIdAndNodeCode(Long chainRunId, String nodeCode);

    Optional<SchedulingTaskInstance> findTopByChainRunIdAndNodeCodeOrderByIdDesc(Long chainRunId, String nodeCode);

    Optional<SchedulingTaskInstance> findTopByChainRunIdAndNodeCodeAndStatusOrderByIdDesc(
            Long chainRunId,
            String nodeCode,
            String status);

    Optional<SchedulingTaskInstance> findTopByChainRunIdAndNodeCodeAndStatusInOrderByIdDesc(
            Long chainRunId,
            String nodeCode,
            Collection<String> statuses);
    
    List<SchedulingTaskInstance> findByStatusAndScheduledAtLessThanEqual(String status, LocalDateTime scheduledAt);

    Page<SchedulingTaskInstance> findByStatusAndScheduledAtLessThanEqual(String status, LocalDateTime scheduledAt, Pageable pageable);

    /**
     * 查询可被 Worker 拾取的 PENDING 任务：已到调度时间且已到重试时间（若有）。
     * 条件：status='PENDING' AND scheduled_at<=scheduledAtLimit AND (next_retry_at IS NULL OR next_retry_at<=nextRetryAtLimit)
     */
    @Query("SELECT ti FROM SchedulingTaskInstance ti WHERE ti.nodeType = 'TASK' AND ti.status = :status AND ti.dispatchState IN ('READY','RETRY') AND (ti.dispatchNextAt IS NULL OR ti.dispatchNextAt <= :nextRetryAtLimit) AND ti.scheduledAt <= :scheduledAtLimit AND (ti.nextRetryAt IS NULL OR ti.nextRetryAt <= :nextRetryAtLimit) ORDER BY ti.scheduledAt ASC")
    Page<SchedulingTaskInstance> findPendingReadyForExecution(
            @Param("status") String status,
            @Param("scheduledAtLimit") LocalDateTime scheduledAtLimit,
            @Param("nextRetryAtLimit") LocalDateTime nextRetryAtLimit,
            Pageable pageable);

    Optional<SchedulingTaskInstance> findByIdAndTenantId(Long id, Long tenantId);

    Optional<SchedulingTaskInstance> findByIdAndStatus(Long id, String status);

    boolean existsByTaskId(Long taskId);

    boolean existsByChainRunIdAndNodeCodeAndStatusIn(Long chainRunId, String nodeCode, Iterable<String> statuses);

    boolean existsByTaskIdAndStatusIn(Long taskId, Iterable<String> statuses);

    boolean existsByTaskIdAndNodeCodeAndStatusIn(Long taskId, String nodeCode, Iterable<String> statuses);

    /** KEYED 并发：按 taskId + concurrencyKey 统计活跃实例 */
    boolean existsByTaskIdAndConcurrencyKeyAndStatusIn(Long taskId, String concurrencyKey, Iterable<String> statuses);

    /** 依赖检查：统计同一 CHAIN Run 下指定节点中至少有一个 SUCCESS 实例的不同节点数（一次 SQL） */
    @Query("SELECT COUNT(DISTINCT ti.nodeCode) FROM SchedulingTaskInstance ti WHERE ti.chainRunId = :chainRunId AND ti.nodeCode IN :nodeCodes AND ti.status = :status")
    long countDistinctNodeCodesByChainRunIdAndNodeCodeInAndStatus(
            @Param("chainRunId") Long chainRunId, @Param("nodeCodes") Collection<String> nodeCodes, @Param("status") String status);

    /** 下游调度：按 CHAIN Run + 节点编码列表查询 PENDING 且 scheduledAt 为空的实例 */
    List<SchedulingTaskInstance> findByChainRunIdAndNodeCodeInAndStatusAndScheduledAtIsNull(
            Long chainRunId, Collection<String> nodeCodes, String status);

    /** 僵尸回收：查询 status in (RESERVED,RUNNING) 且 lock_time < 指定时间的实例 */
    List<SchedulingTaskInstance> findByStatusInAndLockTimeBefore(Set<String> statuses, LocalDateTime lockTimeBefore);

    /** 僵尸回收：置为 PENDING、清空锁，并设 scheduledAt=now、nextRetryAt=null 以便立即重排；排除 error_message 含 TIMEOUT 的实例（与 result 分离，避免误伤正常返回值）。 */
    @Modifying
    @Query("UPDATE SchedulingTaskInstance e SET e.status = 'PENDING', e.lockedBy = null, e.lockTime = null, e.scheduledAt = :now, e.nextRetryAt = null WHERE e.executionActive = false AND e.status IN :statuses AND e.lockTime < :before AND (e.errorMessage IS NULL OR e.errorMessage NOT LIKE '%TIMEOUT%')")
    int recoverZombies(@Param("statuses") Set<String> statuses, @Param("before") LocalDateTime before, @Param("now") LocalDateTime now);

    @Modifying
    @Query("UPDATE SchedulingTaskInstance ti SET ti.status = :status, ti.lockedBy = :lockedBy, ti.lockTime = :lockTime WHERE ti.id = :id AND ti.status = 'PENDING' AND ti.dispatchState IN ('READY','RETRY') AND (ti.dispatchNextAt IS NULL OR ti.dispatchNextAt <= :lockTime)")
    int reserveTaskInstance(@Param("id") Long id, @Param("status") String status, @Param("lockedBy") String lockedBy, @Param("lockTime") LocalDateTime lockTime);

    @Modifying
    @Query(value = """
            UPDATE scheduling_task_instance ti
            LEFT JOIN scheduling_task_instance blocker
              ON blocker.chain_run_id = :chainRunId
             AND blocker.node_code = :nodeCode
             AND blocker.status IN ('RESERVED', 'RUNNING')
               SET ti.status = :status,
                   ti.locked_by = :lockedBy,
                   ti.lock_time = :lockTime
             WHERE ti.id = :id
               AND ti.status = 'PENDING'
               AND ti.dispatch_state IN ('READY','RETRY') AND (ti.dispatch_next_at IS NULL OR ti.dispatch_next_at <= :lockTime)
               AND blocker.id IS NULL
            """, nativeQuery = true)
    int reserveSequentialTaskInstance(
            @Param("id") Long id,
            @Param("status") String status,
            @Param("lockedBy") String lockedBy,
            @Param("lockTime") LocalDateTime lockTime,
            @Param("chainRunId") Long chainRunId,
            @Param("nodeCode") String nodeCode);

    @Modifying
    @Query(value = """
            UPDATE scheduling_task_instance ti
            LEFT JOIN scheduling_task_instance blocker
              ON blocker.task_id = :taskId
             AND blocker.status IN ('RESERVED', 'RUNNING')
               SET ti.status = :status,
                   ti.locked_by = :lockedBy,
                   ti.lock_time = :lockTime
             WHERE ti.id = :id
               AND ti.status = 'PENDING'
               AND ti.dispatch_state IN ('READY','RETRY') AND (ti.dispatch_next_at IS NULL OR ti.dispatch_next_at <= :lockTime)
               AND blocker.id IS NULL
            """, nativeQuery = true)
    int reserveSingletonTaskInstance(
            @Param("id") Long id,
            @Param("status") String status,
            @Param("lockedBy") String lockedBy,
            @Param("lockTime") LocalDateTime lockTime,
            @Param("taskId") Long taskId);

    @Modifying
    @Query(value = """
            UPDATE scheduling_task_instance ti
            LEFT JOIN scheduling_task_instance blocker
              ON blocker.task_id = :taskId
             AND blocker.concurrency_key = :concurrencyKey
             AND blocker.status IN ('RESERVED', 'RUNNING')
               SET ti.status = :status,
                   ti.locked_by = :lockedBy,
                   ti.lock_time = :lockTime
             WHERE ti.id = :id
               AND ti.status = 'PENDING'
               AND ti.dispatch_state IN ('READY','RETRY') AND (ti.dispatch_next_at IS NULL OR ti.dispatch_next_at <= :lockTime)
               AND blocker.id IS NULL
            """, nativeQuery = true)
    int reserveKeyedTaskInstance(
            @Param("id") Long id,
            @Param("status") String status,
            @Param("lockedBy") String lockedBy,
            @Param("lockTime") LocalDateTime lockTime,
            @Param("taskId") Long taskId,
            @Param("concurrencyKey") String concurrencyKey);
}
