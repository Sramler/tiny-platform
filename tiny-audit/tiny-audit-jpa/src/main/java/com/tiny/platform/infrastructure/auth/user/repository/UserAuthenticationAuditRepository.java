package com.tiny.platform.infrastructure.auth.user.repository;

import com.tiny.platform.infrastructure.auth.user.domain.UserAuthenticationAudit;
import org.springframework.data.jpa.repository.JpaRepository;

/** Authentication event writer repository; administrative reads go through the PBAC query port. */
public interface UserAuthenticationAuditRepository extends JpaRepository<UserAuthenticationAudit,Long> {
}
