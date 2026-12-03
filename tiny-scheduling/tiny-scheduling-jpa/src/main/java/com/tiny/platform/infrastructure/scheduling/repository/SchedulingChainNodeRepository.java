package com.tiny.platform.infrastructure.scheduling.repository;

import com.tiny.platform.infrastructure.scheduling.model.SchedulingChainNode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface SchedulingChainNodeRepository extends JpaRepository<SchedulingChainNode, Long>, JpaSpecificationExecutor<SchedulingChainNode> {
    Optional<SchedulingChainNode> findByIdAndTenantId(Long id, Long tenantId);

    List<SchedulingChainNode> findByChainVersionId(Long chainVersionId);
    
    Optional<SchedulingChainNode> findByChainVersionIdAndNodeCode(Long chainVersionId, String nodeCode);

    /** 租户维度：按版本 + 租户查节点列表，无请求上下文时使用（如 Worker） */
    List<SchedulingChainNode> findByChainVersionIdAndTenantId(Long chainVersionId, Long tenantId);

    /** 租户维度：按版本 + 节点编码 + 租户查节点，无请求上下文时使用 */
    Optional<SchedulingChainNode> findByChainVersionIdAndNodeCodeAndTenantId(Long chainVersionId, String nodeCode, Long tenantId);
    
    List<SchedulingChainNode> findByTaskId(Long taskId);
    
    @Modifying
    @Query("DELETE FROM SchedulingChainNode dt WHERE dt.chainVersionId = :chainVersionId")
    void deleteByChainVersionId(@Param("chainVersionId") Long chainVersionId);
}
