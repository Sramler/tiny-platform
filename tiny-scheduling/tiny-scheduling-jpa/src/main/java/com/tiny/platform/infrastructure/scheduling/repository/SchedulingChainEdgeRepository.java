package com.tiny.platform.infrastructure.scheduling.repository;

import com.tiny.platform.infrastructure.scheduling.model.SchedulingChainEdge;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface SchedulingChainEdgeRepository extends JpaRepository<SchedulingChainEdge, Long> {
    List<SchedulingChainEdge> findByChainVersionId(Long chainVersionId);
    
    List<SchedulingChainEdge> findByChainVersionIdAndFromNodeCode(Long chainVersionId, String fromNodeCode);
    
    List<SchedulingChainEdge> findByChainVersionIdAndToNodeCode(Long chainVersionId, String toNodeCode);

    /** 租户维度：按版本 + 租户查边，无请求上下文时使用（如 DependencyChecker） */
    List<SchedulingChainEdge> findByChainVersionIdAndTenantId(Long chainVersionId, Long tenantId);

    /** 租户维度：按版本 + 上游节点 + 租户查边 */
    List<SchedulingChainEdge> findByChainVersionIdAndFromNodeCodeAndTenantId(Long chainVersionId, String fromNodeCode, Long tenantId);

    /** 租户维度：按版本 + 下游节点 + 租户查边 */
    List<SchedulingChainEdge> findByChainVersionIdAndToNodeCodeAndTenantId(Long chainVersionId, String toNodeCode, Long tenantId);

    @Modifying
    @Query("""
            UPDATE SchedulingChainEdge de
               SET de.fromNodeCode = :newNodeCode
             WHERE de.chainVersionId = :chainVersionId
               AND de.fromNodeCode = :oldNodeCode
            """)
    int updateFromNodeCode(
            @Param("chainVersionId") Long chainVersionId,
            @Param("oldNodeCode") String oldNodeCode,
            @Param("newNodeCode") String newNodeCode);

    @Modifying
    @Query("""
            UPDATE SchedulingChainEdge de
               SET de.toNodeCode = :newNodeCode
             WHERE de.chainVersionId = :chainVersionId
               AND de.toNodeCode = :oldNodeCode
            """)
    int updateToNodeCode(
            @Param("chainVersionId") Long chainVersionId,
            @Param("oldNodeCode") String oldNodeCode,
            @Param("newNodeCode") String newNodeCode);
    
    @Modifying
    @Query("DELETE FROM SchedulingChainEdge de WHERE de.chainVersionId = :chainVersionId")
    void deleteByChainVersionId(@Param("chainVersionId") Long chainVersionId);
}

