package com.tiny.platform.infrastructure.auth.audit.repository;

import com.tiny.platform.infrastructure.auth.audit.domain.AuthorizationAuditLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** Audit persistence; governed query and retention ports own all business reads/deletes. */
@Repository
public interface AuthorizationAuditLogRepository extends JpaRepository<AuthorizationAuditLog,Long> {}
