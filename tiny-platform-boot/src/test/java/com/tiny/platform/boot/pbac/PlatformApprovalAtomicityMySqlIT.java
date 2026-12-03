package com.tiny.platform.boot.pbac;

import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.accesscontrol.application.pbac.RoleAssignmentRequestAuthorization;
import jakarta.persistence.EntityManager;
import com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestReviewDto;
import com.tiny.platform.infrastructure.auth.role.domain.PlatformRoleAssignmentRequest;
import com.tiny.platform.infrastructure.auth.role.domain.Role;
import com.tiny.platform.infrastructure.auth.role.repository.PlatformRoleAssignmentRequestRepository;
import com.tiny.platform.infrastructure.auth.role.repository.RoleRepository;
import com.tiny.platform.infrastructure.auth.role.service.PlatformRoleAssignmentRequestService;
import com.tiny.platform.infrastructure.auth.role.service.PlatformRoleAssignmentRequestServiceImpl;
import com.tiny.platform.infrastructure.auth.role.service.RoleAssignmentSyncService;
import com.tiny.platform.infrastructure.auth.user.repository.PlatformUserProfileRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Real MySQL transaction boundary; repository doubles write owned fixture tables, not production DDL. */
class PlatformApprovalAtomicityMySqlIT {
    private JdbcTemplate admin;
    private JdbcTemplate jdbc;
    private String ownedDatabase;
    private PlatformRoleAssignmentRequestService service;
    private boolean failAssignment;
    private boolean failRequestSave;

    @BeforeEach void setup() {
        String password = System.getenv("DB_PASSWORD");
        if (password == null || password.isBlank()) { throw new IllegalStateException("DB_PASSWORD required"); }
        String base = "jdbc:mysql://" + env("DB_HOST", "127.0.0.1") + ":" + env("DB_PORT", "3306") + "/";
        String options = "?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC";
        String user = env("DB_USER", "root");
        admin = new JdbcTemplate(new DriverManagerDataSource(base + options, user, password));
        String candidate = "tp_pbac_" + UUID.randomUUID().toString().replace("-", "");
        admin.execute("CREATE DATABASE `" + candidate + "`");
        ownedDatabase = candidate;
        var source = new DriverManagerDataSource(base + candidate + options, user, password);
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE approval_fixture (id BIGINT PRIMARY KEY, status VARCHAR(20) NOT NULL, reviewed_by BIGINT) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE assignment_fixture (user_id BIGINT, role_id BIGINT, PRIMARY KEY(user_id,role_id)) ENGINE=InnoDB");
        jdbc.update("INSERT INTO approval_fixture VALUES (1, 'PENDING', NULL)");
        var requests = mock(PlatformRoleAssignmentRequestRepository.class);
        var roles = mock(RoleRepository.class);
        var assignments = mock(RoleAssignmentSyncService.class);
        when(requests.findByIdForUpdate(1L)).thenAnswer(inv -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            String status = jdbc.queryForObject("SELECT status FROM approval_fixture WHERE id=1 FOR UPDATE", String.class);
            var request = new PlatformRoleAssignmentRequest();
            request.setId(1L); request.setTargetUserId(10L); request.setRoleId(7L);
            request.setRequestedBy(8L); request.setRequestedAt(LocalDateTime.of(2026, 9, 30, 0, 0));
            request.setActionType("GRANT"); request.setStatus(status);
            request.setReviewedBy(jdbc.queryForObject("SELECT reviewed_by FROM approval_fixture WHERE id=1", Long.class));
            return Optional.of(request);
        });
        when(requests.save(any())).thenAnswer(inv -> {
            PlatformRoleAssignmentRequest request = inv.getArgument(0);
            jdbc.update("UPDATE approval_fixture SET status=?, reviewed_by=? WHERE id=1", request.getStatus(), request.getReviewedBy());
            if (failRequestSave) { throw new IllegalStateException("request save failed"); }
            return request;
        });
        var role = new Role(); role.setId(7L); role.setRoleLevel("PLATFORM");
        role.setApprovalMode("ONE_STEP"); role.setEnabled(true);
        when(roles.findById(7L)).thenReturn(Optional.of(role));
        when(assignments.findCurrentRoleIdsForUserInPlatform(10L)).thenReturn(List.of());
        doAnswer(inv -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            jdbc.update("INSERT INTO assignment_fixture VALUES (10,7)");
            if (failAssignment) { throw new IllegalStateException("assignment failed"); }
            return null;
        }).when(assignments).applyUserPlatformRoleChange(10L, 7L, "GRANT");
        var authorization = mock(RoleAssignmentRequestAuthorization.class);
        when(authorization.execute(any(), any())).thenAnswer(inv -> ((java.util.function.Supplier<?>) inv.getArgument(1)).get());
        when(authorization.submit(any(), any())).thenAnswer(inv -> ((java.util.function.Supplier<?>) inv.getArgument(1)).get());
        var implementation = new PlatformRoleAssignmentRequestServiceImpl(requests, roles,
            mock(PlatformUserProfileRepository.class), assignments, authorization, mock(EntityManager.class));
        var proxy = new ProxyFactory(implementation);
        proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(source),
            new AnnotationTransactionAttributeSource()));
        service = (PlatformRoleAssignmentRequestService) proxy.getProxy();
        var principal = new SecurityUser(9L, null, "reviewer", "", List.of(), true, true, true, true);
        SecurityContextHolder.getContext().setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
    }

    @AfterEach void cleanup() {
        SecurityContextHolder.clearContext();
        if (ownedDatabase != null && ownedDatabase.matches("tp_pbac_[a-f0-9]{32}")) {
            admin.execute("DROP DATABASE `" + ownedDatabase + "`");
        }
    }

    @Test void requestSaveFailureRollsBackRoleGrantAndRequestState() {
        failRequestSave = true;
        assertThrows(IllegalStateException.class, () -> service.approve(1L, new PlatformRoleAssignmentRequestReviewDto(null)));
        assertState("PENDING", 0);
    }

    @Test void partialAssignmentFailureRollsBackAndPropagates() {
        failAssignment = true;
        assertThrows(IllegalStateException.class, () -> service.approve(1L, new PlatformRoleAssignmentRequestReviewDto(null)));
        assertState("PENDING", 0);
    }

    @Test void successCommitsTogetherAndRetryDoesNotApplyTwice() {
        assertEquals("APPLIED", service.approve(1L, new PlatformRoleAssignmentRequestReviewDto(null)).status());
        assertState("APPLIED", 1);
        assertEquals("APPLIED", service.approve(1L, new PlatformRoleAssignmentRequestReviewDto(null)).status());
        assertState("APPLIED", 1);
    }

    private void assertState(String status, int count) {
        assertEquals(status, jdbc.queryForObject("SELECT status FROM approval_fixture WHERE id=1", String.class));
        assertEquals(count, jdbc.queryForObject("SELECT COUNT(*) FROM assignment_fixture", Integer.class));
    }
    private static String env(String key, String fallback) {
        String value = System.getenv(key); return value == null || value.isBlank() ? fallback : value;
    }
}
