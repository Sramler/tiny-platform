package com.tiny.platform.infrastructure.scheduling.repository;

import com.tiny.platform.infrastructure.scheduling.model.SchedulingTask;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface SchedulingTaskRepository extends JpaRepository<SchedulingTask, Long>, JpaSpecificationExecutor<SchedulingTask> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select t from SchedulingTask t where t.id = :id and (t.tenantId = :tenantId or (t.tenantId is null and :tenantId is null))")
    Optional<SchedulingTask> lockForDispatch(@org.springframework.data.repository.query.Param("id") Long id,
                                           @org.springframework.data.repository.query.Param("tenantId") Long tenantId);
    Optional<SchedulingTask> findByIdAndTenantId(Long id, Long tenantId);

    Optional<SchedulingTask> findByTenantIdAndCode(Long tenantId, String code);
}
