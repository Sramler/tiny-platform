package com.tiny.platform.infrastructure.scheduling.repository;

import com.tiny.platform.infrastructure.scheduling.model.SchedulingChainVersion;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface SchedulingChainVersionRepository extends JpaRepository<SchedulingChainVersion, Long> {
    Optional<SchedulingChainVersion> findByIdAndTenantId(Long id, Long tenantId);

    List<SchedulingChainVersion> findByChainId(Long chainId);
    
    Optional<SchedulingChainVersion> findByChainIdAndVersionNo(Long chainId, Integer versionNo);
    
    Optional<SchedulingChainVersion> findByChainIdAndStatus(Long chainId, String status);

    List<SchedulingChainVersion> findByChainIdInAndStatus(List<Long> chainIds, String status);

    /** 租户维度：列表页批量查 ACTIVE 版本（当前仅用于同租户列表 enrich） */
    List<SchedulingChainVersion> findByChainIdInAndStatusAndTenantId(List<Long> chainIds, String status, Long tenantId);

    /** 租户维度：按 CHAIN + 租户查版本，无请求上下文时使用（如 Worker/恢复 Runner） */
    List<SchedulingChainVersion> findByChainIdAndTenantId(Long chainId, Long tenantId);

    /** 租户维度：按 CHAIN + 状态 + 租户查 ACTIVE 版本 */
    Optional<SchedulingChainVersion> findByChainIdAndStatusAndTenantId(Long chainId, String status, Long tenantId);
    
    @Query("SELECT MAX(dv.versionNo) FROM SchedulingChainVersion dv WHERE dv.chainId = :chainId")
    Integer findMaxVersionNoByChainId(@Param("chainId") Long chainId);
}
