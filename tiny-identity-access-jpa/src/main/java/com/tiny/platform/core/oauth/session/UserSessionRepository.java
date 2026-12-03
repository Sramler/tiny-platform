package com.tiny.platform.core.oauth.session;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface UserSessionRepository extends JpaRepository<UserSession, Long> {

    Optional<UserSession> findBySessionId(String sessionId);

    // A concurrent first request may have inserted or already ended this session.
    @Modifying
    @Transactional
    @Query(value = """
        INSERT INTO user_session (
            session_id, user_id, tenant_id, username, status, authentication_provider,
            authentication_factor, ip_address, user_agent, last_seen_at, expires_at, created_at, updated_at
        ) VALUES (
            :#{#session.sessionId}, :#{#session.userId}, :#{#session.tenantId}, :#{#session.username},
            'ACTIVE', :#{#session.authenticationProvider}, :#{#session.authenticationFactor},
            :#{#session.ipAddress}, :#{#session.userAgent}, :#{#session.lastSeenAt},
            :#{#session.expiresAt}, :createdAt, :createdAt
        )
        ON DUPLICATE KEY UPDATE session_id = user_session.session_id
        """, nativeQuery = true)
    void insertActiveSessionIfAbsent(@Param("session") UserSession session, @Param("createdAt") LocalDateTime createdAt);

    @Query("""
        SELECT s FROM UserSession s
        WHERE s.userId = :userId
          AND (s.tenantId = :tenantId OR (:tenantId IS NULL AND s.tenantId IS NULL))
          AND s.status = :status
        ORDER BY COALESCE(s.lastSeenAt, s.createdAt) DESC, s.createdAt DESC
        """)
    List<UserSession> findByUserIdAndTenantIdAndStatusOrderByActivityDesc(Long userId,
                                                                          Long tenantId,
                                                                          UserSessionState status);
}
