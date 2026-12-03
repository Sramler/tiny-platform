package com.tiny.platform.infrastructure.scheduling.repository;

import com.tiny.platform.infrastructure.scheduling.model.SchedulingChain;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.stereotype.Repository;

import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

@Repository
public interface SchedulingChainRepository extends JpaRepository<SchedulingChain, Long>, JpaSpecificationExecutor<SchedulingChain> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from SchedulingChain d where d.id=:id and (d.tenantId=:tenantId or (d.tenantId is null and :tenantId is null))")
    Optional<SchedulingChain> lockForDispatch(@org.springframework.data.repository.query.Param("id") Long id,
            @org.springframework.data.repository.query.Param("tenantId") Long tenantId);
    Optional<SchedulingChain> findByIdAndTenantId(Long id, Long tenantId);

    Optional<SchedulingChain> findByTenantIdAndCode(Long tenantId, String code);

    /** 查询已启用且配置了 Cron 的 CHAIN，用于启动时恢复 Quartz Job */
    @Query("SELECT d FROM SchedulingChain d WHERE d.enabled = true AND ((d.cronExpression IS NOT NULL AND d.cronExpression <> '') OR d.fixedRateSeconds > 0)")
    List<SchedulingChain> findAllEnabledWithCron();
}
