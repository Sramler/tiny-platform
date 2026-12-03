package com.tiny.platform.boot.pbac;

import com.tiny.platform.identityaccess.application.service.RoleConstraintService;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import com.tiny.platform.infrastructure.auth.org.repository.OrganizationUnitRepository;
import com.tiny.platform.infrastructure.auth.org.repository.UserUnitRepository;
import com.tiny.platform.infrastructure.auth.role.domain.RoleAssignment;
import com.tiny.platform.infrastructure.auth.role.repository.RoleAssignmentRepository;
import com.tiny.platform.infrastructure.auth.role.service.RoleAssignmentSyncService;
import com.tiny.platform.infrastructure.auth.user.domain.User;
import com.tiny.platform.infrastructure.auth.user.repository.TenantUserRepository;
import com.tiny.platform.infrastructure.auth.user.repository.UserRepository;
import jakarta.persistence.EntityManagerFactory;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Explicit integration suite: production JPA repositories and service against an owned MySQL schema. */
class PlatformRoleMutationMySqlIT {
    private JdbcTemplate admin;
    private JdbcTemplate jdbc;
    private String ownedDatabase;
    private LocalContainerEntityManagerFactoryBean factory;
    private TransactionTemplate transactions;
    private RoleAssignmentSyncService service;
    private RoleAssignmentRepository assignments;
    private RoleConstraintService constraints;
    private final LocalDateTime start = LocalDateTime.of(2020, 1, 1, 0, 0);
    private final LocalDateTime end = LocalDateTime.of(2099, 1, 1, 0, 0);
    private Long originalId;
    private Map<String, Object> originalRow;

    @BeforeEach void setup() {
        String password = System.getenv("DB_PASSWORD");
        if (password == null || password.isBlank()) { throw new IllegalStateException("DB_PASSWORD required"); }
        String base = "jdbc:mysql://" + env("DB_HOST", "127.0.0.1") + ":" + env("DB_PORT", "3306") + "/";
        String options = "?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC";
        String user = env("DB_USER", "root");
        admin = new JdbcTemplate(new DriverManagerDataSource(base + options, user, password));
        String candidate = "tp_pbac_" + UUID.randomUUID().toString().replace("-", "");
        admin.execute("CREATE DATABASE `" + candidate + "`"); ownedDatabase = candidate;
        var source = new DriverManagerDataSource(base + candidate + options, user, password);
        jdbc = new JdbcTemplate(source);
        factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setManagedTypes(PersistenceManagedTypes.of(User.class.getName(), RoleAssignment.class.getName()));
        factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "create-drop"));
        factory.afterPropertiesSet();
        EntityManagerFactory emf = factory.getObject(); assertNotNull(emf);
        var repositoryFactory = new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(emf));
        assignments = repositoryFactory.getRepository(RoleAssignmentRepository.class);
        var users = repositoryFactory.getRepository(UserRepository.class);
        transactions = new TransactionTemplate(new JpaTransactionManager(emf));
        constraints = mock(RoleConstraintService.class);
        service = new RoleAssignmentSyncService(mock(TenantUserRepository.class),
                assignments,
                constraints,
                mock(AuthorizationAuditService.class),
                users);
        transactions.executeWithoutResult(status -> {
            var target = new User(); target.setUsername("pbac_target"); users.saveAndFlush(target);
            assertEquals(1L, target.getId());
            var grant = new RoleAssignment(); grant.setPrincipalType("USER"); grant.setPrincipalId(1L);
            grant.setRoleId(8L); grant.setScopeType("PLATFORM"); grant.setStatus("ACTIVE");
            grant.setStartTime(start); grant.setEndTime(end); grant.setGrantedBy(50L); grant.setGrantedAt(start);
            originalId = assignments.saveAndFlush(grant).getId();
        });
        originalRow = jdbc.queryForMap("SELECT * FROM role_assignment WHERE role_id=8");
    }

    @AfterEach void cleanup() {
        try { if (factory != null && factory.getObject() != null) { factory.destroy(); } }
        finally {
            if (ownedDatabase != null && ownedDatabase.matches("tp_pbac_[a-f0-9]{32}")) {
                admin.execute("DROP DATABASE `" + ownedDatabase + "`");
            }
        }
    }

    @Test void approvalDeltaPreservesUnrelatedSourceAndExpiry() {
        transactions.executeWithoutResult(status -> service.applyUserPlatformRoleChange(1L, 7L, "GRANT"));
        transactions.executeWithoutResult(status -> service.applyUserPlatformRoleChange(1L, 7L, "REVOKE"));
        assertEquals(List.of(8L), roles());
        assertEquals(originalId, jdbc.queryForObject("SELECT id FROM role_assignment WHERE role_id=8", Long.class));
        assertEquals(50L, jdbc.queryForObject("SELECT granted_by FROM role_assignment WHERE role_id=8", Long.class));
        assertEquals(originalRow, jdbc.queryForMap("SELECT * FROM role_assignment WHERE role_id=8"));
    }

    @Test void grantingAlreadyHeldRoleDoesNotRenewItsWindowOrReplaceItsSource() {
        transactions.executeWithoutResult(status -> service.applyUserPlatformRoleChange(1L, 8L, "GRANT"));
        assertEquals(originalRow, jdbc.queryForMap("SELECT * FROM role_assignment WHERE role_id=8"));
    }

    @Test void deltaPreservesUnmentionedGrantsAndRemovesOnlyExplicitRoles() {
        transactions.executeWithoutResult(status -> service.applyUserPlatformRoleChanges(1L, new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta(List.of(7L),List.of()), java.time.LocalDateTime.now()));
        assertEquals(List.of(7L, 8L), roles());
        assertEquals(originalRow, jdbc.queryForMap("SELECT * FROM role_assignment WHERE role_id=8"));
        transactions.executeWithoutResult(status -> service.applyUserPlatformRoleChanges(1L, new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta(List.of(),List.of(7L)), java.time.LocalDateTime.now()));
        assertEquals(List.of(8L), roles());
        assertEquals(originalRow, jdbc.queryForMap("SELECT * FROM role_assignment WHERE role_id=8"));
        transactions.executeWithoutResult(status -> service.applyUserPlatformRoleChanges(1L, new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta(List.of(),List.of(8L)), java.time.LocalDateTime.now()));
        assertTrue(roles().isEmpty());
    }

    @Test void concurrentDeltaWaitsAndValidatesCurrentGrantsDespiteEarlierSnapshot() throws Exception {
        CountDownLatch firstApplied = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        CountDownLatch secondStarted = new CountDownLatch(1);
        doAnswer(inv -> {
            List<Long> next = inv.getArgument(5);
            if (next.contains(9L)) { assertTrue(next.containsAll(List.of(7L, 8L, 9L))); }
            return null;
        }).when(constraints).validateCurrentAssignments(anyString(), anyLong(), isNull(), anyString(), isNull(), anyList(), any(java.time.LocalDateTime.class));
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> transactions.executeWithoutResult(status -> {
                service.applyUserPlatformRoleChange(1L, 7L, "GRANT");
                firstApplied.countDown(); await(releaseFirst);
            }));
            try {
                assertTrue(firstApplied.await(5, TimeUnit.SECONDS));
                var second = executor.submit(() -> transactions.executeWithoutResult(status -> {
                    // Establish an old consistent-read snapshot before the target lock is acquired.
                    assertEquals(1L, assignments.count()); secondStarted.countDown();
                    service.applyUserPlatformRoleChange(1L, 9L, "GRANT");
                }));
                assertTrue(secondStarted.await(5, TimeUnit.SECONDS));
                assertThrows(TimeoutException.class, () -> second.get(200, TimeUnit.MILLISECONDS));
                releaseFirst.countDown(); first.get(5, TimeUnit.SECONDS); second.get(5, TimeUnit.SECONDS);
            } finally { releaseFirst.countDown(); }
        }
        assertEquals(List.of(7L, 8L, 9L), roles());
    }

    @Test void rejectedMutationLeavesOriginalGrantIntact() {
        doThrow(new IllegalStateException("constraint rejected")).when(constraints)
            .validateCurrentAssignments(anyString(), anyLong(), isNull(), anyString(), isNull(), anyList(), any(java.time.LocalDateTime.class));
        assertThrows(IllegalStateException.class, () -> transactions.executeWithoutResult(
            status -> service.applyUserPlatformRoleChange(1L, 7L, "GRANT")));
        assertEquals(List.of(8L), roles());
        assertEquals(originalId, jdbc.queryForObject("SELECT id FROM role_assignment", Long.class));
    }

    @Test void missingUserFailsBeforeAnyAssignmentWrite() {
        assertThrows(RuntimeException.class, () -> transactions.executeWithoutResult(
            status -> service.applyUserPlatformRoleChange(999L, 7L, "GRANT")));
        assertEquals(List.of(8L), roles()); verifyNoInteractions(constraints);
    }

    private List<Long> roles() { return jdbc.queryForList("SELECT role_id FROM role_assignment ORDER BY role_id", Long.class); }
    private static void await(CountDownLatch latch) {
        try { if (!latch.await(10, TimeUnit.SECONDS)) { throw new IllegalStateException("Latch timed out"); } }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); }
    }
    private static String env(String key, String fallback) {
        String value = System.getenv(key); return value == null || value.isBlank() ? fallback : value;
    }
}
