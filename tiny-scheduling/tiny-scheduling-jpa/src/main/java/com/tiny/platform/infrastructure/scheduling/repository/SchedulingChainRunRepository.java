package com.tiny.platform.infrastructure.scheduling.repository;

import com.tiny.platform.infrastructure.scheduling.model.SchedulingChainRun;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.Collection;

@Repository
public interface SchedulingChainRunRepository extends JpaRepository<SchedulingChainRun, Long>, JpaSpecificationExecutor<SchedulingChainRun> {
    @Query("select r from SchedulingChainRun r where r.chainId=:chainId and (r.tenantId=:tenantId or (r.tenantId is null and :tenantId is null)) and (r.status in ('FAILED','PARTIAL_FAILED') or (r.status='RUNNING' and exists (select i.id from SchedulingTaskInstance i where i.chainRunId=r.id and i.status='PAUSED'))) order by r.id desc")
    List<SchedulingChainRun> findResumeCandidates(@Param("chainId") Long chainId, @Param("tenantId") Long tenantId, Pageable pageable);
    Optional<SchedulingChainRun> findByIdAndTenantId(Long id, Long tenantId);

    List<SchedulingChainRun> findByChainId(Long chainId);
    @Query("select r from SchedulingChainRun r where r.status in ('FAILED','PARTIAL_FAILED') and r.failureScheduleStrategySnapshot='STOP' and r.failureScheduleHandled=false order by r.id")
    List<SchedulingChainRun> findUnhandledScheduleFailures(Pageable pageable);
    @Query("select count(r) from SchedulingChainRun r where r.chainId=:chainId and (r.tenantId=:tenantId or (r.tenantId is null and :tenantId is null)) and r.status in ('FAILED','PARTIAL_FAILED') and r.failureScheduleStrategySnapshot='STOP' and r.failureScheduleHandled=false")
    long countUnhandledScheduleFailures(@Param("chainId") Long chainId, @Param("tenantId") Long tenantId);

    List<SchedulingChainRun> findByChainIdInAndStatusInOrderByIdDesc(Collection<Long> chainIds, Collection<String> statuses);

    List<SchedulingChainRun> findByChainIdOrderByIdDesc(Long chainId);

    Optional<SchedulingChainRun> findByRunNo(String runNo);

    List<SchedulingChainRun> findByChainIdAndStatus(Long chainId, String status);

    Optional<SchedulingChainRun> findTopByChainIdAndStatusInOrderByIdDesc(Long chainId, Collection<String> statuses);

    Optional<SchedulingChainRun> findTopByChainIdAndStatusOrderByIdDesc(Long chainId, String status);

    long countByChainId(Long chainId);

    List<SchedulingChainRun> findByStatus(String status);

    Page<SchedulingChainRun> findByStatus(String status, Pageable pageable);

    /**
     * 运行统计聚合（一次 SQL）：total/success/failed/completedCount/avgDurationMs。
     * 用于大数据量下避免全量加载到内存。
     */
    @Query(value = "SELECT COUNT(*) AS total, "
            + "SUM(CASE WHEN status = 'SUCCESS' THEN 1 ELSE 0 END) AS success, "
            + "SUM(CASE WHEN status IN ('FAILED','PARTIAL_FAILED') THEN 1 ELSE 0 END) AS failed, "
            + "SUM(CASE WHEN start_time IS NOT NULL AND end_time IS NOT NULL THEN 1 ELSE 0 END) AS completed_count, "
            + "AVG(CASE WHEN start_time IS NOT NULL AND end_time IS NOT NULL THEN TIMESTAMPDIFF(MICROSECOND, start_time, end_time) / 1000.0 END) AS avg_ms "
            + "FROM scheduling_chain_run WHERE chain_id = :chainId", nativeQuery = true)
    Object[] getChainRunStatsAggregation(@Param("chainId") Long chainId);

    /**
     * 分位数：按耗时升序取第 offset 条（0-based）的 duration_ms，用于 P95/P99。
     * 无满足条件的行时返回 null。
     */
    @Query(value = "SELECT duration_ms FROM ("
            + "SELECT TIMESTAMPDIFF(MICROSECOND, start_time, end_time) / 1000.0 AS duration_ms "
            + "FROM scheduling_chain_run WHERE chain_id = :chainId AND start_time IS NOT NULL AND end_time IS NOT NULL "
            + "ORDER BY duration_ms LIMIT 1 OFFSET :offset"
            + ") t", nativeQuery = true)
    Double getDurationMsAtOffset(@Param("chainId") Long chainId, @Param("offset") int offset);
}
