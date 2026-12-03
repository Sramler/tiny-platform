package com.tiny.platform.boot.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract;

import com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.service.RoleConstraintService;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcCurrentPlatformRoleGrantReader;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import com.tiny.platform.infrastructure.auth.org.repository.OrganizationUnitRepository;
import com.tiny.platform.infrastructure.auth.org.repository.UserUnitRepository;
import com.tiny.platform.infrastructure.auth.role.domain.PlatformRoleAssignmentRequest;
import com.tiny.platform.infrastructure.auth.role.domain.Role;
import com.tiny.platform.infrastructure.auth.role.domain.RoleAssignment;
import com.tiny.platform.infrastructure.auth.role.pbac.JdbcPlatformRoleApprovalExecutor;
import com.tiny.platform.infrastructure.auth.role.repository.PlatformRoleAssignmentRequestRepository;
import com.tiny.platform.infrastructure.auth.role.repository.RoleAssignmentRepository;
import com.tiny.platform.infrastructure.auth.role.repository.RoleRepository;
import com.tiny.platform.infrastructure.auth.role.service.PlatformRoleAssignmentRequestService;
import com.tiny.platform.infrastructure.auth.role.service.PlatformRoleAssignmentRequestServiceImpl;
import com.tiny.platform.infrastructure.auth.role.service.RoleAssignmentSyncService;
import com.tiny.platform.infrastructure.auth.user.domain.User;
import com.tiny.platform.infrastructure.auth.user.repository.PlatformUserProfileRepository;
import com.tiny.platform.infrastructure.auth.user.repository.TenantUserRepository;
import com.tiny.platform.infrastructure.auth.user.repository.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import liquibase.integration.spring.SpringLiquibase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Real service, PEP, JPA and MySQL, including platform assignment constraints; role mutation audit is an explicit double. */
class PlatformApprovalPbacExecutionMySqlIT {
    private final OperationRegistry registry=OperationRegistry.aggregate(List.of(
        ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("tenant-user-query"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
        ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("tenant-membership"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
        ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("scheduling-run-control"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
        ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("organization-query"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
        ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("organization-affiliation"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
        ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("organization-definition"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
        ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("export-task-query"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
        ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("scheduling-cluster"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
        ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("scheduling-executor"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
        ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("scheduling-audit"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
        ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("scheduling-task"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
        ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("scheduling-chain"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
        ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("scheduling-chain-version"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
        ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("scheduling-task-type"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
        com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract.materialize(new com.tiny.platform.authorization.contracts.SchedulingOperationContracts().modules().stream().filter(m -> m.id().equals("scheduling-execution")).findFirst().orElseThrow(),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
        ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("platform-tenant-directory"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
        ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("tenant-authorization-summary"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
        ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("tenant-lifecycle"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
        ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("tenant-profile"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
        ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("platform-tenant-user-query"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
        new OperationRegistry.Module("ui-action-navigation",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("ui-action.navigation.read")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("leaf-carriers",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("api-endpoint.batch-delete","api-endpoint.create","api-endpoint.delete","api-endpoint.edit","api-endpoint.edit-read","api-endpoint.list","api-endpoint.requirements.change","api-endpoint.requirements.view","api-endpoint.view","ui-action.batch-delete","ui-action.create","ui-action.delete","ui-action.edit","ui-action.edit-read","ui-action.list","ui-action.requirements.change","ui-action.requirements.view","ui-action.view")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("menu-navigation",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("menu.navigation.structural","menu.navigation.tree")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("menu",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("menu.carrier.api-dependents","menu.carrier.batch-delete","menu.carrier.check-name","menu.carrier.check-url","menu.carrier.create","menu.carrier.delete","menu.carrier.list","menu.carrier.parent","menu.carrier.sort","menu.carrier.tree-all","menu.carrier.update","menu.carrier.edit-read","menu.requirement.change","menu.requirement.read")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("numbering-ledger"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
        ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("numbering-allocation"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
        ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("numbering-business-flow"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
        ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("numbering-governance"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
        ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("numbering-regulatory"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
        new OperationRegistry.Module("numbering-rule",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("numbering.audit.list","numbering.rule.copy","numbering.rule.delete","numbering.rule.detailed-preview","numbering.rule.list","numbering.rule.preview","numbering.rule.publish","numbering.rule.retire","numbering.rule.save","numbering.rule.save-structured","numbering.rule.schedule","numbering.rule.scheduled-publish","numbering.rule.structured","numbering.rule.update-structured","numbering.rule.versions")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("tenant-dictionary",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("tenant-dict.item.batch-delete","tenant-dict.item.code","tenant-dict.item.create","tenant-dict.item.delete","tenant-dict.item.detail","tenant-dict.item.label","tenant-dict.item.list","tenant-dict.item.map","tenant-dict.item.overlay-candidates","tenant-dict.item.overlay-detail","tenant-dict.item.type","tenant-dict.item.update","tenant-dict.overlay.create","tenant-dict.overlay.delete","tenant-dict.overlay.update","tenant-dict.type.batch-delete","tenant-dict.type.code","tenant-dict.type.create","tenant-dict.type.current","tenant-dict.type.delete","tenant-dict.type.detail","tenant-dict.type.list","tenant-dict.type.update")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("platform-dictionary",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("platform-dict.item.batch-delete","platform-dict.item.code","platform-dict.item.create","platform-dict.item.delete","platform-dict.item.detail","platform-dict.item.label","platform-dict.item.list","platform-dict.item.map","platform-dict.item.type","platform-dict.item.update","platform-dict.override.read","platform-dict.override.summary","platform-dict.type.batch-delete","platform-dict.type.code","platform-dict.type.create","platform-dict.type.delete","platform-dict.type.detail","platform-dict.type.list","platform-dict.type.update")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("token-inspection",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("platform-token.inspect")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("idempotent-console",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("idempotent-console.blacklist.create","idempotent-console.blacklist.delete","idempotent-console.blacklist.read","idempotent-console.record.read","idempotent-console.record.retry","idempotent-console.rule.create","idempotent-console.rule.delete","idempotent-console.rule.read","idempotent-console.rule.status","idempotent-console.rule.update")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("idempotent-metrics",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("idempotent-metrics.mq","idempotent-metrics.summary","idempotent-metrics.top-scopes")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("role-constraint-mutation",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("platform-role-constraint.cardinality.delete","platform-role-constraint.cardinality.upsert","platform-role-constraint.hierarchy.delete","platform-role-constraint.hierarchy.upsert","platform-role-constraint.mutex.delete","platform-role-constraint.mutex.upsert","platform-role-constraint.prerequisite.delete","platform-role-constraint.prerequisite.upsert","tenant-role-constraint.cardinality.delete","tenant-role-constraint.cardinality.upsert","tenant-role-constraint.hierarchy.delete","tenant-role-constraint.hierarchy.upsert","tenant-role-constraint.mutex.delete","tenant-role-constraint.mutex.upsert","tenant-role-constraint.prerequisite.delete","tenant-role-constraint.prerequisite.upsert")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("role-constraint-read",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("platform-role-constraint.cardinality","platform-role-constraint.hierarchy","platform-role-constraint.mutex","platform-role-constraint.prerequisite","tenant-role-constraint.cardinality","tenant-role-constraint.hierarchy","tenant-role-constraint.mutex","tenant-role-constraint.prerequisite")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("role-constraint-violation",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("platform-role-constraint.violations","tenant-role-constraint.violations")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("authentication-audit-read",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("platform-authentication-audit.export","platform-authentication-audit.list","platform-authentication-audit.summary","self-authentication-audit.list","tenant-authentication-audit.export","tenant-authentication-audit.list","tenant-authentication-audit.summary")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("user-roles",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("user.roles.change")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("role-members",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("role.members.candidates","role.members.change","role.members.grant","role.members.read","role.members.revoke","user.roles.candidates","user.roles.read")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("audit-read",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("platform-authorization-audit.by-event","platform-authorization-audit.by-user","platform-authorization-audit.export","platform-authorization-audit.list","platform-authorization-audit.summary","tenant-authorization-audit.by-event","tenant-authorization-audit.by-user","tenant-authorization-audit.export","tenant-authorization-audit.list","tenant-authorization-audit.summary")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("audit-retention",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("authorization-audit.purge")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("approval",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("role-approval.approve","role-approval.cancel","role-approval.detail","role-approval.list","role-approval.precheck","role-approval.reject","role-approval.submit","role-delegation.grant","role-delegation.revoke")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("catalog",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("platform-role-catalog.read")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("platform-users",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("platform-user.detail","platform-user.list","platform-user.roles")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("role-permission-read",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("role.permissions.read")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("role-permission-change",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("role.permission.grant","role.permission.revoke","role.permissions.change")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("grant-condition",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("role.grant-condition.read","role.grant-condition.write")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("permission-status",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("permission.status.update")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("permission-read",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("permission.detail","permission.list","permission.options","permission.roles.read")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("role-definitions",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("role.create","role.delete","role.update")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("managed-role-read",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("role.detail","role.list","role.options")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("platform-user-mutations",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("platform-user.profile.create","platform-user.profile.delete","platform-user.profile.status")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),
        new OperationRegistry.Module("role-changes",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("platform-user.roles.change","platform-user.roles.precheck")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations())));
    private javax.sql.DataSource source;
    private org.springframework.transaction.PlatformTransactionManager manager;
    private static final String ACTION = "platform:role:approval:approve";
    private JdbcTemplate admin, jdbc, writer;
    private String database;
    private LocalContainerEntityManagerFactoryBean factory;
    private PlatformRoleAssignmentRequestService service;
    private TransactionTemplate transactions;
    private AuthorizationAuditService audit;
    private AuthorizationAuditService transactionalAudit;
    private JdbcPolicyReleaseStore policies;
    private RoleAssignmentRepository assignments;
    private PolicyRelease initial;
    private final TestClock clock = new TestClock();
    private record CredentialKey(long actor,Long tenant,String scope,Long scopeId){}
    private final java.util.concurrent.ConcurrentMap<CredentialKey,com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot> originalFixtureLogins=new java.util.concurrent.ConcurrentHashMap<>();
    private PlatformRoleAssignmentRequestRepository requestRows;
    private RoleAssignmentSyncService roleWrites;
    private final List<PbacExecutionService.AuditRecord> decisions = Collections.synchronizedList(new ArrayList<>());

    private Runnable beforeApprovalPageLock = () -> {};

    @BeforeEach void setup() throws Exception {
        String password = System.getenv("DB_PASSWORD");
        if (password == null || password.isBlank()) { throw new IllegalStateException("DB_PASSWORD required"); }
        String base = "jdbc:mysql://" + env("DB_HOST", "127.0.0.1") + ":" + env("DB_PORT", "3306") + "/";
        String options = "?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC&connectTimeout=5000&socketTimeout=30000";
        String user = env("DB_USER", "root");
        admin = new JdbcTemplate(new DriverManagerDataSource(base + options, user, password));
        String prefix = env("PBAC_TEST_DATABASE_PREFIX", "tp_pbac_");
        if (!prefix.matches("tp_pbac_(?:[a-f0-9]{16}_)?")) { throw new IllegalArgumentException("Invalid owned test database prefix"); }
        String candidate = prefix + UUID.randomUUID().toString().replace("-", "");
        admin.execute("CREATE DATABASE `" + candidate + "`"); database = candidate;
        source = new DriverManagerDataSource(base + database + options, user, password);
        jdbc = new NativeGrantFixtureJdbcTemplate(source);
        writer = new NativeGrantFixtureJdbcTemplate(new DriverManagerDataSource(base + database + options, user, password));
        var migration = new SpringLiquibase(); migration.setDataSource(source);
        migration.setChangeLog("classpath:db/changelog/279-pbac-policy-release.yaml");
        migration.afterPropertiesSet();
        factory = new LocalContainerEntityManagerFactoryBean(); factory.setDataSource(source);
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setManagedTypes(PersistenceManagedTypes.of(User.class.getName(), Role.class.getName(),
            RoleAssignment.class.getName(), PlatformRoleAssignmentRequest.class.getName(),
            com.tiny.platform.infrastructure.auth.audit.domain.AuthorizationAuditLog.class.getName(),
            com.tiny.platform.infrastructure.auth.role.domain.RoleHierarchy.class.getName(),
            com.tiny.platform.infrastructure.auth.role.domain.RoleMutex.class.getName(),
            com.tiny.platform.infrastructure.auth.role.domain.RolePrerequisite.class.getName(),
            com.tiny.platform.infrastructure.auth.role.domain.RoleConstraintViolationLog.class.getName(),
            com.tiny.platform.infrastructure.auth.role.domain.RoleCardinality.class.getName()));
        // Hibernate creates the mapped tables; the owned database is dropped after JPA closes.
        factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "create-only",
            "hibernate.session_factory.statement_inspector", (org.hibernate.resource.jdbc.spi.StatementInspector) sql -> {
                if (sql.startsWith("SELECT STRAIGHT_JOIN ") && sql.contains("platform_role_assignment_request")
                    && sql.endsWith("FOR SHARE NOWAIT")) {
                    beforeApprovalPageLock.run();
                }
                return sql;
            }));
        factory.afterPropertiesSet();
        var emf = factory.getObject(); assertNotNull(emf);
        var em = SharedEntityManagerCreator.createSharedEntityManager(emf);
        var repositories = new JpaRepositoryFactory(em);
        var users = repositories.getRepository(UserRepository.class);
        var roles = repositories.getRepository(RoleRepository.class);
        var requests = repositories.getRepository(PlatformRoleAssignmentRequestRepository.class,
            new com.tiny.platform.infrastructure.auth.role.repository.PlatformRoleAssignmentRequestQueryImpl(em,com.tiny.platform.testsupport.OperationConfigurationFixture.load()));
        requestRows = requests;
        assignments = repositories.getRepository(RoleAssignmentRepository.class);
        jdbc.execute("CREATE INDEX idx_role_assignment_scope_subject ON role_assignment(tenant_id,principal_type,principal_id,scope_type,scope_id,role_id)");
        jdbc.execute("CREATE TABLE platform_user_profile (user_id BIGINT PRIMARY KEY,status VARCHAR(16),display_name VARCHAR(128),revision BIGINT NOT NULL DEFAULT 1,created_at DATETIME DEFAULT CURRENT_TIMESTAMP,updated_at DATETIME DEFAULT CURRENT_TIMESTAMP) ENGINE=InnoDB");
        jdbc.execute("CREATE INDEX idx_role_hierarchy_tenant_child ON role_hierarchy(tenant_id,child_role_id,parent_role_id)");
        jdbc.execute("CREATE TABLE role_permission (id BIGINT NOT NULL AUTO_INCREMENT UNIQUE,role_id BIGINT,permission_id BIGINT,tenant_id BIGINT,normalized_tenant_id BIGINT,PRIMARY KEY(role_id,permission_id),UNIQUE KEY uk_role_permission_tenant(normalized_tenant_id,role_id,permission_id)) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE permission (id BIGINT PRIMARY KEY,permission_code VARCHAR(128),enabled BOOLEAN,normalized_tenant_id BIGINT,permission_name VARCHAR(255) NOT NULL DEFAULT 'Fixture permission') ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE pbac_grant_condition(role_permission_id BIGINT PRIMARY KEY,condition_document TEXT NOT NULL,revision BIGINT NOT NULL DEFAULT 0,FOREIGN KEY(role_permission_id) REFERENCES role_permission(id) ON DELETE CASCADE) ENGINE=InnoDB");
        var credentialMigration=new SpringLiquibase();credentialMigration.setDataSource(source);
        credentialMigration.setChangeLog("classpath:db/changelog/183-user-token-security-state.yaml");credentialMigration.afterPropertiesSet();
        jdbc.execute("ALTER TABLE `user` ADD COLUMN deleted_at DATETIME NULL");
        nativeQueryProfiles();
        for (long id : List.of(7L, 8L, 10L)) {
            jdbc.update("INSERT INTO `user` (id,user_code,username,enabled,account_non_expired,account_non_locked,credentials_non_expired,failed_login_count,builtin) VALUES (?,?,?,TRUE,TRUE,TRUE,TRUE,0,FALSE)", id, "pbac_" + id, "pbac_" + id);
            jdbc.update("INSERT INTO platform_user_profile (user_id,status) VALUES (?,'ACTIVE')", id);
        }
        jdbc.update("INSERT INTO role (id,role_level,code,name,enabled,builtin,risk_level,approval_mode,created_at) VALUES (1,'PLATFORM','REVIEWER','Reviewer',TRUE,FALSE,'NORMAL','NONE',CURRENT_TIMESTAMP),(2,'PLATFORM','TARGET','Target',TRUE,FALSE,'NORMAL','ONE_STEP',CURRENT_TIMESTAMP)");
        for (int i = 0; i < 3; i++) {
            String action = "platform:role:approval:" + List.of("approve", "reject", "cancel").get(i);
            jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES (?,?,TRUE,0)", i + 1, action);
            jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (1,?,0)", i + 1);
        }
        jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES (6,'platform:role:approval:list',TRUE,0)");
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (1,6,0)");
        jdbc.update("INSERT INTO role_assignment (id,principal_type,principal_id,role_id,scope_type,status,start_time,end_time,granted_at,updated_at) VALUES (1,'USER',7,1,'PLATFORM','ACTIVE','2000-01-01','2099-01-01','2000-01-01','2000-01-01')");
        jdbc.update("INSERT INTO platform_role_assignment_request (id,target_user_id,role_id,action_type,status,requested_by,requested_at,created_at,updated_at) VALUES (9,10,2,'GRANT','PENDING',8,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        try (var resource = getClass().getResourceAsStream("/pbac/platform-role-approval-candidate.json")) {
            assertNotNull(resource); initial = new PolicyReleaseCodec().decode(resource.readAllBytes());
        }
        for (int i = 0; i < 2; i++) {
            jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES (?,?,TRUE,0)", i + 4,
                "platform:role:delegation:" + List.of("grant", "revoke").get(i));
            jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (1,?,0)", i + 4);
        }
        jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES (7,'platform:role:approval:submit',TRUE,0)");
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (1,7,0)");
        var fixturePolicies = new ArrayList<>(initial.policies());
        fixturePolicies.add(new PolicyModel.Policy("fixture-submit-role-2-to-user-10",
            new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM, "platform"),
            "platform:role:approval:submit", "role-assignment-request-proposal", PolicyModel.Effect.ALLOW,
            new PolicyModel.All(List.of(
                new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")), new PolicyModel.Text("2")),
                new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetUserId")), new PolicyModel.Text("10")),
                new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assignmentAction")), new PolicyModel.Text("GRANT")))), Set.of()));
        for (String verb : List.of("grant", "revoke")) {
            fixturePolicies.add(new PolicyModel.Policy("fixture-role-2-" + verb,
                new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM, "platform"),
                "platform:role:delegation:" + verb, "role", PolicyModel.Effect.ALLOW,
                new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")), new PolicyModel.Text("2")), Set.of()));
        }
        initial = new PolicyRelease(initial.epoch(), fixturePolicies, initial.platformConstraints());
        policies = new JdbcPolicyReleaseStore(source, registry, Set.of());
        policies.bootstrapIsolatedValidation(0, initial, "isolated-fixture");
        audit = mock(AuthorizationAuditService.class);
        var grants = new JdbcCurrentPlatformRoleGrantReader(source, ZoneOffset.UTC);
        manager = new JpaTransactionManager(emf); transactions = new TransactionTemplate(manager);
        var auditProxy = new ProxyFactory(new AuthorizationAuditService(
            repositories.getRepository(com.tiny.platform.infrastructure.auth.audit.repository.AuthorizationAuditLogRepository.class),
            new tools.jackson.databind.ObjectMapper(), new com.tiny.platform.infrastructure.auth.audit.service.JdbcDurableAuthorizationAuditWriter(source, () -> {})));
        auditProxy.setProxyTargetClass(true);
        auditProxy.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        transactionalAudit=(AuthorizationAuditService)auditProxy.getProxy();
        var durableAudit = new com.tiny.platform.infrastructure.auth.role.pbac.PlatformRoleApprovalDecisionAudit(
            (AuthorizationAuditService) auditProxy.getProxy(), new tools.jackson.databind.ObjectMapper(),com.tiny.platform.testsupport.OperationConfigurationFixture.load());
        var executor = new JdbcPlatformRoleApprovalExecutor(source, policies, registry, grants, clock, ZoneOffset.UTC, java.time.Duration.ofMinutes(5),
            record -> { decisions.add(record); durableAudit.accept(record); },
            new com.tiny.platform.infrastructure.auth.role.pbac.PlatformRoleApprovalMutationAudit(source, em,
                (AuthorizationAuditService) auditProxy.getProxy(), new tools.jackson.databind.ObjectMapper(),com.tiny.platform.testsupport.OperationConfigurationFixture.load()));
        roleWrites = new RoleAssignmentSyncService(mock(TenantUserRepository.class),
                assignments,
                realRoleConstraints(),
                audit,
                users);
        var profiles = mock(PlatformUserProfileRepository.class);
        when(profiles.existsByUserId(anyLong())).thenReturn(true);
        var implementation = new PlatformRoleAssignmentRequestServiceImpl(requests, roles,
            profiles, roleWrites, executor, em);
        var proxy = new ProxyFactory(implementation);
        proxy.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        service = (PlatformRoleAssignmentRequestService) proxy.getProxy();
        for(String governanceMigration:List.of("426-human-policy-governance-entitlement.yaml","428-human-policy-governance-lifecycle.yaml")) {
            var governance=new SpringLiquibase();governance.setDataSource(source);
            governance.setChangeLog("classpath:db/changelog/"+governanceMigration);governance.afterPropertiesSet();
        }
        login();
    }

    @Test void immutableGovernanceOwnershipBlocksRemoveReaddAndFreshUnboundedGrant() {
        jdbc.update("INSERT INTO pbac_human_policy_governance_receipt VALUES(?,?,?,?,?,CAST(? AS JSON),CAST(? AS JSON),CURRENT_TIMESTAMP)",
            UUID.randomUUID().toString(),"a".repeat(64),"b".repeat(64),"c".repeat(64),"isolated-reviewer","{}",
            "{\"entries\":[{\"roleId\":1,\"assignmentId\":1}]}");
        var before=jdbc.queryForMap("SELECT id,status,start_time,end_time FROM role_assignment WHERE id=1");
        for(String verb:List.of("GRANT","REVOKE")) {
            assertThrows(org.springframework.security.access.AccessDeniedException.class,()->transactions.execute(tx->{
                roleWrites.applyUserPlatformRoleChange(7L,1L,verb);return null;
            }));
        }
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->transactions.execute(tx->{
            roleWrites.applyUserPlatformRoleChanges(10L,new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta(List.of(1L),List.of()),java.time.LocalDateTime.now());return null;
        }));
        assertEquals(before,jdbc.queryForMap("SELECT id,status,start_time,end_time FROM role_assignment WHERE id=1"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE principal_id=10 AND role_id=1",Integer.class));
        // The dedicated maintenance lifecycle uses explicit bounded SQL, rather than the ordinary role writer.
        transactions.executeWithoutResult(tx->{
            assertEquals(1,jdbc.update("UPDATE role_assignment SET end_time='2099-01-02' WHERE id=1 AND end_time='2099-01-01'"));
        });
        assertNotNull(jdbc.queryForObject("SELECT end_time FROM role_assignment WHERE id=1",java.sql.Timestamp.class));
    }

    @Test void ordinaryGovernanceMutationFacadeMatrixRejectsBeforeAnyWrite() throws Exception {
        enableRoleDefinitions();enableConstraintChanges(false);
        var conditions=nativeConditionCommands(record->{throw new AssertionError("Managed source mutation reached audit");});
        jdbc.update("INSERT INTO pbac_human_policy_governance_receipt VALUES(?,?,?,?,?,CAST(? AS JSON),CAST(? AS JSON),CURRENT_TIMESTAMP)",
            UUID.randomUUID().toString(),"a".repeat(64),"b".repeat(64),"c".repeat(64),"isolated-reviewer","{}",
            "{\"entries\":[{\"roleId\":2,\"assignmentId\":999}]}");
        var before=jdbc.queryForMap("SELECT * FROM role WHERE id=2");var bindings=targetPermissions();
        var definitions=roleDefinitions(record->{throw new AssertionError("Managed role mutated");});
        var permissions=permissionChanges(record->{throw new AssertionError("Managed grants mutated");});
        var constraints=constraintChanges(record->{throw new AssertionError("Managed hierarchy mutated");});
        List<org.junit.jupiter.api.function.Executable> attacks=List.of(
            ()->definitions.update(2,roleDefinition("TARGET","Changed finite role")),
            ()->definitions.delete(2),
            ()->permissions.change(2,new com.tiny.platform.identityaccess.application.dto.role.RolePermissionDelta(List.of(24L),List.of())),
            ()->conditions.write(2,1,new com.tiny.platform.identityaccess.application.dto.role.GrantConditionCommand(UUID.randomUUID(),"ABSENT",NATIVE_FALSE)),
            ()->constraints.upsertPlatformRoleHierarchyEdge(1L,2L),
            ()->constraints.upsertPlatformRoleHierarchyEdge(2L,1L),
            ()->constraints.deletePlatformRoleHierarchyEdge(1L,2L));
        for(var attack:attacks) {
            var rejected=assertThrows(org.springframework.security.access.AccessDeniedException.class,attack);
            assertEquals("Governance source requires its dedicated finite lifecycle command",rejected.getMessage());
        }
        assertEquals(before,jdbc.queryForMap("SELECT * FROM role WHERE id=2"));assertEquals(bindings,targetPermissions());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_hierarchy",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_grant_condition_receipt",Integer.class));
    }

    @Test void governanceOwnershipUsesCurrentReadAfterEarlierRepeatableReadSnapshot() {
        var current=new TransactionTemplate(manager);current.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        current.executeWithoutResult(tx->{
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_human_policy_governance_receipt",Integer.class));
            writer.update("INSERT INTO pbac_human_policy_governance_receipt VALUES(?,?,?,?,?,CAST(? AS JSON),CAST(? AS JSON),CURRENT_TIMESTAMP)",
                UUID.randomUUID().toString(),"a".repeat(64),"b".repeat(64),"c".repeat(64),"isolated-reviewer","{}",
                "{\"entries\":[{\"roleId\":1,\"assignmentId\":1}]}");
            assertThrows(org.springframework.security.access.AccessDeniedException.class,()->roleWrites.applyUserPlatformRoleChange(7L,1L,"REVOKE"));
        });
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE id=1",Integer.class));
    }

    /** Test-only cross-node handshake; the same authenticated subject remains in this JVM throughout. */
    @Test void sharedRevocationFixtureIncludesMenuFinalConsumers() throws Exception {
        var executor=java.util.concurrent.Executors.newSingleThreadExecutor();
        var remote=executor.submit(()->{
            long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(60);
            while(System.nanoTime()<deadline){
                if(writer.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='pbac_probe_control'",Integer.class)==1
                    &&writer.queryForList("SELECT stage FROM pbac_probe_control WHERE id=1",String.class).contains("READY")){
                    writer.update("DELETE FROM role_permission WHERE permission_id IN(941,942,955,961)");
                    writer.update("UPDATE pbac_probe_control SET stage='ACTIVATION_REVOKED' WHERE id=1");
                    while(!"ACTIVATION_CHECKED".equals(writer.queryForObject("SELECT stage FROM pbac_probe_control WHERE id=1",String.class))){
                        if(System.nanoTime()>=deadline)throw new IllegalStateException("Activation revocation was not checked");
                        try{Thread.sleep(20);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IllegalStateException(interrupted);}
                    }
                    writer.update("UPDATE role_assignment SET status='REVOKED' WHERE id IN(1,70001)");
                    writer.update("UPDATE pbac_probe_control SET stage='REVOKED' WHERE id=1");return;
                }
                try{Thread.sleep(20);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IllegalStateException(interrupted);}
            }
            throw new IllegalStateException("Shared fixture did not become ready");
        });
        try{observeCrossNodeRevocation();remote.get(65,java.util.concurrent.TimeUnit.SECONDS);}finally{remote.cancel(true);executor.shutdownNow();}
    }

    void observeCrossNodeRevocation() throws Exception {
        enableCatalog(new PolicyModel.Constant(true));
        enableUserReads();
        enableManagedRoleRead();
        var managed=managedRoles(decisions::add);assertTrue(managed.detail(2).isPresent());
        var profiles=userQueries(decisions::add);assertTrue(profiles.get(10L).isPresent());assertTrue(profiles.roles(10L).isEmpty());
        var catalog=catalog(decisions::add);assertEquals(2,catalog.findOptions(null,20).size());
        assertEquals(1, service.list(null, null, org.springframework.data.domain.PageRequest.of(0, 20)).getTotalElements());
        writer.update("UPDATE platform_role_assignment_request SET requested_by=7 WHERE id=9");
        service.precheck(precheckProposal());
        writer.update("UPDATE platform_role_assignment_request SET requested_by=8 WHERE id=9");
        enableProfileMutations();
        var lifecycle=profileMutations(record->{});
        enableRoleChanges();
        enableRoleDefinitions();
        enableAuditRetention();var retention=auditRetention(record->{});oldAudit(null);assertEquals(1,retention.purge(90));
        enableAuditQueries();var auditQueries=auditQueries(decisions::add);var auditDomain=com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditQueries.Domain.PLATFORM;
        assertEquals(3,auditQueries.list(auditDomain,auditQuery(null),0,20).total());jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (1,45,0)");
        assertEquals(2,auditQueries.<Integer>export(auditDomain,auditQuery(null),null,null,List::size).intValue());
        enableAuthenticationQueries(true);var authenticationQueries=authenticationQueries(decisions::add);var authenticationDomain=com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries.Domain.PLATFORM;
        jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES (52,'account:login-history:read',TRUE,0)");jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (1,52,0)");
        var selfActive=transactions.execute(tx->policies.readActiveForExecution());var selfRules=new ArrayList<>(selfActive.policies());
        selfRules.add(new PolicyModel.Policy("self-login",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),"account:login-history:read","self-login-event",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        policies.bootstrapIsolatedValidation(selfActive.epoch(),new PolicyRelease(selfActive.epoch()+1,selfRules,selfActive.platformConstraints()),"fixture-publisher");
        assertEquals(1,authenticationQueries.currentLoginHistory(0,20).total());
        assertEquals(3,authenticationQueries.list(authenticationDomain,authenticationQuery(null),0,20).total());jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (1,47,0)");
        assertEquals(2,authenticationQueries.<Integer>export(authenticationDomain,authenticationQuery(null),null,null,List::size).intValue());
        var definitions=roleDefinitions(record->{});definitions.update(2,roleDefinition("TARGET","Target"));
        enableConstraintChanges(false);var constraintChanges=constraintChanges(record->{});constraintChanges.deletePlatformRoleMutex(1L,2L);
        enableConstraintQueries(false);var constraintQueries=constraintQueries(decisions::add);assertEquals(1,constraintQueries.cardinality(true).size());
        enableViolationQueries(false);var violationQueries=violationQueries(decisions::add);assertEquals(1,platformViolations(violationQueries).getTotalElements());
        enableDictionary();var dictionaryRuntime=dictionary((action,epoch,before,after)->{});long dictionaryType=dictionaryRuntime.createType(dictionaryType("SHARED"));dictionaryRuntime.findTypeById(dictionaryType).orElseThrow();
        enableTokenInspection();var diagnostic=tokenInspection(value->diagnosticJwt(21),decisions::add);diagnostic.inspect("fixture");
        enableIdempotentConsole();var consoleRuntime=consolePbac(record->{});long consoleRule=consoleRuntime.createRule(new com.tiny.platform.application.idempotent.pbac.IdempotentConsoleCommands.Rule("shared",null,null,true,30));
        enableIdempotentMetrics();var metrics=metricQueries(new com.tiny.platform.infrastructure.idempotent.metrics.IdempotentMetricsService(null),decisions::add);metrics.summary(21L);
        enablePermissionChanges();
        enablePermissionReads(null);
        enablePermissionCatalog();
        var permissionCatalog=permissionCatalog(decisions::add);assertEquals(23L,permissionCatalog.options(null,10).getFirst().id());assertEquals(1,permissionCatalog.roles(23).size());
        enablePermissionStatus();var permissionStatus=permissionStatus(record->{});permissionStatus.update(23,false);
        var bindings=permissionQueries(decisions::add);assertEquals(List.of(23L),bindings.visiblePermissionIds(2));
        var permissions=permissionChanges(record->{});
        var permissionDelta=new com.tiny.platform.identityaccess.application.dto.role.RolePermissionDelta(List.of(),List.of(23L));
        permissions.change(2,permissionDelta);
        var delta=new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta(List.of(2L),List.of());
        var changes=roleChanges(record->{});
        changes.execute(10,delta,true,time->roleWrites.precheckUserPlatformRoleChanges(10L,delta,time));
        writer.update("UPDATE role SET approval_mode='ONE_STEP' WHERE id=2");
        var platformAuthentication=SecurityContextHolder.getContext().getAuthentication();
        enableRoleMembers(true);var memberQueries=memberQueries();var memberChanges=memberChanges(mock(RoleConstraintService.class),record->{});
        assertEquals(1,memberQueries.visibleMembers(70002).size());assertEquals(1,memberQueries.candidates(70002,null,10).size());
        enableUserList(true);var sharedUserList=userList(decisions::add);assertEquals(4,sharedUserList.read(userQuery(),org.springframework.data.domain.PageRequest.of(0,20)).getTotalElements());
        enableUserRoles(true);var userRoles=userRoleAssignments(mock(RoleConstraintService.class),record->{});
        assertEquals(1,userRoles.visibleAssignments(70010).size());assertEquals(1,userRoles.candidates(70010,null,10).size());
        enableTenantDictionaryAuthority(true);var tenantDictionaryRuntime=tenantDictionary((tenant,action,epoch,before,after)->{});long tenantDictionaryType=tenantDictionaryRuntime.createType(new com.tiny.platform.core.dict.dto.TenantDictionaryCommands.Type("TENANT_SHARED","Tenant",null,null,true,0));tenantDictionaryRuntime.findTypeById(tenantDictionaryType).orElseThrow();
        enableNumberingRules(true,true);var numberingRuntime=numberingRules((tenant,actor,action,epoch,before,after)->{});var numberingVersion=numberingRuntime.saveDraft(numberingDraft("SHARED_NUMBERING"));numberingRuntime.listRules(0,10);
        enableNumberingLedger(true);var sharedLedger=numberingLedger(decisions::add);assertEquals(1,sharedLedger.listHistory(2).size());
        enableRegulatoryLedgerSchema();enableNumberingAllocationAuthority(true);var sharedAllocations=allocationCommands(record->{});sharedAllocations.voidNumber(new com.tiny.platform.numbering.api.VoidNumberCommand(2,"shared void","shared-void"));
        enableNumberingRegulatory(true);
        jdbc.update("INSERT INTO document_number_allocation(id,tenant_id,rule_code,rule_version,request_id,request_fingerprint,business_type,business_id,document_number,sequence_value,period_key,status,created_at) VALUES(4,'21','RULE',1,'shared-reg',REPEAT('d',64),'invoice','reg-business','REG-SHARED',4,'2026','BOUND',NOW())");
        jdbc.update("INSERT INTO numbering_regulatory_ledger(id,tenant_id,allocation_id,number_value,rule_code,ledger_book,fiscal_period,business_type,business_id,status,request_id,posted_by,posted_at,updated_at,posted_by_user_id) VALUES(1,'21',4,'REG-SHARED','RULE','BOOK','2026','invoice','reg-business','POSTED','shared-reg','70007',NOW(),NOW(),70007)");
        var sharedRegulatory=regulatory(record->{});assertEquals(1,sharedRegulatory.entries("BOOK","2026",1).size());var sharedRegulatoryRequest=new com.tiny.platform.numbering.api.RequestRegulatoryActionCommand(1,com.tiny.platform.numbering.api.RegulatoryActionType.VOID,"reason","shared-reg-request",null);sharedRegulatory.requestAction(sharedRegulatoryRequest);sharedRegulatory.requestAction(sharedRegulatoryRequest);
        enableBusinessFlow(true);var sharedFlow=businessFlow(record->{});var sharedExternal=externalCommand("shared-external","SHARED");var sharedRelation=relationCommand("shared-relation","order-1");sharedFlow.registerExternalNumber(sharedExternal);sharedFlow.link(sharedRelation);assertEquals(1,sharedFlow.externalNumbers("invoice","invoice-1").size());assertEquals(1,sharedFlow.relations("order","order-1").size());
        enableGovernanceCandidate(true);var sharedGovernance=governanceCandidate(record->{});var sharedTemplate=seedGovernanceTemplate("SHARED_GOVERNANCE");var sharedDerive=governanceSelection(sharedTemplate);assertEquals(1,sharedGovernance.currentTemplateDiff().missing());sharedGovernance.currentQuota();assertEquals(1,sharedGovernance.deriveMissingTemplateRules(sharedDerive).derivedRules());assertEquals(0,sharedGovernance.deriveMissingTemplateRules(sharedDerive).derivedRules());
        enableMembershipLifecycle(true);var sharedMembership=membershipLifecycle(realRoleConstraints(),record->{});var sharedMembershipList=membershipQueries(decisions::add);assertEquals(4,sharedMembershipList.list(0,20).total());sharedMembership.change(70010,"suspend","0");sharedMembership.change(70010,"resume","1");assertEquals("2",sharedMembership.read(70010).revision());var sharedMembershipBatch=List.of(new com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantMembershipOperations.Selection("70010","2"),new com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantMembershipOperations.Selection("70012","0"));sharedMembership.changeMany("suspend",sharedMembershipBatch);sharedMembership.changeMany("resume",List.of(new com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantMembershipOperations.Selection("70010","3"),new com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantMembershipOperations.Selection("70012","1")));
        enableRunControl(true);var sharedRunControl=runControl(record->{});assertEquals("NONE",sharedRunControl.read(801,901).phase());var sharedRunPause=controlInput("0");var sharedRunPaused=sharedRunControl.command(801,901,"pause",sharedRunPause);var sharedRunResume=sharedRunControl.command(801,901,"resume",controlInput(sharedRunPaused.version()));
        enableOrganizationQuery(true);var sharedOrganizations=organizationQueries(records->{});assertEquals(3,sharedOrganizations.list().size());assertEquals(1,sharedOrganizations.tree().size());assertEquals("1202",sharedOrganizations.read(1202).id());
        enableSchedulingAudit(false,true);var sharedSchedulingAudit=schedulingAudit(records->{});assertEquals("2",sharedSchedulingAudit.list(false,null,null,0,10).totalElements());sharedSchedulingAudit.read(false,"1401");
        enableSchedulingTaskType(false,true);var sharedTaskType=schedulingTaskType(records->{});assertEquals("2",sharedTaskType.list(false,null,null,0,10).totalElements());sharedTaskType.read(false,"1401");
        enableSchedulingTask(false,true);var sharedTask=schedulingTask(records->{});assertEquals("2",sharedTask.list(false,null,"task-fixture",null,0,10).totalElements());sharedTask.read(false,"1601");
        enableTaskTypeWrites(false,true);var sharedTypeWrites=taskTypeWrites(record->{});var sharedTenantType=sharedTypeWrites.execute(false,"create",null,taskTypeCommand("create",null));sharedTenantType=sharedTypeWrites.execute(false,"update",sharedTenantType.id(),taskTypeCommand("update","0"));final var tenantTypeResult=sharedTenantType;
        enableTaskWrites(false,true);allowTaskActivation(false,true);enableNativeSchedulingConsent(false);var tenantTaskWrites=taskWrites(record->{});var tenantTaskCreate=taskCommand("create",null);((tools.jackson.databind.node.ObjectNode)tenantTaskCreate.get("definition")).put("executionAuthorityUntil",clock.instant().plusSeconds(86400).toString()).put("autoScheduleEnabled",true).put("scheduleType","FIX_RATE").put("scheduleConfig","10");var tenantTaskCreated=tenantTaskWrites.execute(false,"create",null,tenantTaskCreate);var tenantTaskUpdate=taskCommand("update","0");((tools.jackson.databind.node.ObjectNode)tenantTaskUpdate.get("definition")).put("executionAuthorityUntil",clock.instant().plusSeconds(86400).toString()).put("autoScheduleEnabled",true).put("scheduleType","FIX_RATE").put("scheduleConfig","10");var tenantTaskResult=tenantTaskWrites.execute(false,"update",tenantTaskCreated.id(),tenantTaskUpdate);assertEquals("1",tenantTaskResult.revision());
        enableChainCommands(false,true);var tenantChainWrites=chainWrites(record->{});var tenantChainCreate=chainCommand("create",null);((tools.jackson.databind.node.ObjectNode)tenantChainCreate.get("definition")).put("executionAuthorityUntil",clock.instant().plusSeconds(86400).toString()).put("enabled",true).put("fixedRateSeconds",10);var tenantChainCreated=tenantChainWrites.execute(false,"create",null,tenantChainCreate);var tenantChainUpdate=chainCommand("update","0");((tools.jackson.databind.node.ObjectNode)tenantChainUpdate.get("definition")).put("executionAuthorityUntil",clock.instant().plusSeconds(86400).toString()).put("enabled",true).put("fixedRateSeconds",10);var tenantChainResult=tenantChainWrites.execute(false,"update",tenantChainCreated.id(),tenantChainUpdate);var tenantChainReads=chainReads();assertEquals("1",tenantChainReads.list(false,"new-chain",null,0,10).totalElements());tenantChainReads.read(false,tenantChainResult.id());
        var tenantVersionFixture=prepareSharedVersionFixture(false);

        enableExportQueries(false,true);var sharedExportQueries=exportQueries(records->{});assertEquals(2,sharedExportQueries.list(false).size());assertEquals("00000000-0000-0000-0000-000000001301",sharedExportQueries.read(false,"00000000-0000-0000-0000-000000001301").taskId());
        numberingRuntime.schedulePublication(new com.tiny.platform.numbering.api.ScheduleRulePublicationCommand("SHARED_NUMBERING",1,numberingVersion.lockVersion(),clock.instant().plusSeconds(1)));clock.advance();var numberingScheduleStore=new com.tiny.platform.numbering.jdbc.JdbcScheduledRulePublicationStore(org.springframework.jdbc.core.simple.JdbcClient.create(source),manager);var numberingClaim=numberingScheduleStore.claimDue(clock.instant(),clock.instant().plusSeconds(300)).orElseThrow();
        SecurityContextHolder.getContext().setAuthentication(platformAuthentication);TenantContext.clear();TenantContext.setActiveScopeType("PLATFORM");restoreOriginalFixtureCredential();
        enableSchedulingAudit(true,true);assertEquals("1",sharedSchedulingAudit.list(true,null,null,0,10).totalElements());sharedSchedulingAudit.read(true,"1404");
        enableSchedulingTaskType(true,true);assertEquals("1",sharedTaskType.list(true,null,null,0,10).totalElements());sharedTaskType.read(true,"1404");
        enableSchedulingTask(true,true);assertEquals("1",sharedTask.list(true,null,"task-fixture",null,0,10).totalElements());sharedTask.read(true,"1604");
        enableTaskTypeWrites(true,true);var sharedPlatformType=sharedTypeWrites.execute(true,"create",null,taskTypeCommand("create",null));sharedPlatformType=sharedTypeWrites.execute(true,"update",sharedPlatformType.id(),taskTypeCommand("update","0"));final var platformTypeResult=sharedPlatformType;
        enableTaskWrites(true,true);allowTaskActivation(true,true);enableNativeSchedulingConsent(true);var platformTaskWrites=taskWrites(record->{});var platformTaskCreate=taskCommand("create",null);((tools.jackson.databind.node.ObjectNode)platformTaskCreate.get("definition")).put("executionAuthorityUntil",clock.instant().plusSeconds(86400).toString()).put("autoScheduleEnabled",true).put("scheduleType","FIX_RATE").put("scheduleConfig","10");var platformTaskCreated=platformTaskWrites.execute(true,"create",null,platformTaskCreate);var platformTaskUpdate=taskCommand("update","0");((tools.jackson.databind.node.ObjectNode)platformTaskUpdate.get("definition")).put("executionAuthorityUntil",clock.instant().plusSeconds(86400).toString()).put("autoScheduleEnabled",true).put("scheduleType","FIX_RATE").put("scheduleConfig","10");var platformTaskResult=platformTaskWrites.execute(true,"update",platformTaskCreated.id(),platformTaskUpdate);assertEquals("1",platformTaskResult.revision());
        enableChainCommands(true,true);var platformChainWrites=chainWrites(record->{});var platformChainCreate=chainCommand("create",null);((tools.jackson.databind.node.ObjectNode)platformChainCreate.get("definition")).put("executionAuthorityUntil",clock.instant().plusSeconds(86400).toString()).put("enabled",true).put("fixedRateSeconds",10);var platformChainCreated=platformChainWrites.execute(true,"create",null,platformChainCreate);var platformChainUpdate=chainCommand("update","0");((tools.jackson.databind.node.ObjectNode)platformChainUpdate.get("definition")).put("executionAuthorityUntil",clock.instant().plusSeconds(86400).toString()).put("enabled",true).put("fixedRateSeconds",10);var platformChainResult=platformChainWrites.execute(true,"update",platformChainCreated.id(),platformChainUpdate);var platformChainReads=chainReads();assertEquals("1",platformChainReads.list(true,"new-chain",null,0,10).totalElements());platformChainReads.read(true,platformChainResult.id());
        var platformVersionFixture=prepareSharedVersionFixture(true);

        enableClusterQuery(true);var sharedClusterQuery=clusterQuery(record->{},()->Map.of("observedAt","shared"));assertEquals("shared",sharedClusterQuery.read().get("observedAt"));
        enableExecutorQuery(false,true);var sharedExecutorQuery=executorQuery(record->{},tenant->List.of(executorDescriptor("shared","BEAN")));assertEquals(1,sharedExecutorQuery.list(true).size());
        enableExportQueries(true,true);assertEquals(1,sharedExportQueries.list(true).size());assertEquals("00000000-0000-0000-0000-000000001304",sharedExportQueries.read(true,"00000000-0000-0000-0000-000000001304").taskId());
        enableTenantDirectory(true);enablePlatformTenantUsers(true);var sharedStewardship=platformTenantUsers(decisions::add);assertEquals(1,sharedStewardship.list(21L,userQuery(),org.springframework.data.domain.PageRequest.of(0,10)).getTotalElements());assertTrue(sharedStewardship.get(21L,70010L).isPresent());
        var sharedTenantDirectory=tenantDirectory(decisions::add);assertEquals(1,sharedTenantDirectory.query(new com.tiny.platform.tenantmanagement.application.dto.TenantRequestDto(),tenantPage()).totalElements());assertTrue(sharedTenantDirectory.findViewById(21L).isPresent());
        enableMenuAdministration(false,true);enableMenuNavigation(false,true);
        var sharedMenus=menus((tenant,actor,action,epoch,before,after)->{});sharedMenus.create(menuCommand("SHARED_NAVIGATION",null));
        var sharedNavigation=navigation();assertEquals(1,sharedNavigation.read().menus().size());
        enableLeafCarriers(false,true);var sharedCarriers=carriers((tenant,actor,kind,action,epoch,before,after)->{});
        long sharedEndpoint=sharedCarriers.create(com.tiny.platform.accesscontrol.domain.model.CarrierKind.API_ENDPOINT,endpoint("SharedEndpoint","/sys/roles"));
        long sharedButton=sharedCarriers.create(com.tiny.platform.accesscontrol.domain.model.CarrierKind.UI_ACTION,button("SharedButton"));

        enableUiProjectionAuthority(false,true);var sharedUiProjection=uiProjection();
        sharedCarriers.requirements(com.tiny.platform.accesscontrol.domain.model.CarrierKind.UI_ACTION,sharedButton,new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements("0",List.of(new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements.Requirement(jdbc.queryForObject("SELECT id FROM permission WHERE permission_code='access:menu:read'",Long.class),0,false))));
        assertEquals(1,sharedUiProjection.read("/fixture").items().size());
        enableTenantSummary(true);var sharedTenantSummary=tenantSummary(decisions::add);assertEquals(21L,sharedTenantSummary.read(21L).tenantId());
        enableTenantLifecycle(true);var sharedTenantLifecycle=tenantLifecycle(record->{});sharedTenantLifecycle.execute(21L,"unfreeze");
        enableTenantProfile(true);var sharedTenantProfile=tenantProfile(record->{});sharedTenantProfile.update(21L,new com.tiny.platform.tenantmanagement.application.TenantProfileCommands.Update(jdbc.queryForObject("SELECT profile_revision FROM tenant WHERE id=21",String.class),Map.of("remark","shared profile")));
        jdbc.execute("CREATE TABLE pbac_probe_control (id INT PRIMARY KEY,stage VARCHAR(32) NOT NULL) ENGINE=InnoDB");
        jdbc.update("INSERT INTO pbac_probe_control VALUES (1,'READY')");
        System.out.println("READY BUSINESS SHARED " + database);
        System.out.flush();
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(120);
        while(!"ACTIVATION_REVOKED".equals(writer.queryForObject("SELECT stage FROM pbac_probe_control WHERE id=1",String.class))){
            if(System.nanoTime()>=deadline)throw new IllegalStateException("Cross-node activation revocation not received");
            Thread.sleep(100);
        }
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->platformTaskWrites.execute(true,"create",null,platformTaskCreate));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->platformTaskWrites.execute(true,"update",platformTaskResult.id(),platformTaskUpdate));
        assertEquals("2",platformTaskWrites.execute(true,"update",platformTaskResult.id(),taskCommand("update","1")).revision());
        assertNull(jdbc.queryForObject("SELECT next_trigger_at FROM scheduling_task WHERE id=?",java.sql.Timestamp.class,platformTaskResult.id()));
        System.out.println("PASS BUSINESS SHARED platform task activation revocation rejects replay and permits authorized disable");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->platformChainWrites.execute(true,"create",null,platformChainCreate));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->platformChainWrites.execute(true,"update",platformChainResult.id(),platformChainUpdate));assertEquals("2",platformChainWrites.execute(true,"update",platformChainResult.id(),chainCommand("update","1")).revision());System.out.println("PASS BUSINESS SHARED platform chain activation revocation rejects replay and permits authorized disable");

        memberContext();
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tenantTaskWrites.execute(false,"create",null,tenantTaskCreate));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tenantTaskWrites.execute(false,"update",tenantTaskResult.id(),tenantTaskUpdate));
        assertEquals("2",tenantTaskWrites.execute(false,"update",tenantTaskResult.id(),taskCommand("update","1")).revision());
        assertNull(jdbc.queryForObject("SELECT next_trigger_at FROM scheduling_task WHERE id=?",java.sql.Timestamp.class,tenantTaskResult.id()));
        System.out.println("PASS BUSINESS SHARED tenant task activation revocation rejects replay and permits authorized disable");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tenantChainWrites.execute(false,"create",null,tenantChainCreate));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tenantChainWrites.execute(false,"update",tenantChainResult.id(),tenantChainUpdate));assertEquals("2",tenantChainWrites.execute(false,"update",tenantChainResult.id(),chainCommand("update","1")).revision());System.out.println("PASS BUSINESS SHARED tenant chain activation revocation rejects replay and permits authorized disable");

        SecurityContextHolder.getContext().setAuthentication(platformAuthentication);TenantContext.clear();TenantContext.setActiveScopeType("PLATFORM");restoreOriginalFixtureCredential();
        writer.update("UPDATE pbac_probe_control SET stage='ACTIVATION_CHECKED' WHERE id=1");
        while (!"REVOKED".equals(writer.queryForObject("SELECT stage FROM pbac_probe_control WHERE id=1", String.class))) {
            if (System.nanoTime() >= deadline) { throw new IllegalStateException("Cross-node revocation not received"); }
            Thread.sleep(100);
        }
        assertThrows(PbacExecutionService.AuthorizationRejected.class,
            () -> service.list(null, null, org.springframework.data.domain.PageRequest.of(0, 20)));
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.approve(9L, null));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,sharedNavigation::read);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,sharedMenus::treeAll);
        System.out.println("PASS BUSINESS SHARED menu administration and navigation reject committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedCarriers.detail(com.tiny.platform.accesscontrol.domain.model.CarrierKind.API_ENDPOINT,sharedEndpoint));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedCarriers.delete(com.tiny.platform.accesscontrol.domain.model.CarrierKind.UI_ACTION,sharedButton));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedCarriers.requirements(com.tiny.platform.accesscontrol.domain.model.CarrierKind.API_ENDPOINT,sharedEndpoint));
        System.out.println("PASS BUSINESS SHARED leaf carrier definitions and requirements reject committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedUiProjection.read("/fixture"));
        System.out.println("PASS BUSINESS SHARED UI projection rejects committed remote revocation");

        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedStewardship.list(21L,userQuery(),org.springframework.data.domain.PageRequest.of(0,10)));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedStewardship.get(21L,70010L));
        System.out.println("PASS BUSINESS SHARED platform tenant user reads reject committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedSchedulingAudit.list(true,null,null,0,10));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedSchedulingAudit.read(true,"1404"));System.out.println("PASS BUSINESS SHARED platform scheduling audit rejects committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedTask.list(true,null,"task-fixture",null,0,10));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedTask.read(true,"1604"));System.out.println("PASS BUSINESS SHARED platform task query rejects committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedTaskType.list(true,null,null,0,10));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedTaskType.read(true,"1404"));System.out.println("PASS BUSINESS SHARED platform task type rejects committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedTypeWrites.execute(true,"create",null,taskTypeCommand("create",null)));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedTypeWrites.execute(true,"update",platformTypeResult.id(),taskTypeCommand("update","1")));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedTypeWrites.execute(true,"delete",platformTypeResult.id(),taskTypeCommand("delete","1")));System.out.println("PASS BUSINESS SHARED platform task type commands reject committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->platformTaskWrites.execute(true,"create",null,taskCommand("create",null)));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->platformTaskWrites.execute(true,"update",platformTaskResult.id(),taskCommand("update","1")));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->platformTaskWrites.execute(true,"delete",platformTaskResult.id(),taskCommand("delete","1")));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->platformTaskWrites.execute(true,"update",platformTaskResult.id(),platformTaskUpdate));
        assertEquals(2,jdbc.queryForObject("SELECT revision FROM scheduling_task WHERE id=?",Integer.class,platformTaskResult.id()));
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_task_command WHERE result_id=?",Integer.class,platformTaskResult.id()));
        System.out.println("PASS BUSINESS SHARED platform task commands and receipt replay reject committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->platformChainReads.list(true,null,null,0,10));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->platformChainReads.read(true,platformChainResult.id()));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->platformChainWrites.execute(true,"create",null,platformChainCreate));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->platformChainWrites.execute(true,"update",platformChainResult.id(),platformChainUpdate));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->platformChainWrites.execute(true,"delete",platformChainResult.id(),chainCommand("delete","2")));assertEquals(2,jdbc.queryForObject("SELECT revision FROM scheduling_chain WHERE id=?",Integer.class,platformChainResult.id()));assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_command WHERE result_id=?",Integer.class,platformChainResult.id()));System.out.println("PASS BUSINESS SHARED platform chain queries commands and receipt replay reject committed remote revocation");
        verifySharedVersionRevocation(true,platformVersionFixture);

        assertThrows(org.springframework.security.access.AccessDeniedException.class,sharedClusterQuery::read);System.out.println("PASS BUSINESS SHARED scheduling cluster rejects committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedExecutorQuery.list(true));System.out.println("PASS BUSINESS SHARED executor catalogue rejects committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedExportQueries.list(true));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedExportQueries.read(true,"00000000-0000-0000-0000-000000001304"));System.out.println("PASS BUSINESS SHARED platform export queries reject committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedTenantDirectory.findViewById(21L));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedTenantDirectory.query(new com.tiny.platform.tenantmanagement.application.dto.TenantRequestDto(),tenantPage()));
        System.out.println("PASS BUSINESS SHARED tenant directory rejects committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedTenantSummary.read(21L));System.out.println("PASS BUSINESS SHARED tenant authorization summary rejects committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedTenantLifecycle.execute(21L,"freeze"));assertEquals("ACTIVE",jdbc.queryForObject("SELECT lifecycle_status FROM tenant WHERE id=21",String.class));System.out.println("PASS BUSINESS SHARED tenant lifecycle rejects committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedTenantProfile.update(21L,new com.tiny.platform.tenantmanagement.application.TenantProfileCommands.Update(jdbc.queryForObject("SELECT profile_revision FROM tenant WHERE id=21",String.class),Map.of("remark","denied"))));assertEquals("shared profile",jdbc.queryForObject("SELECT remark FROM tenant WHERE id=21",String.class));System.out.println("PASS BUSINESS SHARED tenant profile rejects committed remote revocation");
        assertEquals("PENDING", status());
        assertEquals(0, targetGrants());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->catalog.findOptions(null,20));
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.precheck(precheckProposal()));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->profiles.get(10L));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->profiles.roles(10L));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->changes.execute(10,delta,false,time->fail("remote revoked write")));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->changes.execute(10,delta,true,time->fail("remote revoked precheck")));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->lifecycle.changeStatus(10,"DISABLED"));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->lifecycle.create(10,"new","DISABLED"));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->managed.detail(2));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->managed.options());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->permissions.change(2,permissionDelta));
        assertEquals(List.of(25L),targetPermissions());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->bindings.visiblePermissionIds(2));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->permissionCatalog.options(null,10));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->permissionCatalog.roles(23));
        System.out.println("PASS BUSINESS SHARED permission definitions and reverse bindings reject committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->permissionStatus.update(23,true));
        System.out.println("PASS BUSINESS SHARED permission status rejects committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->retention.purge(90));
        System.out.println("PASS BUSINESS SHARED audit retention rejects committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->authenticationQueries.list(authenticationDomain,authenticationQuery(null),0,20));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->authenticationQueries.export(authenticationDomain,authenticationQuery(null),null,null,List::size));
        System.out.println("PASS BUSINESS SHARED authentication audit query and export reject committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->auditQueries.list(auditDomain,auditQuery(null),0,20));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->auditQueries.export(auditDomain,auditQuery(null),null,null,List::size));
        System.out.println("PASS BUSINESS SHARED audit queries and export reject committed remote revocation");
        System.out.println("PASS BUSINESS SHARED permission binding reads reject committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->definitions.update(2,roleDefinition("TARGET","Changed")));
        System.out.println("PASS BUSINESS SHARED role definitions reject committed remote revocation");
        System.out.println("PASS BUSINESS SHARED permission delegation rejects committed remote revocation");
        System.out.println("PASS BUSINESS SHARED managed role reads reject committed remote revocation");
        System.out.println("PASS BUSINESS SHARED profile lifecycle rejects committed remote revocation");
        System.out.println("PASS BUSINESS SHARED role delta and precheck reject committed remote revocation");
        System.out.println("PASS BUSINESS SHARED platform user queries reject committed remote revocation");
        System.out.println("PASS BUSINESS SHARED proposal precheck rejects committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->platformViolations(violationQueries));
        System.out.println("PASS BUSINESS SHARED violation queries reject committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->constraintQueries.cardinality(true));
        System.out.println("PASS BUSINESS SHARED constraint queries reject committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->constraintChanges.deletePlatformRoleMutex(1L,2L));
        System.out.println("PASS BUSINESS SHARED constraint mutations reject committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->metrics.summary(21L));
        System.out.println("PASS BUSINESS SHARED metrics reject committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->consoleRuntime.list(com.tiny.platform.application.idempotent.pbac.IdempotentConsoleCommands.Kind.RULE,0,10));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->consoleRuntime.deleteRule(consoleRule));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM sys_idempotent_rule WHERE id=?",Integer.class,consoleRule));
        System.out.println("PASS BUSINESS SHARED console queries and mutations reject committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->dictionaryRuntime.findTypeById(dictionaryType));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->dictionaryRuntime.deleteType(dictionaryType));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM dict_type WHERE id=?",Integer.class,dictionaryType));
        System.out.println("PASS BUSINESS SHARED dictionary queries and mutations reject committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->diagnostic.inspect("fixture"));
        System.out.println("PASS BUSINESS SHARED token inspection rejects committed remote revocation");
        System.out.println("PASS BUSINESS SHARED role catalog rejects committed remote revocation");
        System.out.println("PASS BUSINESS SHARED current query and approval reject committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->authenticationQueries.currentLoginHistory(0,20));
        System.out.println("PASS BUSINESS SHARED self login history rejects committed remote revocation");
        memberContext();
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedUserList.read(userQuery(),org.springframework.data.domain.PageRequest.of(0,20)));System.out.println("PASS BUSINESS SHARED tenant user list rejects committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->memberQueries.visibleMembers(70002));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->memberQueries.candidates(70002,null,10));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->memberChanges.change(70002,memberDelta()));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE id=71001",Integer.class));
        System.out.println("PASS BUSINESS SHARED tenant role member query and delta reject committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->userRoles.visibleAssignments(70010));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->userRoles.candidates(70010,null,10));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->userRoles.change(70010,userRoleDelta()));
        System.out.println("PASS BUSINESS SHARED tenant user role query and delta reject committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->numberingRuntime.listRules(0,10));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->numberingRuntime.publish(new com.tiny.platform.numbering.api.PublishNumberingRuleCommand("SHARED_NUMBERING",1,numberingVersion.lockVersion())));SecurityContextHolder.clearContext();com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();TenantContext.clear();assertThrows(org.springframework.security.access.AccessDeniedException.class,()->numberingRuntime.execute(numberingClaim));assertEquals("DRAFT",jdbc.queryForObject("SELECT v.status FROM document_number_rule_version v JOIN document_number_rule r ON r.id=v.rule_id AND r.tenant_id=v.tenant_id WHERE r.tenant_id='21' AND r.rule_code='SHARED_NUMBERING' AND v.version_no=1",String.class));memberContext();
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedGovernance.currentQuota());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedGovernance.currentTemplateDiff());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedGovernance.deriveMissingTemplateRules(sharedDerive));System.out.println("PASS BUSINESS SHARED numbering governance rejects committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedRunControl.read(801,901));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedRunControl.command(801,901,"pause",sharedRunPause));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedRunControl.command(801,901,"resume",controlInput(sharedRunResume.version())));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_run_control",Integer.class));
        System.out.println("PASS BUSINESS SHARED run control read and replay reject committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedOrganizations.list());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedOrganizations.tree());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedOrganizations.read(1202));
        System.out.println("PASS BUSINESS SHARED organization queries reject committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedSchedulingAudit.list(false,null,null,0,10));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedSchedulingAudit.read(false,"1401"));System.out.println("PASS BUSINESS SHARED tenant scheduling audit rejects committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedTask.list(false,null,"task-fixture",null,0,10));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedTask.read(false,"1601"));System.out.println("PASS BUSINESS SHARED tenant task query rejects committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedTaskType.list(false,null,null,0,10));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedTaskType.read(false,"1401"));System.out.println("PASS BUSINESS SHARED tenant task type rejects committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedTypeWrites.execute(false,"create",null,taskTypeCommand("create",null)));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedTypeWrites.execute(false,"update",tenantTypeResult.id(),taskTypeCommand("update","1")));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedTypeWrites.execute(false,"delete",tenantTypeResult.id(),taskTypeCommand("delete","1")));System.out.println("PASS BUSINESS SHARED tenant task type commands reject committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tenantTaskWrites.execute(false,"create",null,taskCommand("create",null)));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tenantTaskWrites.execute(false,"update",tenantTaskResult.id(),taskCommand("update","1")));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tenantTaskWrites.execute(false,"delete",tenantTaskResult.id(),taskCommand("delete","1")));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tenantTaskWrites.execute(false,"update",tenantTaskResult.id(),tenantTaskUpdate));
        assertEquals(2,jdbc.queryForObject("SELECT revision FROM scheduling_task WHERE id=?",Integer.class,tenantTaskResult.id()));
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_task_command WHERE result_id=?",Integer.class,tenantTaskResult.id()));
        System.out.println("PASS BUSINESS SHARED tenant task commands and receipt replay reject committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tenantChainReads.list(false,null,null,0,10));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tenantChainReads.read(false,tenantChainResult.id()));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tenantChainWrites.execute(false,"create",null,tenantChainCreate));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tenantChainWrites.execute(false,"update",tenantChainResult.id(),tenantChainUpdate));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tenantChainWrites.execute(false,"delete",tenantChainResult.id(),chainCommand("delete","2")));assertEquals(2,jdbc.queryForObject("SELECT revision FROM scheduling_chain WHERE id=?",Integer.class,tenantChainResult.id()));assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_command WHERE result_id=?",Integer.class,tenantChainResult.id()));System.out.println("PASS BUSINESS SHARED tenant chain queries commands and receipt replay reject committed remote revocation");
        verifySharedVersionRevocation(false,tenantVersionFixture);

        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedExportQueries.list(false));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedExportQueries.read(false,"00000000-0000-0000-0000-000000001301"));System.out.println("PASS BUSINESS SHARED tenant export queries reject committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedMembershipList.list(0,20));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedMembership.read(70010));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedMembership.change(70010,"suspend","4"));
        assertEquals("ACTIVE",jdbc.queryForObject("SELECT status FROM tenant_user WHERE id=70010",String.class));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedMembership.changeMany("suspend",List.of(new com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantMembershipOperations.Selection("70010","4"),new com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantMembershipOperations.Selection("70012","2"))));
        assertEquals("ACTIVE",jdbc.queryForObject("SELECT status FROM tenant_user WHERE id=70012",String.class));
        System.out.println("PASS BUSINESS SHARED tenant membership batch rejects committed remote revocation");
        System.out.println("PASS BUSINESS SHARED tenant membership rejects committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedFlow.registerExternalNumber(sharedExternal));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedFlow.link(sharedRelation));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedFlow.externalNumbers("invoice","invoice-1"));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedFlow.relations("order","order-1"));System.out.println("PASS BUSINESS SHARED numbering business flow rejects committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedRegulatory.entries("BOOK","2026",1));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedRegulatory.requestAction(sharedRegulatoryRequest));System.out.println("PASS BUSINESS SHARED numbering regulatory rejects committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedAllocations.voidNumber(new com.tiny.platform.numbering.api.VoidNumberCommand(2,"shared void","shared-void")));System.out.println("PASS BUSINESS SHARED numbering allocation rejects committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedLedger.listHistory(2));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->sharedLedger.exportAllocations(null,null,null,null,null,null,null));System.out.println("PASS BUSINESS SHARED numbering ledger rejects committed remote revocation");
        System.out.println("PASS BUSINESS SHARED numbering query, publication and scheduled requester reject committed remote revocation");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tenantDictionaryRuntime.findTypeById(tenantDictionaryType));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tenantDictionaryRuntime.deleteType(tenantDictionaryType));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM dict_type WHERE id=?",Integer.class,tenantDictionaryType));
        System.out.println("PASS BUSINESS SHARED tenant dictionary queries and mutations reject committed remote revocation");
    }

    @AfterEach void cleanup() {
        SecurityContextHolder.clearContext();
        com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();
        TenantContext.clear();
        try {
            if (factory != null && factory.getObject() != null) {
                factory.destroy();
            }
        } finally {
            try {
                if (database != null) {
                    assertTrue(database.matches("tp_pbac_(?:[a-f0-9]{16}_)?[a-f0-9]{32}"),
                        "Refusing to drop a database outside the fixture namespace");
                    admin.execute("DROP DATABASE `" + database + "`");
                    assertEquals(0, admin.queryForObject(
                        "SELECT COUNT(*) FROM information_schema.SCHEMATA WHERE SCHEMA_NAME = ?",
                        Integer.class, database));
                }
            } finally {
                org.mockito.Mockito.framework().clearInlineMocks();
            }
        }
    }

    /** Owned fixture grants intentionally specify unrestricted source predicates; production never seeds these. */
    private static final class NativeGrantFixtureJdbcTemplate extends JdbcTemplate {
        NativeGrantFixtureJdbcTemplate(javax.sql.DataSource source) { super(source); }
        @Override public int update(String sql) { return update(sql,new Object[0]); }
        @Override public int update(String sql,Object... args) {
            int changed=super.update(sql,args);
            String canonical=sql.replace("`","").stripLeading().toUpperCase(java.util.Locale.ROOT);
            if(canonical.matches("(?s)INSERT\\s+(?:IGNORE\\s+)?INTO\\s+ROLE_PERMISSION\\b.*")) {
                String database=queryForObject("SELECT DATABASE()",String.class);
                if(database==null || !database.matches("tp_pbac_(?:[a-f0-9]{16}_)?[a-f0-9]{32}"))throw new IllegalStateException("Explicit fixture predicate requires owned test database");
                super.update("INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) SELECT rp.id,'{\"kind\":\"constant\",\"value\":true}',0 FROM role_permission rp LEFT JOIN pbac_grant_condition c ON c.role_permission_id=rp.id WHERE c.role_permission_id IS NULL");
            }
            return changed;
        }
    }
    @Test void explicitNativeSourcePredicateRejectsPreviouslyAllowedApproval() {
        writer.update("UPDATE pbac_grant_condition c JOIN role_permission rp ON rp.id=c.role_permission_id SET c.condition_document='{\"kind\":\"constant\",\"value\":false}',c.revision=c.revision+1 WHERE rp.permission_id=1");
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.approve(9L,null));
        assertEquals(0,targetGrants());assertEquals("PENDING",status());
    }
    @Test void missingNativeSourcePredicateCannotUseLegacyPermissionAsFallback() {
        writer.update("DELETE c FROM pbac_grant_condition c JOIN role_permission rp ON rp.id=c.role_permission_id WHERE rp.permission_id=1");
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.approve(9L,null));
        assertEquals(0,targetGrants());assertEquals("PENDING",status());
    }

    private record DurableFixture(com.tiny.platform.identityaccess.application.port.DelegationAuthority authority,
            com.tiny.platform.identityaccess.application.port.DelegationAuthority.Binding binding,
            com.tiny.platform.core.oauth.security.TokenSecurityStateService tokens) {}
    private DurableFixture durableDelegationFixture()throws Exception {
        transactions.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        jdbc.execute("DROP TABLE pbac_grant_condition");
        jdbc.execute("ALTER TABLE permission ADD tenant_id BIGINT");
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='role_permission' AND column_name='tenant_id'",Integer.class)==0)jdbc.execute("ALTER TABLE role_permission ADD tenant_id BIGINT");
        jdbc.execute("CREATE TABLE tenant(id BIGINT PRIMARY KEY,enabled BOOLEAN,lifecycle_status VARCHAR(16),expires_at DATETIME)");
        jdbc.execute("CREATE TABLE tenant_user(id BIGINT PRIMARY KEY,user_id BIGINT,tenant_id BIGINT,status VARCHAR(16),joined_at DATETIME,left_at DATETIME,INDEX idx_tenant_user_tenant_status(tenant_id,status),revision BIGINT NOT NULL DEFAULT 0)");
        for(String file:List.of("386-pbac-durable-delegation-source-proof.yaml","183-user-token-security-state.yaml","389-pbac-workload-principal.yaml","394-pbac-schedule-consent.yaml","519-workload-independent-source.yaml","520-workload-source-governance.yaml")){
            var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/"+file);migration.afterPropertiesSet();
        }
        jdbc.update("INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) SELECT id,'{\"kind\":\"constant\",\"value\":true}',0 FROM role_permission");
        var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"requestedBy")),new PolicyModel.Text("8"),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetUserId")),new PolicyModel.Text("10"),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"status")),new PolicyModel.Text("PENDING"),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleEnabled")),new PolicyModel.Flag(true),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new PolicyModel.Text("2"),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assignmentAction")),new PolicyModel.Text("GRANT"),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetEnabled")),new PolicyModel.Flag(true));
        String inputHash=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest("8:10:2:GRANT".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        var resolver=new com.tiny.platform.core.oauth.security.DelegationResourceResolver(){
            public Set<String> actions(){return Set.of(ACTION);}
            public Resource resolve(com.tiny.platform.identityaccess.application.port.DelegationAuthority.Binding binding,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage stage){
                var rows=jdbc.queryForList("SELECT requested_by,target_user_id,role_id,action_type FROM platform_role_assignment_request WHERE id=? FOR SHARE",Long.valueOf(binding.resourceId()));
                if(rows.size()!=1)throw new org.springframework.security.access.AccessDeniedException("Missing actual fixture request");
                var row=rows.getFirst();String canonical=row.get("requested_by")+":"+row.get("target_user_id")+":"+row.get("role_id")+":"+row.get("action_type");
                try{return new Resource("role-approval.approve",binding.resourceId(),"0",java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(java.nio.charset.StandardCharsets.UTF_8))),facts);}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
            }
        };
        String secret="owned-durable-workload-fixture-secret-32-bytes";
        String digest=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        jdbc.update("INSERT INTO pbac_workload_principal(principal_id,credential_digest,enabled,revision,expires_at) VALUES('scheduling-worker',?,TRUE,0,'2099-01-01')",digest);
        var tokenState=new com.tiny.platform.core.oauth.security.TokenSecurityStateService(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(source));
        var current=new com.tiny.platform.core.oauth.security.pbac.JdbcDelegationCurrentAuthority(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(source,ZoneOffset.UTC),tokenState,policies,registry,List.of(resolver),new com.tiny.platform.core.oauth.security.pbac.WorkloadCredentialAuthenticator(Map.of("scheduling-worker",secret)),new tools.jackson.databind.ObjectMapper(),clock,ZoneOffset.UTC,decisions::addAll);
        var binding=new com.tiny.platform.identityaccess.application.port.DelegationAuthority.Binding(7,"PLATFORM",null,ACTION,("role-assignment-request"),"9","0",inputHash);
        var principal=new SecurityUser(7L,null,"reviewer","",List.of(),true,true,true,true);
        var factors=List.of(org.springframework.security.core.authority.FactorGrantedAuthority.withAuthority("FACTOR_PASSWORD").issuedAt(clock.instant()).build(),org.springframework.security.core.authority.FactorGrantedAuthority.withAuthority("FACTOR_TOTP").issuedAt(clock.instant()).build());
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal,null,factors));
        fixtureLoginCredential();
        verifiedTotpAt(clock.instant());
        return new DurableFixture(new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcDelegationAuthority(source,current,clock,ZoneOffset.UTC),binding,tokenState);
    }
    private String grantOwnedWorkload() {
        String digest=jdbc.queryForObject("SELECT credential_digest FROM pbac_workload_principal WHERE principal_id='scheduling-worker'",String.class);
        return WorkloadSourceFixture.install(jdbc,"scheduling-worker",digest,Map.of(ACTION,"role-assignment-request"),clock.instant().minusSeconds(60),clock.instant().plusSeconds(3600));
    }
    @Test void durableExecutionRequiresRegisteredWorkloadPermissionAndOriginalUserTogether()throws Exception {
        var fixture=durableDelegationFixture();var bindings=List.of(fixture.binding());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->transactions.execute(tx->fixture.authority().capture(bindings,UUID.randomUUID(),"scheduling-worker")));
        String original=grantOwnedWorkload();
        var delegation=transactions.execute(tx->fixture.authority().capture(bindings,UUID.randomUUID(),"scheduling-worker"));
        assertNotNull(transactions.execute(tx->fixture.authority().revalidate(delegation.id(),bindings,"scheduling-worker",com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.START)));
        WorkloadSourceFixture.revoke(jdbc,original,clock.instant());grantOwnedWorkload();
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->transactions.execute(tx->fixture.authority().revalidate(delegation.id(),bindings,"scheduling-worker",com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.START)));
        var replacement=transactions.execute(tx->fixture.authority().capture(bindings,UUID.randomUUID(),"scheduling-worker"));
        writer.update("UPDATE role_assignment SET status='REVOKED' WHERE id=1");
        assertThrows(RuntimeException.class,()->transactions.execute(tx->fixture.authority().revalidate(replacement.id(),bindings,"scheduling-worker",com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.FINAL_COMMIT)));
    }
    @Test void durableExecutionRejectsTokenRevocationAndSameAssignmentRegrant()throws Exception {
        var fixture=durableDelegationFixture();grantOwnedWorkload();var bindings=List.of(fixture.binding());
        var delegation=transactions.execute(tx->fixture.authority().capture(bindings,UUID.randomUUID(),"scheduling-worker"));
        writer.update("DELETE FROM role_assignment WHERE id=1");
        writer.update("INSERT INTO role_assignment(id,principal_type,principal_id,role_id,scope_type,status,start_time,end_time,granted_at,updated_at) VALUES(1,'USER',7,1,'PLATFORM','ACTIVE','2000-01-01','2099-01-01','2000-01-01','2000-01-01')");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->transactions.execute(tx->fixture.authority().revalidate(delegation.id(),bindings,"scheduling-worker",com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.START)));
        var replacement=transactions.execute(tx->fixture.authority().capture(bindings,UUID.randomUUID(),"scheduling-worker"));
        fixture.tokens().revokeAllUserTokens(7L,"owned-fixture-revocation",7L);
        assertThrows(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected.class,()->transactions.execute(tx->fixture.authority().revalidate(replacement.id(),bindings,"scheduling-worker",com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.FINAL_COMMIT)));
    }
    @Test void durableExecutionRejectsChangedObjectAndChangedWorkloadCredential()throws Exception {
        var fixture=durableDelegationFixture();grantOwnedWorkload();var bindings=List.of(fixture.binding());
        var delegation=transactions.execute(tx->fixture.authority().capture(bindings,UUID.randomUUID(),"scheduling-worker"));
        writer.update("UPDATE platform_role_assignment_request SET target_user_id=8 WHERE id=9");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->transactions.execute(tx->fixture.authority().revalidate(delegation.id(),bindings,"scheduling-worker",com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.START)));
        writer.update("UPDATE platform_role_assignment_request SET target_user_id=10 WHERE id=9");
        String original=jdbc.queryForObject("SELECT current_source_id FROM pbac_workload_source_head WHERE principal_id='scheduling-worker'",String.class);
        WorkloadSourceFixture.revoke(writer,original,clock.instant());
        WorkloadSourceFixture.install(writer,"scheduling-worker","0".repeat(64),Map.of(ACTION,"role-assignment-request"),clock.instant().minusSeconds(60),clock.instant().plusSeconds(3600));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->transactions.execute(tx->fixture.authority().revalidate(delegation.id(),bindings,"scheduling-worker",com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.FINAL_COMMIT)));
    }

    private com.tiny.platform.infrastructure.auth.role.pbac.JdbcGrantConditionCommands nativeConditionCommands(java.util.function.Consumer<com.tiny.platform.infrastructure.auth.role.pbac.JdbcGrantConditionCommands.Mutation> mutations)throws Exception {
        enablePermissionChanges();durableDelegationFixture();
        jdbc.execute("ALTER TABLE permission MODIFY id BIGINT NOT NULL AUTO_INCREMENT, DROP COLUMN normalized_tenant_id, ADD normalized_tenant_id BIGINT GENERATED ALWAYS AS (IFNULL(tenant_id,0)) STORED, MODIFY permission_name VARCHAR(128) NULL, ADD module_code VARCHAR(128), ADD action_code VARCHAR(128), ADD permission_type VARCHAR(32), ADD description VARCHAR(512), ADD built_in_flag BOOLEAN, ADD created_at DATETIME, ADD updated_at DATETIME");
        jdbc.execute("CREATE TABLE api_endpoint(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT,resource_level VARCHAR(16),name VARCHAR(128),title VARCHAR(128),uri VARCHAR(512),method VARCHAR(16),permission VARCHAR(128),required_permission_id BIGINT,enabled BOOLEAN,created_at DATETIME,updated_at DATETIME)");
        jdbc.execute("CREATE TABLE api_endpoint_permission_requirement(tenant_id BIGINT,api_endpoint_id BIGINT,requirement_group INT,sort_order INT,permission_id BIGINT,negated BOOLEAN,created_at DATETIME,updated_at DATETIME)");
        var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/391-pbac-native-grant-condition-commands.yaml");migration.afterPropertiesSet();
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        for(String action:List.of(((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("role.grant-condition.read")).action()),((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("role.grant-condition.write")).action()))){
            Long permission=jdbc.queryForObject("SELECT id FROM permission WHERE permission_code=? AND tenant_id IS NULL",Long.class,action);
            jdbc.update("INSERT INTO role_permission(role_id,permission_id) VALUES(1,?)",permission);
            rules.add(new PolicyModel.Policy("condition-fixture-"+action,scope,action,"permission-grant-condition",PolicyModel.Effect.ALLOW,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new PolicyModel.Text("2")),Set.of()));
        }
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"owned-condition-fixture");
        return new com.tiny.platform.infrastructure.auth.role.pbac.JdbcGrantConditionCommands(source,manager,policies,registry,permissionChanges(record->{}),clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),decisions::add,mutations);
    }
    private static final String NATIVE_FALSE="{\"kind\":\"constant\",\"value\":false}";
    private com.tiny.platform.workforce.application.pbac.JdbcOrganizationQueries organizationSelfQueries()throws Exception {
        nativeAffiliationFixture();
        jdbc.update("UPDATE organization_unit SET created_by=7 WHERE id=1202");
        jdbc.update("UPDATE organization_unit SET created_by=8 WHERE id=1203");
        jdbc.update("UPDATE organization_unit SET created_by=7 WHERE id=1204");
        jdbc.update("INSERT INTO organization_unit(id,tenant_id,unit_type,code,name,sort_order,status,created_by) VALUES(1205,21,'ORG','NO_OWNER','Unknown owner',0,'ACTIVE',NULL)");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        var self=new PolicyModel.Same((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("creatorId"))),(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")));
        var codec=new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec();
        for(String verb:List.of("list","read")){
            String action=((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((verb))){case "list" -> Set.of("workforce.organization.list"); case "read" -> Set.of("workforce.organization.read"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());
            jdbc.update("INSERT INTO permission(permission_code,permission_name,module_code,action_code,enabled,built_in_flag,tenant_id,created_at) VALUES(?,?,'workforce',?,TRUE,FALSE,21,'2000-01-01')",action,action,verb);
            Long permission=jdbc.queryForObject("SELECT id FROM permission WHERE tenant_id=21 AND permission_code=?",Long.class,action);
            jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(70009,?,21)",permission);
            jdbc.update("UPDATE pbac_grant_condition c JOIN role_permission rp ON rp.id=c.role_permission_id SET c.condition_document=?,c.revision=c.revision+1 WHERE rp.role_id=70009 AND rp.permission_id=?",new String(codec.encodeCondition(self),java.nio.charset.StandardCharsets.UTF_8),permission);
            rules.add(new PolicyModel.Policy("native-org-self-"+verb,new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),action,"organization-unit",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        }
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"owned-native-organization-self");
        return new com.tiny.platform.workforce.application.pbac.JdbcOrganizationQueries(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,manager,policies,registry,clock,ZoneOffset.UTC,decisions::addAll);
    }
    @Test void nativeOrganizationSelfCreatorIsStableAcrossRenameAndNullNeverMatches()throws Exception {
        var service=organizationSelfQueries();
        assertEquals(List.of("1202"),service.list().stream().map(com.tiny.platform.workforce.application.pbac.OrganizationQueries.View::id).toList());
        assertEquals("1202",service.read(1202).id());
        for(long id:List.of(1203L,1204L,1205L))assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.read(id));
        jdbc.update("UPDATE user SET username='renamed_original_owner' WHERE id=7");
        assertEquals(List.of("1202"),service.tree().stream().map(com.tiny.platform.workforce.application.pbac.OrganizationQueries.View::id).toList());
        assertEquals(7L,jdbc.queryForObject("SELECT created_by FROM organization_unit WHERE id=1202",Long.class));
    }
    @Test void nativeOrganizationSelfReadSourceRevokesIndependentlyFromList()throws Exception {
        var service=organizationSelfQueries();assertEquals("1202",service.read(1202).id());
        jdbc.update("DELETE rp FROM role_permission rp JOIN permission p ON p.id=rp.permission_id WHERE rp.role_id=70009 AND p.permission_code='workforce:organization:read'");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.read(1202));
        assertEquals(List.of("1202"),service.list().stream().map(com.tiny.platform.workforce.application.pbac.OrganizationQueries.View::id).toList());
        jdbc.update("UPDATE role_assignment SET status='REVOKED' WHERE id=70009");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,service::list);
    }
    private void nativeOrganizationFixture()throws Exception {
        nativeAffiliationFixture();
        var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/401-pbac-organization-definition-commands.yaml");migration.afterPropertiesSet();
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        for(String verb:List.of("read","create","update","delete")){
            String action=((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((verb))){case "read" -> Set.of("workforce.organization.command.read"); case "delete" -> Set.of("workforce.organization.command.delete"); case "update" -> Set.of("workforce.organization.command.update"); case "create" -> Set.of("workforce.organization.command.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());
            Long permission=jdbc.queryForObject("SELECT id FROM permission WHERE tenant_id=21 AND permission_code=?",Long.class,action);
            jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(70009,?,21)",permission);
            rules.add(new PolicyModel.Policy("native-org-command-"+verb,new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),action,"organization-unit",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        }
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"owned-native-organization");
    }
    private com.tiny.platform.workforce.application.pbac.JdbcOrganizationCommands organizationCommands(java.util.function.Consumer<com.tiny.platform.workforce.application.pbac.JdbcOrganizationCommands.Mutation> mutations){
        return new com.tiny.platform.workforce.application.pbac.JdbcOrganizationCommands(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,manager,policies,registry,clock,ZoneOffset.UTC,decisions::addAll,mutations);
    }
    private static com.tiny.platform.workforce.application.pbac.OrganizationCommands.Definition organizationDefinition(String code,String name,String parent){
        return new com.tiny.platform.workforce.application.pbac.OrganizationCommands.Definition("ORG",code,name,parent,0,"ACTIVE");
    }
    private static com.tiny.platform.workforce.application.pbac.OrganizationCommands.Command organizationCommand(String revision,String code,String name,String parent){
        return new com.tiny.platform.workforce.application.pbac.OrganizationCommands.Command(UUID.randomUUID(),revision,organizationDefinition(code,name,parent));
    }
    private void removeOrganizationGrant(String verb){jdbc.update("DELETE rp FROM role_permission rp JOIN permission p ON p.id=rp.permission_id WHERE rp.role_id=70009 AND p.permission_code=?",((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((verb))){case "read" -> Set.of("workforce.organization.command.read"); case "delete" -> Set.of("workforce.organization.command.delete"); case "update" -> Set.of("workforce.organization.command.update"); case "create" -> Set.of("workforce.organization.command.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()));}
    @Test void nativeOrganizationCompleteDefinitionUuidCasAndCurrentRevocation()throws Exception {
        nativeOrganizationFixture();var mutations=new ArrayList<com.tiny.platform.workforce.application.pbac.JdbcOrganizationCommands.Mutation>();var service=organizationCommands(mutations::add);
        var create=organizationCommand("ABSENT","NEW_ORG","New organization",null);var first=service.create(create);long id=Long.parseLong(first.id());
        assertEquals("1",first.revision());assertEquals(first,service.create(create));assertEquals(1,mutations.size());
        var update=organizationCommand("1","NEW_ORG","Updated organization",null);var after=service.update(id,update);assertEquals("2",after.revision());assertEquals(after,service.update(id,update));assertEquals(2,mutations.size());
        assertThrows(IllegalStateException.class,()->service.update(id,organizationCommand("1","NEW_ORG","Stale",null)));
        assertThrows(IllegalStateException.class,()->service.create(new com.tiny.platform.workforce.application.pbac.OrganizationCommands.Command(create.commandId(),"ABSENT",organizationDefinition("OTHER","Other",null))));
        removeOrganizationGrant("update");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.update(id,update));
        assertEquals("Updated organization",service.read(id).definition().name());assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM organization_definition_receipt",Integer.class));
    }
    @Test void nativeOrganizationReadIsIndependentAndParentNeedsReadNotParentWrite()throws Exception {
        nativeOrganizationFixture();var service=organizationCommands(mutation->{});
        var limited=new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("code"))),new PolicyModel.Text("CHILD"));
        jdbc.update("UPDATE pbac_grant_condition c JOIN role_permission rp ON rp.id=c.role_permission_id JOIN permission p ON p.id=rp.permission_id SET c.condition_document=?,c.revision=c.revision+1 WHERE rp.role_id=70009 AND p.permission_code='workforce:organization:create'",new String(new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec().encodeCondition(limited),java.nio.charset.StandardCharsets.UTF_8));
        var child=service.create(organizationCommand("ABSENT","CHILD","Child","1202"));assertEquals("1202",child.definition().parentId());
        removeOrganizationGrant("read");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.read(Long.parseLong(child.id())));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.create(organizationCommand("ABSENT","CHILD","Second child","1203")));
        jdbc.update("UPDATE pbac_grant_condition c JOIN role_permission rp ON rp.id=c.role_permission_id JOIN permission p ON p.id=rp.permission_id SET c.condition_document='{\"kind\":\"constant\",\"value\":true}',c.revision=c.revision+1 WHERE rp.role_id=70009 AND p.permission_code='workforce:organization:create'");
        assertEquals("1",service.create(organizationCommand("ABSENT","ROOT_CHILD","Independent root",null)).revision());
    }
    @Test void nativeOrganizationParentCyclesAndForeignTenantRejectWithoutReceipt()throws Exception {
        nativeOrganizationFixture();var service=organizationCommands(mutation->{});
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.read(1204));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.create(organizationCommand("ABSENT","FOREIGN","Foreign","1204")));
        var child=service.create(organizationCommand("ABSENT","CHILD","Child","1202"));
        assertThrows(IllegalArgumentException.class,()->service.update(1202,organizationCommand("1","UNIT_1202","Cycle",child.id())));
        assertThrows(IllegalArgumentException.class,()->service.update(1202,organizationCommand("1","UNIT_1202","Self cycle","1202")));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM organization_definition_receipt",Integer.class));
        assertNull(service.read(1202).definition().parentId());
    }
    @Test void nativeOrganizationCurrentAndHistoricalAffiliationBlockDeletion()throws Exception {
        nativeOrganizationFixture();var service=organizationCommands(mutation->{});
        var relation=affiliations(mutation->{}).write(8,1202,affiliationCommand("ABSENT",false,"ACTIVE"));
        assertThrows(IllegalStateException.class,()->service.delete(1202,new com.tiny.platform.workforce.application.pbac.OrganizationCommands.Delete(UUID.randomUUID(),"1")));
        affiliations(mutation->{}).write(8,1202,affiliationCommand(relation.revision(),false,"INACTIVE"));
        assertThrows(IllegalStateException.class,()->service.delete(1202,new com.tiny.platform.workforce.application.pbac.OrganizationCommands.Delete(UUID.randomUUID(),"1")));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM organization_affiliation WHERE unit_id=1202",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM organization_definition_receipt",Integer.class));
    }
    @Test void nativeOrganizationMutationAuditExpiryAndMissingTotpRollbackEverything()throws Exception {
        nativeOrganizationFixture();
        assertThrows(IllegalStateException.class,()->organizationCommands(mutation->{throw new IllegalStateException("audit unavailable");}).create(organizationCommand("ABSENT","AUDIT_FAIL","Audit",null)));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM organization_unit WHERE code='AUDIT_FAIL'",Integer.class));
        affiliationLogin(false);assertThrows(org.springframework.security.access.AccessDeniedException.class,()->organizationCommands(mutation->{}).create(organizationCommand("ABSENT","NO_MFA","No MFA",null)));
        affiliationLogin(true);assertThrows(RuntimeException.class,()->organizationCommands(mutation->clock.advance()).create(organizationCommand("ABSENT","EXPIRED","Expired",null)));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM organization_definition_receipt",Integer.class));assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM organization_unit",Integer.class));
    }
    @Test void nativeScopeAcceptanceRejectsAmbientJpaBusinessTransaction()throws Exception {
        nativeAffiliationFixture();var acceptance=new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcActiveScopeCredentialAcceptance(source,clock,ZoneOffset.UTC);
        transactions.executeWithoutResult(status->assertThrows(IllegalStateException.class,()->acceptance.accept(new com.tiny.platform.identityaccess.application.port.ActiveScopeCredentialAcceptance.Target("PLATFORM",null,null),com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current().originalFactors())));
    }
    @Test void nativeOrganizationDeleteRetryRevalidatesCurrentGrant()throws Exception {
        nativeOrganizationFixture();var service=organizationCommands(mutation->{});var command=new com.tiny.platform.workforce.application.pbac.OrganizationCommands.Delete(UUID.randomUUID(),"1");
        service.delete(1203,command);service.delete(1203,command);assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM organization_definition_receipt",Integer.class));
        removeOrganizationGrant("delete");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.delete(1203,command));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM organization_unit WHERE id=1203",Integer.class));
    }

    private void nativeAffiliationFixture()throws Exception {
        nativeConditionCommands(mutation->{});
        jdbc.update("INSERT INTO tenant VALUES(21,TRUE,'ACTIVE',NULL),(22,TRUE,'ACTIVE',NULL)");
        jdbc.update("INSERT INTO tenant_user(id,user_id,tenant_id,status,joined_at,revision) VALUES(21,7,21,'ACTIVE','2000-01-01',0),(22,8,21,'ACTIVE','2000-01-01',0)");
        jdbc.update("INSERT INTO role(id,role_level,tenant_id,code,name,enabled,builtin,risk_level,approval_mode,created_at) VALUES(70009,'TENANT',21,'AFFILIATION_TEST','Affiliation test',TRUE,FALSE,'NORMAL','NONE','2000-01-01')");
        jdbc.update("INSERT INTO role_assignment(id,principal_type,principal_id,role_id,tenant_id,scope_type,scope_id,status,start_time,end_time,granted_at,updated_at) VALUES(70009,'USER',7,70009,21,'TENANT',21,'ACTIVE','2000-01-01','2099-01-01','2000-01-01','2000-01-01')");
        jdbc.execute("CREATE TABLE organization_unit(id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT NOT NULL,parent_id BIGINT,unit_type VARCHAR(16) NOT NULL,code VARCHAR(64) NOT NULL,name VARCHAR(128) NOT NULL,sort_order INT NOT NULL,status VARCHAR(16),created_at DATETIME,created_by BIGINT,updated_at DATETIME,UNIQUE(tenant_id,code))");
        jdbc.update("INSERT INTO organization_unit(id,tenant_id,unit_type,code,name,sort_order,status) VALUES(1202,21,'ORG','UNIT_1202','Fixture parent',0,'ACTIVE'),(1203,21,'ORG','UNIT_1203','Fixture peer',0,'ACTIVE'),(1204,22,'ORG','UNIT_1204','Foreign tenant',0,'ACTIVE')");
        var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/397-pbac-administrative-organization-affiliation.yaml");migration.afterPropertiesSet();
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        for(String verb:List.of("read","write")){
            String action=((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((verb))){case "write" -> Set.of("workforce.affiliation.write"); case "read" -> Set.of("workforce.affiliation.read"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());
            Long permission=jdbc.queryForObject("SELECT id FROM permission WHERE tenant_id=21 AND permission_code=?",Long.class,action);
            jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(70009,?,21)",permission);
            rules.add(new PolicyModel.Policy("native-affiliation-"+verb,new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),action,"organization-affiliation",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        }
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"owned-native-affiliation");
        affiliationLogin(true);
    }
    private com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot affiliationOriginalSnapshot;
    private void affiliationLogin(boolean totp){
        if(affiliationOriginalSnapshot==null){
            affiliationOriginalSnapshot=OwnedGlobalAuthenticationFixture.originalIssuer(jdbc,7L,21L,clock,
                java.util.Set.of("FACTOR_PASSWORD","FACTOR_TOTP"),clock.instant().plusSeconds(1800));
        }
        var original=affiliationOriginalSnapshot;
        var evidence=totp?original:new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot(
            original.subjectId(),original.tenantId(),original.scopeType(),original.scopeId(),original.tokenSecurityVersion(),
            original.tokenNotBefore(),original.authenticationUntil(),original.authorityUntil(),
            original.originalFactors().stream().filter(f->f.factorAuthority().equals("FACTOR_PASSWORD")).toList(),original.kind());
        com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();
        com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.bind(evidence);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
            new SecurityUser(7L,21L,"pbac_7","",List.of(),true,true,true,true),null,
            com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),evidence.originalFactors())));
        TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveScopeId(21L);TenantContext.setActiveTenantId(21L);
    }
    private com.tiny.platform.workforce.application.pbac.JdbcOrganizationAffiliations affiliations(java.util.function.Consumer<com.tiny.platform.workforce.application.pbac.JdbcOrganizationAffiliations.Mutation> mutations){
        return new com.tiny.platform.workforce.application.pbac.JdbcOrganizationAffiliations(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,manager,policies,registry,clock,ZoneOffset.UTC,decisions::addAll,mutations);
    }
    private static com.tiny.platform.workforce.application.pbac.OrganizationAffiliations.Command affiliationCommand(String revision,boolean primary,String status){return new com.tiny.platform.workforce.application.pbac.OrganizationAffiliations.Command(UUID.randomUUID(),revision,primary,status);}
    @Test void nativeAffiliationFixedOriginalAuthenticationRejectsGlobalTokenReset()throws Exception {
        nativeAffiliationFixture();var original=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();
        var tokens=new com.tiny.platform.core.oauth.security.TokenSecurityStateService(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(source));
        tokens.revokeAllUserTokens(7L,"owned-fixture-global-reset",7L);affiliationLogin(true);
        assertSame(original,com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current());
        assertThrows(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected.class,
                ()->affiliations(mutation->{}).write(8,1202,affiliationCommand("ABSENT",true,"ACTIVE")));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM organization_affiliation",Integer.class));
    }
    @Test void nativeAffiliationFixedOriginalAuthenticationRejectsScopedTokenReset()throws Exception {
        nativeAffiliationFixture();var service=affiliations(mutation->{});service.write(8,1202,affiliationCommand("ABSENT",true,"ACTIVE"));
        var original=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();
        var tokens=new com.tiny.platform.core.oauth.security.TokenSecurityStateService(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(source));
        tokens.revokeScopedTokens(7L,21L,"TENANT",21L,"owned-fixture-scoped-reset",7L);affiliationLogin(true);
        assertSame(original,com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current());
        assertThrows(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected.class,()->service.byUser(8));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM organization_affiliation",Integer.class));
    }
    @Test void nativeAffiliationCannotUseMissingCredentialSnapshot()throws Exception {
        nativeAffiliationFixture();com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();
        assertThrows(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected.class,
                ()->affiliations(mutation->{}).write(8,1202,affiliationCommand("ABSENT",true,"ACTIVE")));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM organization_affiliation",Integer.class));
    }
    @Test void nativeAffiliationCasReceiptPrimaryAndSourceRevocation()throws Exception {
        nativeAffiliationFixture();var service=affiliations(mutation->{});var create=affiliationCommand("ABSENT",true,"ACTIVE");
        var first=service.write(8,1202,create);assertEquals("1",first.revision());assertEquals(first,service.write(8,1202,create));
        assertThrows(IllegalStateException.class,()->service.write(8,1203,affiliationCommand("ABSENT",true,"ACTIVE")));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.write(8,1204,affiliationCommand("ABSENT",false,"ACTIVE")));
        assertEquals("2",service.write(8,1202,affiliationCommand("1",false,"ACTIVE")).revision());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.write(8,1202,create));
        var current=affiliationCommand("2",false,"INACTIVE");service.write(8,1202,current);
        jdbc.update("DELETE rp FROM role_permission rp JOIN permission p ON p.id=rp.permission_id WHERE rp.role_id=70009 AND p.permission_code='workforce:affiliation:write'");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.write(8,1202,current));
        assertEquals("3",jdbc.queryForObject("SELECT CAST(revision AS CHAR) FROM organization_affiliation",String.class));
    }
    @Test void nativeAffiliationReadUsesNativeConditionAndWriteDoesNotImplyRead()throws Exception {
        nativeAffiliationFixture();var service=affiliations(mutation->{});service.write(8,1202,affiliationCommand("ABSENT",false,"ACTIVE"));service.write(8,1203,affiliationCommand("ABSENT",false,"ACTIVE"));
        var condition=new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("unitId"))),new PolicyModel.Text("1202"));
        jdbc.update("UPDATE pbac_grant_condition c JOIN role_permission rp ON rp.id=c.role_permission_id JOIN permission p ON p.id=rp.permission_id SET c.condition_document=?,c.revision=c.revision+1 WHERE rp.role_id=70009 AND p.permission_code='workforce:affiliation:read'",new String(new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec().encodeCondition(condition),java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(List.of("1202"),service.byUser(8).stream().map(com.tiny.platform.workforce.application.pbac.OrganizationAffiliations.View::unitId).toList());
        jdbc.update("DELETE rp FROM role_permission rp JOIN permission p ON p.id=rp.permission_id WHERE rp.role_id=70009 AND p.permission_code='workforce:affiliation:read'");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.byUser(8));
        assertEquals("2",service.write(8,1203,affiliationCommand("1",false,"INACTIVE")).revision());
    }
    @Test void nativeAffiliationMutationAuditAndAuthorityExpiryRollBackChanges()throws Exception {
        nativeAffiliationFixture();affiliationLogin(false);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->affiliations(mutation->{}).write(8,1202,affiliationCommand("ABSENT",false,"ACTIVE")));
        affiliationLogin(true);assertThrows(IllegalStateException.class,()->affiliations(mutation->{throw new IllegalStateException("audit unavailable");}).write(8,1202,affiliationCommand("ABSENT",false,"ACTIVE")));
        assertThrows(RuntimeException.class,()->affiliations(mutation->clock.advance()).write(8,1202,affiliationCommand("ABSENT",false,"ACTIVE")));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM organization_affiliation",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM organization_affiliation_receipt",Integer.class));
    }
    @Test void nativeConditionWriteRejectsRangeExpansionAndReplayAfterRegrant()throws Exception {
        var service=nativeConditionCommands(record->{});
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.write(2,1,new com.tiny.platform.identityaccess.application.dto.role.GrantConditionCommand(UUID.randomUUID(),"ABSENT","{\"kind\":\"constant\",\"value\":true}")));
        var command=new com.tiny.platform.identityaccess.application.dto.role.GrantConditionCommand(UUID.randomUUID(),"ABSENT",NATIVE_FALSE);
        assertEquals("0",service.write(2,1,command).revision());assertEquals("0",service.write(2,1,command).revision());
        writer.update("DELETE FROM role_permission WHERE role_id=2 AND permission_id=1");
        service.write(2,1,new com.tiny.platform.identityaccess.application.dto.role.GrantConditionCommand(UUID.randomUUID(),"ABSENT",NATIVE_FALSE));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.write(2,1,command));
    }
    @Test void nativeConditionBatchRollsBackBindingsAndReceiptsIfAuthorityExpires()throws Exception {
        var count=new java.util.concurrent.atomic.AtomicInteger();var service=nativeConditionCommands(record->{if(count.incrementAndGet()==1)clock.advanceMillis(300001);});
        var command=new com.tiny.platform.identityaccess.application.dto.role.GrantConditionBatchCommand(UUID.randomUUID(),List.of(
            new com.tiny.platform.identityaccess.application.dto.role.GrantConditionBatchCommand.Addition(1L,"ABSENT",NATIVE_FALSE),
            new com.tiny.platform.identityaccess.application.dto.role.GrantConditionBatchCommand.Addition(2L,"ABSENT",NATIVE_FALSE)),List.of(25L));
        assertThrows(RuntimeException.class,()->service.writeBatch(2,command));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission WHERE role_id=2 AND permission_id IN(1,2)",Integer.class));
        assertTrue(targetPermissions().contains(25L));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_grant_condition_receipt",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_grant_condition_batch_receipt",Integer.class));
    }

    @Test void directApplicationCallExecutesRealPbacBeforeRoleWrites() {
        assertEquals("APPLIED", service.approve(9L, null).status());
        assertEquals(1, targetGrants()); assertEquals("APPLIED", status());
        assertEquals(PolicyModel.Outcome.ALLOW, decisions.getLast().decision().outcome());
    }

    @Test void oldSessionAuthorityCannotRescueCurrentRevocation() {
        writer.update("UPDATE role_assignment SET status='REVOKED' WHERE id=1");
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.approve(9L, null));
        assertEquals(0, targetGrants()); assertEquals("PENDING", status());
    }

    @Test void requesterCannotApproveTheirOwnRequest() {
        writer.update("UPDATE platform_role_assignment_request SET requested_by=7 WHERE id=9");
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.approve(9L, null));
        assertEquals(0, targetGrants()); assertEquals("PENDING", status());
    }

    @Test void missingPolicyNeverFallsBackToLegacyAuthorities() {
        writer.update("UPDATE pbac_policy_head SET epoch=0 WHERE id=1");
        assertThrows(IllegalStateException.class, () -> service.approve(9L, null));
        assertEquals(0, targetGrants()); assertEquals("PENDING", status());
    }

    @Test void staleOuterSnapshotCannotResurrectRevokedGrants() {
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> transactions.executeWithoutResult(tx -> {
            assertEquals(1, assignments.count());
            writer.update("UPDATE role_assignment SET status='REVOKED' WHERE id=1");
            service.approve(9L, null);
        }));
        assertEquals(0, targetGrants()); assertEquals("PENDING", status());
    }

    @Test void staleOuterSnapshotCannotResurrectDisabledPlatformIdentity() {
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> transactions.executeWithoutResult(tx -> {
            assertEquals("ACTIVE", jdbc.queryForObject("SELECT status FROM platform_user_profile WHERE user_id=7", String.class));
            writer.update("UPDATE platform_user_profile SET status='DISABLED' WHERE user_id=7");
            service.approve(9L, null);
        }));
        assertEquals(0, targetGrants()); assertEquals("PENDING", status());
    }

    @Test void expiryAfterBusinessWritesRollsBackBeforeCommit() {
        doAnswer(inv -> { clock.advance(); return null; }).when(audit)
            .logSuccess(anyString(), isNull(), anyLong(), anyLong(), anyString(), isNull(), anyString());
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.approve(9L, null));
        assertEquals(0, targetGrants()); assertEquals("PENDING", status());
        assertEquals("AUTHORIZATION_EXPIRED_BEFORE_COMMIT", decisions.getLast().decision().reason());
    }

    @Test void policyPublicationWaitsForOwningBusinessCommit() throws Exception {
        CountDownLatch inside = new CountDownLatch(1), release = new CountDownLatch(1);
        doAnswer(inv -> { inside.countDown(); await(release); return null; }).when(audit)
            .logSuccess(anyString(), isNull(), anyLong(), anyLong(), anyString(), isNull(), anyString());
        var denied = new PolicyRelease(2, initial.policies(), List.of(new PolicyModel.PlatformConstraint(
            "emergency-deny", ACTION, "role-assignment-request", new PolicyModel.Constant(true))));
        try (var threads = Executors.newFixedThreadPool(2)) {
            var application = threads.submit(() -> { login(); try { return service.approve(9L, null); }
                finally { SecurityContextHolder.clearContext();com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear(); TenantContext.clear(); } });
            try {
                assertTrue(inside.await(5, TimeUnit.SECONDS));
                var publication = threads.submit(() -> policies.bootstrapIsolatedValidation(1, denied, "publisher"));
                assertThrows(TimeoutException.class, () -> publication.get(200, TimeUnit.MILLISECONDS));
                release.countDown(); assertEquals("APPLIED", application.get(5, TimeUnit.SECONDS).status());
                publication.get(5, TimeUnit.SECONDS);
            } finally { release.countDown(); }
        }
        assertEquals(2, policies.readActive().epoch()); assertEquals(1, targetGrants());
        writer.update("UPDATE platform_role_assignment_request SET status='PENDING' WHERE id=9");
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.approve(9L, null));
    }

    @Test void httpDenialUsesActualServiceAndLeavesBusinessStateUntouched() throws Exception {
        writer.update("UPDATE role_assignment SET status='REVOKED' WHERE id=1");
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(
            new com.tiny.platform.application.controller.role.PlatformRoleAssignmentRequestController(service))
            .setControllerAdvice(new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
            "/platform/role-assignment-requests/9/approve"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        assertEquals(0, targetGrants()); assertEquals("PENDING", status());
    }

    @Test void malformedTargetSecurityFlagCannotBecomeAnAllowingFact() {
        // MySQL BOOLEAN is a TINYINT in migrated schemas; reject values outside its logical domain.
        writer.execute("ALTER TABLE `user` MODIFY enabled TINYINT(1) NOT NULL");
        writer.update("UPDATE `user` SET enabled=2 WHERE id=10");
        assertThrows(IllegalStateException.class, () -> service.approve(9L, null));
        assertEquals(0, targetGrants());
        assertEquals("PENDING", status());
    }

    @Test void malformedRoleFlagCannotProjectAnAllowedAction() {
        writer.execute("ALTER TABLE `role` MODIFY enabled TINYINT(1) NOT NULL");
        writer.update("UPDATE `role` SET enabled=2 WHERE id=2");
        assertThrows(IllegalStateException.class, () -> service.detail(9L));
        assertThrows(IllegalStateException.class, () -> service.approve(9L, null));
        assertEquals(0, targetGrants());
        assertEquals("PENDING", status());
    }

    @Test void rejectExecutesThroughCurrentPolicyWithoutRoleWrites() {
        assertEquals("REJECTED", service.reject(9L, null).status());
        assertEquals(0, targetGrants());
    }

    @Test void cancellationRequiresOwnerEvenWhenCallerHasCancelGrant() {
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.cancel(9L));
        assertEquals("PENDING", status());
        writer.update("UPDATE platform_role_assignment_request SET requested_by=7 WHERE id=9");
        service.cancel(9L);
        assertEquals("CANCELED", status()); assertEquals(0, targetGrants());
    }

    @Test void bearerSubjectUsesTheSameIdentityAsTheApplicationPep() {
        var token = org.springframework.security.oauth2.jwt.Jwt.withTokenValue("fixture")
            .header("alg", "RS256").subject("reviewer").claim("userId", 7L)
            .claim("tokenSecurityVersion",com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current().tokenSecurityVersion()).issuedAt(clock.instant()).build();
        SecurityContextHolder.getContext().setAuthentication(
            new org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken(token, List.of(), "reviewer"));
        assertEquals("APPLIED", service.approve(9L, null).status());
        assertEquals(1, targetGrants());
    }

    @Test void approvalPermissionDoesNotImplyDelegationGrant() {
        writer.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=4");
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.approve(9L, null));
        assertEquals(0, targetGrants()); assertEquals("PENDING", status());
        assertEquals("role-delegation.grant", decisions.getLast().invocation().executionPoint());
    }

    @Test void delegationActionAloneWithoutRolePolicyDoesNotAuthorizeAssignment() {
        policies.bootstrapIsolatedValidation(1, new PolicyRelease(2, initial.policies().stream()
            .filter(policy -> !policy.action().startsWith("platform:role:delegation:")).toList(),
            initial.platformConstraints()), "isolated-fixture");
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.approve(9L, null));
        assertEquals(0, targetGrants()); assertEquals("PENDING", status());
    }

    @Test void rolePredicatePreventsDelegationOutsideAllowedTargetRole() {
        var changed = initial.policies().stream().map(policy -> policy.action().startsWith("platform:role:delegation:")
            ? new PolicyModel.Policy(policy.id(), policy.scope(), policy.action(), policy.resourceType(), policy.effect(),
                new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")), new PolicyModel.Text("3")), policy.obligations())
            : policy).toList();
        policies.bootstrapIsolatedValidation(1, new PolicyRelease(2, changed, initial.platformConstraints()), "isolated-fixture");
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.approve(9L, null));
        assertEquals(0, targetGrants()); assertEquals("PENDING", status());
    }

    @Test void revocationNeedsIndependentDelegationAction() {
        writer.update("INSERT INTO role_assignment (id,principal_type,principal_id,role_id,scope_type,status,start_time,end_time,granted_at,updated_at) VALUES (2,'USER',10,2,'PLATFORM','ACTIVE','2000-01-01','2099-01-01','2000-01-01','2000-01-01')");
        writer.update("UPDATE platform_role_assignment_request SET action_type='REVOKE' WHERE id=9");
        writer.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=5");
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.approve(9L, null));
        assertEquals(1, targetGrants()); assertEquals("PENDING", status());
        writer.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (1,5,0)");
        assertEquals("APPLIED", service.approve(9L, null).status()); assertEquals(0, targetGrants());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"FUTURE","DISABLED"})
    void exactNonEffectiveSourceIsRevokedByIndependentApproval(String scenario) throws Exception {
        var reviewerReceipts = new SpringLiquibase();
        reviewerReceipts.setDataSource(source);
        reviewerReceipts.setChangeLog("classpath:db/changelog/436-role-reviewer-initialization.yaml");
        reviewerReceipts.afterPropertiesSet();
        installCurrentApprovalQueueSource();
        var scope = new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        for (long permission : List.of(1L,5L,7L)) {
            long binding = jdbc.queryForObject("SELECT id FROM role_permission WHERE role_id=1 AND permission_id=?",Long.class,permission);
            String action = jdbc.queryForObject("SELECT permission_code FROM permission WHERE id=?",String.class,permission);
            writer.update("INSERT INTO pbac_authorization_source_revision VALUES ('ROLE_PERMISSION',?,1),('CONDITION',?,1)",binding,binding);
            transactions.executeWithoutResult(tx ->
                com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcSourceAuthorizationStore.activate(
                    jdbc,registry,binding,scope,action,registry.requireAction(action).resourceType(),null,
                    UUID.randomUUID().toString(),1,java.time.LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC)));
        }
        var rules = new ArrayList<>(initial.policies());
        rules.add(new PolicyModel.Policy("fixture-submit-exact-revoke",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),
            "platform:role:approval:submit","role-assignment-request-proposal",PolicyModel.Effect.ALLOW,
            new PolicyModel.All(List.of(
                new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId"),new PolicyModel.Text("2")),
                new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetUserId"),new PolicyModel.Text("10")),
                new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assignmentAction"),new PolicyModel.Text("REVOKE")))),Set.of()));
        policies.bootstrapIsolatedValidation(1,new PolicyRelease(2,rules,initial.platformConstraints()),"isolated-exact-revoke");
        var start = java.time.LocalDateTime.ofInstant(clock.instant().plusSeconds(scenario.equals("FUTURE") ? 300 : -300),ZoneOffset.UTC);
        String status = scenario.equals("FUTURE") ? "ACTIVE" : "DISABLED";
        writer.update("INSERT INTO role_assignment(id,principal_type,principal_id,role_id,scope_type,status,start_time,granted_at,updated_at) VALUES(2,'USER',10,2,'PLATFORM',?,?,'2000-01-01','2000-01-01')",status,start);
        writer.update("INSERT INTO role_assignment(id,principal_type,principal_id,role_id,scope_type,status,start_time,granted_at,updated_at) VALUES(3,'USER',8,1,'PLATFORM','ACTIVE','2000-01-01','2000-01-01','2000-01-01')");
        writer.update("INSERT INTO pbac_authorization_source_revision(source_kind,source_id,generation) VALUES('ASSIGNMENT',1,1),('ASSIGNMENT',2,1),('ASSIGNMENT',3,1)");
        var principal = new SecurityUser(8L,null,"requester","",List.of(),true,true,true,true);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal,null,List.of()));
        fixtureLoginCredential();
        var exact = List.of(new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.AssignmentTarget(2L,"2","1"));
        service.precheckBatch(10L,List.of(2L),"REVOKE",null,null,null,exact);
        var pending = service.submitBatch(10L,List.of(2L),"REVOKE",null,null,null,exact).getFirst();
        assertEquals("PENDING",pending.status());
        var self = assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.approve(pending.id(),null));
        assertTrue(self.getMessage().contains("申请人不能审批自己的申请"));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE id=2",Integer.class));
        login();
        var applied = service.approve(pending.id(),null);
        assertEquals("APPLIED",applied.status());
        assertEquals(7L,applied.reviewedBy());
        assertEquals(2L,applied.targetAssignmentId());
        assertEquals(1L,applied.targetAssignmentRevision());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE id=2",Integer.class));
        writer.update("INSERT INTO role_assignment(id,principal_type,principal_id,role_id,scope_type,status,start_time,granted_at,updated_at) VALUES(4,'USER',10,2,'PLATFORM','ACTIVE','2000-01-01','2000-01-01','2000-01-01')");
        var replacement=jdbc.queryForMap("SELECT * FROM role_assignment WHERE id=4");
        assertEquals("APPLIED",service.approve(pending.id(),null).status());
        assertEquals(replacement,jdbc.queryForMap("SELECT * FROM role_assignment WHERE id=4"));
    }

    @Test void delegationExpiryRollsBackEvenWhileApprovalGrantRemainsValid() {
        writer.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=4");
        writer.update("INSERT INTO role (id,role_level,code,name,enabled,builtin,risk_level,approval_mode,created_at) VALUES (3,'PLATFORM','DELEGATOR','Delegator',TRUE,FALSE,'NORMAL','NONE',CURRENT_TIMESTAMP)");
        writer.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (3,4,0)");
        writer.update("INSERT INTO role_assignment (id,principal_type,principal_id,role_id,scope_type,status,start_time,end_time,granted_at,updated_at) VALUES (3,'USER',7,3,'PLATFORM','ACTIVE','2000-01-01','2026-09-30 00:00:00.250000','2000-01-01','2000-01-01')");
        doAnswer(inv -> { clock.advanceMillis(500); return null; }).when(audit)
            .logSuccess(anyString(), isNull(), anyLong(), anyLong(), anyString(), isNull(), anyString());
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.approve(9L, null));
        assertEquals(0, targetGrants()); assertEquals("PENDING", status());
        assertEquals("role-delegation.grant", decisions.getLast().invocation().executionPoint());
        assertEquals("AUTHORIZATION_EXPIRED_BEFORE_COMMIT", decisions.getLast().decision().reason());
    }

    @Test void durableDecisionAuditRetainsRoleBoundaryAndSubject() {
        service.approve(9L, null);
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE event_type='PBAC_DECISION' AND actor_user_id=7 AND result='ALLOW'", Integer.class));
        var detail = jdbc.queryForObject("SELECT event_detail FROM authorization_audit_log WHERE resource_permission='platform:role:delegation:grant'", String.class);
        var node = new tools.jackson.databind.ObjectMapper().readTree(detail);
        assertEquals("2", node.get("resourceId").asText());
        assertEquals(1, node.get("policyEpoch").asLong());
        assertEquals("fixture-role-2-grant", node.get("policyIds").get(0).asText());
        assertTrue(node.get("grantIds").get(0).asText().contains("permission:4"));
    }

    @Test void durableAuditCompletesWhenEveryPrimaryConnectionIsHeldAndSurvivesRollback() throws Exception {
        var original = (DriverManagerDataSource) source;
        var config = new com.zaxxer.hikari.HikariConfig();
        config.setJdbcUrl(original.getUrl());
        config.setUsername(original.getUsername());
        config.setPassword(original.getPassword());
        config.setMaximumPoolSize(2); config.setMinimumIdle(0); config.setConnectionTimeout(500);
        try (var primary = new com.zaxxer.hikari.HikariDataSource(config);
             var durable = new com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditWriterConfiguration()
                 .durableAuthorizationAuditWriter(primary, 1);
             var threads = Executors.newFixedThreadPool(2)) {
            var auditService = new AuthorizationAuditService(
                mock(com.tiny.platform.infrastructure.auth.audit.repository.AuthorizationAuditLogRepository.class),
                new tools.jackson.databind.ObjectMapper(), durable);
            var transaction = new TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(primary));
            var held = new CountDownLatch(2);
            var jobs = new ArrayList<java.util.concurrent.Future<?>>();
            for (int i = 0; i < 2; i++) {
                final String result = i == 0 ? "ALLOW" : "DENY";
                jobs.add(threads.submit(() -> transaction.executeWithoutResult(status -> {
                    new JdbcTemplate(primary).queryForObject("SELECT 1", Integer.class);
                    held.countDown(); await(held);
                    // Both primary connections remain held until after durable audit returns.
                    auditService.log("PBAC_DECISION", null, null, null, "PLATFORM", null,
                        "pool-boundary", "fixture:read", "{}", result, "pool-boundary");
                    status.setRollbackOnly();
                })));
            }
            for (var job : jobs) job.get(15, java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE module='pool-boundary'", Integer.class));
            assertEquals(0, primary.getHikariPoolMXBean().getActiveConnections());
            writer.execute("ALTER TABLE authorization_audit_log ADD CONSTRAINT pool_reject CHECK (module <> 'pool-failure')");
            assertThrows(org.springframework.dao.DataAccessException.class, () -> transaction.executeWithoutResult(status ->
                auditService.log("PBAC_DECISION", null, null, null, "PLATFORM", null,
                    "pool-failure", "fixture:read", "{}", "ALLOW", "must fail closed")));
            assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log", Integer.class));
        }
    }

    @Test void deniedDecisionAuditSurvivesOwningBusinessRollback() {
        writer.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=4");
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.approve(9L, null));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE event_type='PBAC_DECISION'", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE resource_permission='platform:role:delegation:grant' AND result<>'ALLOW'", Integer.class));
        assertEquals(0, targetGrants()); assertEquals("PENDING", status());
    }

    @Test void durableAuditFailureBlocksAllBusinessWrites() {
        writer.execute("ALTER TABLE authorization_audit_log ADD CONSTRAINT fixture_reject_pbac CHECK (event_type <> 'PBAC_DECISION')");
        assertThrows(RuntimeException.class, () -> service.approve(9L, null));
        assertEquals(0, targetGrants()); assertEquals("PENDING", status());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log", Integer.class));
    }

    @Test void mutationAuditCapturesCommittedBeforeAfterAndReplaySeparately() {
        service.approve(9L, null);
        var detail = jdbc.queryForObject("SELECT event_detail FROM authorization_audit_log WHERE event_type='PBAC_MUTATION' AND result='SUCCESS'", String.class);
        var node = new tools.jackson.databind.ObjectMapper().readTree(detail);
        assertEquals(1, node.get("policyEpoch").asLong());
        assertEquals("PENDING", node.get("before").get("requests").get(0).get("status").asText());
        assertEquals("APPLIED", node.get("after").get("requests").get(0).get("status").asText());
        assertEquals(0, node.get("before").get("assignments").size());
        assertEquals(1, node.get("after").get("assignments").size());
        assertEquals(7L, jdbc.queryForObject("SELECT actor_user_id FROM authorization_audit_log WHERE event_type='PBAC_MUTATION'", Long.class));
        service.approve(9L, null);
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE event_type='PBAC_MUTATION' AND result='REPLAY'", Integer.class));
        assertEquals(1, targetGrants());
    }

    @Test void mutationAuditFailureRollsBackAlreadyFlushedAssignmentAndRequest() {
        writer.execute("ALTER TABLE authorization_audit_log ADD CONSTRAINT fixture_reject_mutation CHECK (event_type <> 'PBAC_MUTATION')");
        assertThrows(RuntimeException.class, () -> service.approve(9L, null));
        assertEquals(0, targetGrants()); assertEquals("PENDING", status());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE event_type='PBAC_MUTATION'", Integer.class));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE event_type='PBAC_DECISION' AND result='ALLOW'", Integer.class));
    }

    @Test void authorizationExpiryRollsBackMutationEvidenceButRetainsDecisions() {
        doAnswer(inv -> { clock.advance(); return null; }).when(audit)
            .logSuccess(anyString(), isNull(), anyLong(), anyLong(), anyString(), isNull(), anyString());
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.approve(9L, null));
        assertEquals(0, targetGrants()); assertEquals("PENDING", status());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE event_type='PBAC_MUTATION'", Integer.class));
        assertTrue(jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE event_type='PBAC_DECISION'", Integer.class) > 0);
    }

    @Test void queueQueryAndCountExcludeTenantRoleObjectsBeforePagination() {
        writer.update("INSERT INTO role (id,role_level,tenant_id,code,name,enabled,builtin,risk_level,approval_mode,created_at) VALUES (4,'TENANT',1,'TENANT_ROLE','Tenant role',TRUE,FALSE,'NORMAL','ONE_STEP',CURRENT_TIMESTAMP)");
        writer.update("INSERT INTO platform_role_assignment_request (id,target_user_id,role_id,action_type,status,requested_by,requested_at,created_at,updated_at) VALUES (10,10,4,'GRANT','PENDING',8,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        var page = service.list(null, null, org.springframework.data.domain.PageRequest.of(0, 1));
        assertEquals(1, page.getTotalElements()); assertEquals(9L, page.getContent().getFirst().id());
        assertEquals(1, service.list(10L, "PENDING", org.springframework.data.domain.PageRequest.of(0, 20)).getTotalElements());
        assertEquals(0, service.list(null, "REJECTED", org.springframework.data.domain.PageRequest.of(0, 20)).getTotalElements());
    }

    @Test void scopedQueuePoliciesFilterBeforePaginationAndCount() {
        writer.update("INSERT INTO platform_role_assignment_request (id,target_user_id,role_id,action_type,status,requested_by,requested_at,created_at,updated_at) VALUES (10,8,2,'GRANT','PENDING',7,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP), (11,10,2,'GRANT','CANCELED',7,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        var filtered = queuePolicies(new PolicyModel.Same((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")), (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"requestedBy"))));
        policies.bootstrapIsolatedValidation(1, new PolicyRelease(2, filtered, initial.platformConstraints()), "fixture-publisher");
        var first = service.list(null, null, org.springframework.data.domain.PageRequest.of(0, 1));
        var second = service.list(null, null, org.springframework.data.domain.PageRequest.of(1, 1));
        assertEquals(2, first.getTotalElements()); assertEquals(10L, first.getContent().getFirst().id());
        assertEquals(11L, second.getContent().getFirst().id());
        assertEquals(1, service.list(10L, null, org.springframework.data.domain.PageRequest.of(0, 10)).getTotalElements());
        filtered.add(new PolicyModel.Policy("queue-deny-canceled", new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM, "platform"),
            "platform:role:approval:list", "role-assignment-request-queue", PolicyModel.Effect.DENY,
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"status")), new PolicyModel.Text("CANCELED")), Set.of()));
        policies.bootstrapIsolatedValidation(2, new PolicyRelease(3, filtered, initial.platformConstraints()), "fixture-publisher");
        var restricted = service.list(null, null, org.springframework.data.domain.PageRequest.of(0, 10));
        assertEquals(1, restricted.getTotalElements()); assertEquals(10L, restricted.getContent().getFirst().id());
    }

    @Test void queueMissingObjectFactsFailClosedWithoutDroppingPolicy() {
        policies.bootstrapIsolatedValidation(1, new PolicyRelease(2, queuePolicies(new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"reviewedBy")),
            new PolicyModel.Text("7"))), initial.platformConstraints()), "fixture-publisher");
        assertEquals(0, service.list(null, null, org.springframework.data.domain.PageRequest.of(0, 10)).getTotalElements());
        writer.update("UPDATE platform_role_assignment_request SET reviewed_by=7,status='APPLIED' WHERE id=9");
        assertEquals(1, service.list(null, null, org.springframework.data.domain.PageRequest.of(0, 10)).getTotalElements());
    }

    @Test void queuePredicateUsesCurrentRowsAfterOuterRepeatableReadSnapshot() {
        policies.bootstrapIsolatedValidation(1, new PolicyRelease(2, queuePolicies(new PolicyModel.Same((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),
            (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"requestedBy")))), initial.platformConstraints()), "fixture-publisher");
        transactions.executeWithoutResult(tx -> {
            var cached = requestRows.findById(9L).orElseThrow();
            assertEquals(8L, cached.getRequestedBy());
            writer.update("UPDATE platform_role_assignment_request SET requested_by=7 WHERE id=9");
            var page = service.list(null, null, org.springframework.data.domain.PageRequest.of(0, 10));
            assertEquals(1, page.getTotalElements()); assertEquals(7L, page.getContent().getFirst().requestedBy());
            assertEquals(8L, cached.getRequestedBy());
        });
    }

    private ArrayList<PolicyModel.Policy> queuePolicies(PolicyModel.Condition condition) {
        var policies = new ArrayList<>(initial.policies().stream().filter(p -> !p.action().equals("platform:role:approval:list")).toList());
        policies.add(new PolicyModel.Policy("queue-filter", new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM, "platform"),
            "platform:role:approval:list", "role-assignment-request-queue", PolicyModel.Effect.ALLOW, condition, Set.of()));
        return policies;
    }

    @Test void rowActionProjectionRequiresObjectPolicyAndIndependentDelegation() {
        var page = org.springframework.data.domain.PageRequest.of(0, 20);
        assertEquals(Set.of("approve", "reject"), service.list(null, null, page).getContent().getFirst().allowedActions());
        writer.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=4");
        assertEquals(Set.of("reject"), service.list(null, null, page).getContent().getFirst().allowedActions());
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.approve(9L, null));
        assertEquals(0, targetGrants());
    }

    @Test void rowActionProjectionUsesCurrentOwnershipAndTerminalState() {
        writer.update("UPDATE platform_role_assignment_request SET requested_by=7 WHERE id=9");
        var page = org.springframework.data.domain.PageRequest.of(0, 20);
        assertEquals(Set.of("cancel"), service.list(null, null, page).getContent().getFirst().allowedActions());
        service.cancel(9L);
        assertEquals(Set.of(), service.list(null, null, page).getContent().getFirst().allowedActions());
    }

    @Test void rowActionProjectionDoesNotAllowGrantToMissingPlatformIdentity() {
        writer.update("DELETE FROM platform_user_profile WHERE user_id=10");
        assertEquals(Set.of("reject"), service.list(null, null, org.springframework.data.domain.PageRequest.of(0, 20))
            .getContent().getFirst().allowedActions());
    }

    @Test void rowActionProjectionReevaluatesPublishedDenyWithUnchangedGrant() {
        var changed = new ArrayList<>(initial.policies());
        changed.add(new PolicyModel.Policy("deny-preview-approval", new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM, "platform"),
            ACTION, "role-assignment-request", PolicyModel.Effect.DENY, new PolicyModel.Constant(true), Set.of()));
        policies.bootstrapIsolatedValidation(1, new PolicyRelease(2, changed, initial.platformConstraints()), "fixture-publisher");
        assertEquals(Set.of("reject"), service.list(null, null, org.springframework.data.domain.PageRequest.of(0, 20))
            .getContent().getFirst().allowedActions());
    }

    @Test void detailUsesTheSameObjectFilterAsListAndHidesNonvisibleIdentity() {
        var visible = service.list(null, null, org.springframework.data.domain.PageRequest.of(0, 20)).getContent().getFirst();
        assertEquals(visible, service.detail(9L));
        assertEquals("role-approval.detail", decisions.getLast().invocation().executionPoint());
        assertEquals("9", decisions.getLast().invocation().resourceId());
        policies.bootstrapIsolatedValidation(1, new PolicyRelease(2, queuePolicies(new PolicyModel.Same((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),
            (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"requestedBy")))), initial.platformConstraints()), "fixture-publisher");
        var hidden = assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class, () -> service.detail(9L));
        var missing = assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class, () -> service.detail(999L));
        assertEquals(hidden.getMessage(), missing.getMessage());
        assertEquals(0, service.list(null, null, org.springframework.data.domain.PageRequest.of(0, 20)).getTotalElements());
    }

    @Test void detailCarrierMigrationRegistersTheExactPlatformEndpointAndIsRepeatable() throws Exception {
        jdbc.execute("ALTER TABLE permission ADD tenant_id BIGINT NULL");
        jdbc.execute("CREATE TABLE api_endpoint (id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT,resource_level VARCHAR(32),"
            + "name VARCHAR(128),title VARCHAR(128),uri VARCHAR(256),method VARCHAR(16),permission VARCHAR(128),"
            + "required_permission_id BIGINT,enabled BOOLEAN,created_at DATETIME,updated_at DATETIME)");
        jdbc.execute("CREATE TABLE api_endpoint_permission_requirement (id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT,"
            + "api_endpoint_id BIGINT,requirement_group INT,sort_order INT,permission_id BIGINT,negated BOOLEAN,created_at DATETIME,updated_at DATETIME)");
        for (int attempt = 0; attempt < 2; attempt++) {
            var migration = new SpringLiquibase();
            migration.setDataSource(jdbc.getDataSource());
            migration.setChangeLog("classpath:db/changelog/285-pbac-approval-detail-carrier.yaml");
            migration.afterPropertiesSet();
        }
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id IS NULL AND resource_level='PLATFORM' "
            + "AND uri='/platform/role-assignment-requests/{id}' AND method='GET' AND enabled=1 AND required_permission_id=6", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement r JOIN api_endpoint e ON e.id=r.api_endpoint_id "
            + "WHERE r.permission_id=6 AND r.negated=0 AND e.uri='/platform/role-assignment-requests/{id}'", Integer.class));
        int beforeGrants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);
        for(int i=0;i<2;i++) { var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/311-pbac-approval-precheck-carrier.yaml");migration.afterPropertiesSet(); }
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id IS NULL AND uri='/platform/role-assignment-requests/precheck' AND method='POST' AND required_permission_id=7",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement r JOIN api_endpoint e ON e.id=r.api_endpoint_id WHERE e.uri='/platform/role-assignment-requests/precheck' AND r.permission_id=7 AND r.negated=0",Integer.class));
        assertEquals(beforeGrants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }

    @Test void actualHttpDetailRechecksRevokedQueryGrant() throws Exception {
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(
            new com.tiny.platform.application.controller.role.PlatformRoleAssignmentRequestController(service))
            .setControllerAdvice(new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/platform/role-assignment-requests/9"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.id").value("9"));
        writer.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=6");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/platform/role-assignment-requests/9"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.detail(9L));
    }

    private void requireRecentTotpForApproval() {
        var constraints = new ArrayList<>(initial.platformConstraints());
        constraints.add(new PolicyModel.PlatformConstraint("fixture-recent-totp", ACTION, "role-assignment-request",
            new PolicyModel.Not(new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")), new PolicyModel.Text("RECENT")))));
        policies.bootstrapIsolatedValidation(1, new PolicyRelease(2, initial.policies(), constraints), "fixture-publisher");
    }

    /** Explicit initial factor issuer for owned policy fixtures; never current-request or worker minting. */
    private void verifiedTotpAt(Instant verifiedAt) {
        var current=SecurityContextHolder.getContext().getAuthentication();
        long actor=com.tiny.platform.core.oauth.security.CurrentSubjectIdentity.resolveUserId(current);
        var initial=OwnedGlobalAuthenticationFixture.originalIssuer(jdbc,actor,TenantContext.getActiveTenantId(),clock,Set.of("FACTOR_PASSWORD","FACTOR_TOTP"),clock.instant().plusSeconds(1800));
        var original=initial.originalFactors().stream().map(proof->proof.factorAuthority().equals("FACTOR_TOTP")?new com.tiny.platform.identityaccess.application.model.CredentialRealmProof(proof.subjectId(),proof.credentialId(),proof.credentialGeneration(),proof.realm(),proof.factorAuthority(),verifiedAt,proof.verificationOrigin()):proof).toList();
        var snapshot=new com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot(initial.subjectId(),initial.tenantId(),initial.scopeType(),initial.scopeId(),initial.tokenSecurityVersion(),initial.tokenNotBefore(),initial.authenticationUntil(),initial.authorityUntil(),original,initial.kind());
        com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.bind(snapshot);
        originalFixtureLogins.put(fixtureCredentialKey(),snapshot);
        var authorities=com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities.recordVerifiedFactors(current.getAuthorities(),original);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(current.getPrincipal(),null,authorities));
    }

    @Test void recentTotpPolicyUsesVerifiedTimeRatherThanFactorName() {
        requireRecentTotpForApproval();
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.approve(9L, null));
        var current = SecurityContextHolder.getContext().getAuthentication();
        var raw = new ArrayList<org.springframework.security.core.GrantedAuthority>(current.getAuthorities());
        raw.add(new SimpleGrantedAuthority("FACTOR_TOTP"));
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(current.getPrincipal(), null, raw));
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.approve(9L, null));
        assertFalse(service.detail(9L).allowedActions().contains("approve"));
        verifiedTotpAt(clock.instant().minusSeconds(1));
        assertTrue(service.detail(9L).allowedActions().contains("approve"));
        assertEquals("APPLIED", service.approve(9L, null).status());
    }

    @Test void freshTotpCannotRestoreARevokedRoleSource() {
        requireRecentTotpForApproval();
        writer.update("UPDATE role_assignment SET status='REVOKED' WHERE id=1");
        verifiedTotpAt(clock.instant());
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.approve(9L, null));
        assertEquals("PENDING", status()); assertEquals(0, targetGrants());
    }

    @Test void clockRegressionBeforeQueryCommitRejectsTheSnapshot() {
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> transactions.executeWithoutResult(tx -> {
            service.list(null, null, org.springframework.data.domain.PageRequest.of(0, 20));
            clock.advanceMillis(-1);
        }));
        assertEquals("AUTHORIZATION_CLOCK_REGRESSED", decisions.getLast().decision().reason());
    }

    @Test void clockRegressionBeforeApprovalCommitRollsBackTheMutation() {
        doAnswer(inv -> { clock.advanceMillis(-1); return null; }).when(audit)
            .logSuccess(anyString(), isNull(), anyLong(), anyLong(), anyString(), isNull(), anyString());
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.approve(9L, null));
        assertEquals("PENDING", status()); assertEquals(0, targetGrants());
        assertEquals("AUTHORIZATION_CLOCK_REGRESSED", decisions.getLast().decision().reason());
    }

    @Test void expiredAndFutureTotpProofCannotSatisfyPolicy() {
        requireRecentTotpForApproval();
        for (Instant timestamp : List.of(clock.instant().minusSeconds(300), clock.instant().plusSeconds(1))) {
            verifiedTotpAt(timestamp);
            assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.approve(9L, null));
        }
        assertEquals("PENDING", status()); assertEquals(0, targetGrants());
    }

    @Test void totpProofNaturalExpiryRollsBackBeforeOwningCommit() {
        requireRecentTotpForApproval();
        verifiedTotpAt(clock.instant().minusMillis(299800));
        doAnswer(inv -> { clock.advanceMillis(500); return null; }).when(audit)
            .logSuccess(anyString(), isNull(), anyLong(), anyLong(), anyString(), isNull(), anyString());
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.approve(9L, null));
        assertEquals("PENDING", status()); assertEquals(0, targetGrants());
        assertEquals("AUTHORIZATION_EXPIRED_BEFORE_COMMIT", decisions.getLast().decision().reason());
    }

    @Test void queryPlanConsumesTrustedTotpRecency() {
        policies.bootstrapIsolatedValidation(1, new PolicyRelease(2, queuePolicies(new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),
            new PolicyModel.Text("RECENT"))), initial.platformConstraints()), "fixture-publisher");
        var page = org.springframework.data.domain.PageRequest.of(0, 20);
        assertEquals(0, service.list(null, null, page).getTotalElements());
        verifiedTotpAt(clock.instant());
        assertEquals(1, service.list(null, null, page).getTotalElements());
        clock.advanceMillis(300000);
        assertEquals(0, service.list(null, null, page).getTotalElements());
    }

    @Test void queueAuthorizationExpiresBeforeOwningCommit() {
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> transactions.executeWithoutResult(tx -> {
            assertEquals(1, service.list(null, null, org.springframework.data.domain.PageRequest.of(0, 20)).getTotalElements());
            clock.advance();
        }));
        assertEquals("AUTHORIZATION_EXPIRED_BEFORE_COMMIT", decisions.getLast().decision().reason());
        assertEquals("role-approval.list", decisions.getLast().invocation().executionPoint());
    }

    @Test void queueReadNeedsCurrentListGrantRatherThanApprovalOrSubmitAuthority() {
        writer.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=6");
        assertThrows(PbacExecutionService.AuthorizationRejected.class,
            () -> service.list(null, null, org.springframework.data.domain.PageRequest.of(0, 20)));
        assertEquals("role-approval.list", decisions.getLast().invocation().executionPoint());
    }

    private void installCurrentApprovalQueueSource() throws Exception {
        installCurrentApprovalQueueSource(false);
    }

    private void installCurrentApprovalQueueSource(boolean installEvidenceTriggers) throws Exception {
        var migration = new SpringLiquibase() {
            @Override protected void performUpdate(liquibase.Liquibase liquibase) throws liquibase.exception.LiquibaseException {
                var contexts = new liquibase.Contexts();
                var labels = new liquibase.LabelExpression();
                liquibase.update(1, contexts, labels);
                if (installEvidenceTriggers) {
                    // Skip the inventory-bound conversion only in this synthetic database.
                    liquibase.markNextChangeSetRan(contexts, labels);
                    liquibase.update(1, contexts, labels);
                }
            }
        };
        migration.setDataSource(source);
        migration.setChangeLog("classpath:db/changelog/479-source-authorization.yaml");
        migration.afterPropertiesSet();
        jdbc.execute("CREATE TABLE pbac_authorization_source_revision (source_kind VARCHAR(32) NOT NULL,source_id BIGINT NOT NULL,generation BIGINT NOT NULL,PRIMARY KEY(source_kind,source_id)) ENGINE=InnoDB");
        long binding = jdbc.queryForObject("SELECT id FROM role_permission WHERE role_id=1 AND permission_id=6", Long.class);
        jdbc.update("INSERT INTO pbac_authorization_source_revision VALUES ('ROLE_PERMISSION',?,1),('CONDITION',?,1)", binding, binding);
        var scope = new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM, "platform");
        var action = registry.requireExecutionPoint("role-approval.list");
        transactions.executeWithoutResult(status ->
            com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcSourceAuthorizationStore.activate(
                jdbc, registry, binding, scope, action.action(), action.resourceType(), null, UUID.randomUUID().toString(),
                initial.epoch(), java.time.LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)));
    }

    @Test void sourceAuthorizationEvidenceRejectsUpdateAndDelete() throws Exception {
        installCurrentApprovalQueueSource(true);
        assertEquals("EXECUTED", jdbc.queryForObject(
            "SELECT EXECTYPE FROM DATABASECHANGELOG WHERE ID='479-source-authorization-evidence-immutable'", String.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM pbac_source_authorization_migration", Integer.class));

        String digest = "a".repeat(64);
        jdbc.update("""
            INSERT INTO pbac_source_authorization_migration
                (id,database_name,server_uuid,base_epoch,base_digest,result_epoch,result_digest,
                 retired_policy_ids_sha256,source_inventory_sha256,source_count,activated_count,native_count,
                 receipt_document,receipt_sha256,created_at)
            VALUES (1,DATABASE(),@@server_uuid,13,?,14,?,?,?,1,1,0,'{}',?,UTC_TIMESTAMP(6))
            """, digest, digest, digest, digest, digest);
        var actualReceipt = jdbc.queryForMap("SELECT * FROM pbac_source_authorization_receipt");
        var migrationReceipt = jdbc.queryForMap("SELECT * FROM pbac_source_authorization_migration WHERE id=1");
        Object receiptId = actualReceipt.get("receipt_id");

        // Remove the active reference so a foreign key cannot mask a missing DELETE trigger.
        assertEquals(1, jdbc.update("DELETE FROM pbac_source_authorization WHERE receipt_id=?", receiptId));
        assertImmutableEvidence("UPDATE pbac_source_authorization_receipt SET provenance_id='changed' WHERE receipt_id=?",
            "Source authorization receipt is immutable", receiptId);
        assertImmutableEvidence("DELETE FROM pbac_source_authorization_receipt WHERE receipt_id=?",
            "Source authorization receipt is immutable", receiptId);
        assertImmutableEvidence("UPDATE pbac_source_authorization_migration SET receipt_document='changed' WHERE id=?",
            "Source authorization migration evidence is immutable", 1);
        assertImmutableEvidence("DELETE FROM pbac_source_authorization_migration WHERE id=?",
            "Source authorization migration evidence is immutable", 1);
        assertEquals(actualReceipt, jdbc.queryForMap("SELECT * FROM pbac_source_authorization_receipt WHERE receipt_id=?", receiptId));
        assertEquals(migrationReceipt, jdbc.queryForMap("SELECT * FROM pbac_source_authorization_migration WHERE id=1"));
    }

    private void assertImmutableEvidence(String sql, String message, Object id) {
        var failure = assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update(sql, id));
        var cause = assertInstanceOf(java.sql.SQLException.class, failure.getMostSpecificCause());
        assertEquals("45000", cause.getSQLState());
        assertEquals(message, cause.getMessage());
    }

    @Test void queueReadRejectsStaleSnapshotAfterRevocationAndDisabledIdentity() throws Exception {
        installCurrentApprovalQueueSource();
        var repeatableRead = new TransactionTemplate(manager);
        repeatableRead.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> repeatableRead.executeWithoutResult(tx -> {
            assertEquals(1, assignments.count());
            writer.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=6");
            service.list(null, null, org.springframework.data.domain.PageRequest.of(0, 20));
        }));
        writer.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (1,6,0)");
        writer.update("UPDATE platform_user_profile SET status='DISABLED' WHERE user_id=7");
        assertThrows(PbacExecutionService.AuthorizationRejected.class,
            () -> service.list(null, null, org.springframework.data.domain.PageRequest.of(0, 20)));
    }

    @Test void actualHttpQueueReadReturnsForbiddenAfterRevocation() throws Exception {
        installCurrentApprovalQueueSource();
        writer.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=6");
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(
            new com.tiny.platform.application.controller.role.PlatformRoleAssignmentRequestController(service))
            .setCustomArgumentResolvers(new org.springframework.data.web.PageableHandlerMethodArgumentResolver())
            .setControllerAdvice(new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/platform/role-assignment-requests"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
    }

    @Test void actualHttpQueueRejectsRoleChangeBetweenDiscoveryAndCurrentRead() throws Exception {
        installCurrentApprovalQueueSource();
        beforeApprovalPageLock = () -> assertEquals(1,
            writer.update("UPDATE role SET name='Changed after page discovery' WHERE id=2"));
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(
            new com.tiny.platform.application.controller.role.PlatformRoleAssignmentRequestController(service))
            .setCustomArgumentResolvers(new org.springframework.data.web.PageableHandlerMethodArgumentResolver())
            .setControllerAdvice(new com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler())
            .build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/platform/role-assignment-requests"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isConflict());
        assertEquals("PENDING", status());
        assertEquals(0, targetGrants());
    }

    @Test void submissionUsesTrustedCurrentProposalAndPersistsOnlyPendingRequest() {
        writer.update("DELETE FROM platform_role_assignment_request WHERE id=9");
        var response = service.submit(new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestSubmitDto(10L,2L,"GRANT","fixture"));
        assertEquals("PENDING", response.status()); assertEquals(7L, response.requestedBy());
        assertEquals(0, targetGrants());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM platform_role_assignment_request", Integer.class));
        assertEquals("role-approval.submit", decisions.getLast().invocation().executionPoint());
    }

    @Test void identicalPendingSubmissionReturnsOriginalOnlyAfterFreshAuthorization() {
        writer.update("DELETE FROM platform_role_assignment_request WHERE id=9");
        var proposal = new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestSubmitDto(10L,2L,"GRANT","fixture");
        var original = service.submit(proposal);
        int auditsBeforeReplay = decisions.size();
        var replay = service.submit(proposal);
        assertEquals(original, replay);
        assertEquals(auditsBeforeReplay + 1, decisions.size());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM platform_role_assignment_request", Integer.class));
        assertEquals(0, targetGrants());
        writer.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=7");
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.submit(proposal));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM platform_role_assignment_request", Integer.class));
    }

    @Test void pendingSubmissionWithDifferentContentOrOwnerConflictsWithoutMutation() {
        writer.update("DELETE FROM platform_role_assignment_request WHERE id=9");
        var proposal = new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestSubmitDto(10L,2L,"GRANT","fixture");
        var original = service.submit(proposal);
        assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,
            () -> service.submit(new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestSubmitDto(10L,2L,"GRANT","changed")));
        writer.update("UPDATE platform_role_assignment_request SET requested_by=8 WHERE id=?", original.id());
        assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class, () -> service.submit(proposal));
        assertEquals("fixture", jdbc.queryForObject("SELECT reason FROM platform_role_assignment_request WHERE id=?", String.class, original.id()));
        assertEquals(8L, jdbc.queryForObject("SELECT requested_by FROM platform_role_assignment_request WHERE id=?", Long.class, original.id()));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM platform_role_assignment_request", Integer.class));
        assertEquals(0, targetGrants());
    }

    @Test void concurrentIdenticalPendingSubmissionsConvergeOnOneRequest() throws Exception {
        writer.update("DELETE FROM platform_role_assignment_request WHERE id=9");
        var proposal = new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestSubmitDto(10L,2L,"GRANT","fixture");
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var threads = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Long> submit = () -> {
                login();
                try { ready.countDown(); await(start); return service.submit(proposal).id(); }
                finally { SecurityContextHolder.clearContext();com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear(); TenantContext.clear(); }
            };
            var first = threads.submit(submit);
            var second = threads.submit(submit);
            try {
                assertTrue(ready.await(5, TimeUnit.SECONDS)); start.countDown();
                assertEquals(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
            } finally { start.countDown(); }
        }
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM platform_role_assignment_request", Integer.class));
        assertEquals(0, targetGrants());
    }

    @Test void firstMutationResponseUsesDatabaseTimestampPrecision() {
        writer.execute("ALTER TABLE platform_role_assignment_request MODIFY reviewed_at DATETIME(0), MODIFY applied_at DATETIME(0)");
        var original = service.approve(9L, null);
        assertEquals(0, original.reviewedAt().getNano());
        assertEquals(0, original.appliedAt().getNano());
        assertEquals(original, service.approve(9L, null));
    }

    @Test void approvalReplayDoesNotRestoreRemovedGrantAndStillRequiresCurrentDelegation() {
        var original = service.approve(9L, null);
        assertEquals(1, targetGrants());
        writer.update("DELETE FROM role_assignment WHERE principal_id=10");
        assertEquals(original, service.approve(9L, null));
        assertEquals(0, targetGrants());
        writer.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=4");
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.approve(9L, null));
        assertEquals(0, targetGrants()); assertEquals("APPLIED", status());
    }

    @Test void terminalReviewReplayRejectsDifferentContentAndDifferentActor() {
        var review = new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestReviewDto("reviewed");
        var original = service.reject(9L, review);
        assertEquals(original, service.reject(9L, review));
        assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,
            () -> service.reject(9L, null));
        // Simulates an object completed by another reviewer; current caller retains all grants.
        writer.update("UPDATE platform_role_assignment_request SET reviewed_by=8 WHERE id=9");
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.reject(9L, review));
        assertEquals("REJECTED", status()); assertEquals(0, targetGrants());
    }

    @Test void cancelReplayPreservesTerminalStateAndCannotBypassCurrentRevocation() {
        writer.update("UPDATE platform_role_assignment_request SET requested_by=7 WHERE id=9");
        service.cancel(9L);
        var original = jdbc.queryForMap("SELECT * FROM platform_role_assignment_request WHERE id=9");
        service.cancel(9L);
        assertEquals(original, jdbc.queryForMap("SELECT * FROM platform_role_assignment_request WHERE id=9"));
        writer.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=3");
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.cancel(9L));
        assertEquals("CANCELED", status()); assertEquals(0, targetGrants());
    }

    @Test void terminalReplayReevaluatesNewPolicyPublication() {
        service.approve(9L, null);
        var denied = new PolicyRelease(2, initial.policies(), List.of(new PolicyModel.PlatformConstraint(
            "emergency-deny", ACTION, "role-assignment-request", new PolicyModel.Constant(true))));
        policies.bootstrapIsolatedValidation(1, denied, "publisher");
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.approve(9L, null));
        assertEquals("APPLIED", status()); assertEquals(1, targetGrants());
    }

    @Test void submissionRejectsTargetAndActionOutsidePolicyWithoutInserting() {
        writer.update("DELETE FROM platform_role_assignment_request WHERE id=9");
        for (var proposal : List.of(
            new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestSubmitDto(8L,2L,"GRANT",null),
            new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestSubmitDto(10L,2L,"REVOKE",null))) {
            assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.submit(proposal));
        }
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM platform_role_assignment_request", Integer.class));
        assertEquals(0, targetGrants());
    }

    @Test void submissionDoesNotReuseApprovalAuthorityAfterCurrentSubmitGrantRevocation() {
        writer.update("DELETE FROM platform_role_assignment_request WHERE id=9");
        writer.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=7");
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.submit(
            new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestSubmitDto(10L,2L,"GRANT",null)));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM platform_role_assignment_request", Integer.class));
    }

    @Test void staleOuterSnapshotCannotHideTargetCurrentRoleDuringSubmission() {
        writer.update("DELETE FROM platform_role_assignment_request WHERE id=9");
        assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,
            () -> transactions.executeWithoutResult(tx -> {
                assertEquals(1, assignments.count());
                writer.update("INSERT INTO role_assignment (id,principal_type,principal_id,role_id,scope_type,status,start_time,end_time,granted_at,updated_at) VALUES (2,'USER',10,2,'PLATFORM','ACTIVE','2000-01-01','2099-01-01','2000-01-01','2000-01-01')");
                service.submit(new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestSubmitDto(10L,2L,"GRANT",null));
            }));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM platform_role_assignment_request", Integer.class));
        assertEquals(1, targetGrants());
    }

    @Test void submissionRejectsDisabledTargetEvenWhenRolePolicyAllowsIt() {
        writer.update("DELETE FROM platform_role_assignment_request WHERE id=9");
        writer.update("UPDATE platform_user_profile SET status='DISABLED' WHERE user_id=10");
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.submit(
            new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestSubmitDto(10L,2L,"GRANT",null)));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM platform_role_assignment_request", Integer.class));
    }

    @Test void actualHttpSubmissionReturnsForbiddenAfterRevocation() throws Exception {
        writer.update("DELETE FROM platform_role_assignment_request WHERE id=9");
        writer.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=7");
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(
            new com.tiny.platform.application.controller.role.PlatformRoleAssignmentRequestController(service))
            .setControllerAdvice(new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/platform/role-assignment-requests")
            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
            .content("{\"targetUserId\":10,\"roleId\":2,\"actionType\":\"GRANT\"}"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM platform_role_assignment_request", Integer.class));
    }

    @Test void stoppedTargetCannotReceiveRoleButAuthorizedRevocationCanStillRemoveIt() {
        writer.update("UPDATE platform_user_profile SET status='DISABLED' WHERE user_id=10");
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> service.approve(9L, null));
        assertEquals("PENDING", status()); assertEquals(0, targetGrants());
        writer.update("INSERT INTO role_assignment (id,principal_type,principal_id,role_id,scope_type,status,start_time,end_time,granted_at,updated_at) VALUES (2,'USER',10,2,'PLATFORM','ACTIVE','2000-01-01','2099-01-01','2000-01-01','2000-01-01')");
        writer.update("UPDATE platform_role_assignment_request SET action_type='REVOKE' WHERE id=9");
        writer.update("UPDATE role SET enabled=FALSE WHERE id=2");
        assertEquals("APPLIED", service.approve(9L, null).status()); assertEquals(0, targetGrants());
    }

    private com.tiny.platform.identityaccess.application.service.PlatformRoleLookupService catalog(java.util.function.Consumer<PbacExecutionService.AuditRecord> recorder) {
        return new com.tiny.platform.infrastructure.auth.role.pbac.JdbcPlatformRoleCatalogExecutor(source,manager,policies,
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(source,ZoneOffset.UTC,clock),registry,clock,recorder);
    }
    private void enableCatalog(PolicyModel.Condition condition) {
        writer.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES (8,?,TRUE,0)",((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("platform-role-catalog.read")).action()));
        writer.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (1,8,0)");
        var rules=new ArrayList<>(initial.policies());
        rules.add(new PolicyModel.Policy("catalog-visible",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),
            ((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("platform-role-catalog.read")).action()),("platform-role"),PolicyModel.Effect.ALLOW,condition,Set.of()));
        policies.bootstrapIsolatedValidation(1,new PolicyRelease(2,rules,initial.platformConstraints()),"fixture-publisher");
    }
    @Test void catalogFiltersBeforeLimitAndPreservesIndependentApprovalPolicy() {
        enableCatalog(new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"id")),new PolicyModel.Text("2")));
        assertEquals(List.of(2L),catalog(decisions::add).findOptions(null,1).stream().map(r->r.roleId()).toList());
        assertEquals(0,catalog(decisions::add).findOptions("Reviewer",1).size());
        assertEquals(1,catalog(decisions::add).findOptions("TARGET",1).size());
        assertEquals("APPLIED",service.approve(9L,null).status());
    }
    @Test void catalogDoesNotAcceptOtherAuthorityOrPolicyAndCannotGrantRoles() {
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->catalog(decisions::add).findOptions(null,20));
        writer.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES (8,?,TRUE,0)",((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("platform-role-catalog.read")).action()));
        writer.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (1,8,0)");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->catalog(decisions::add).findOptions(null,20));
        writer.update("DELETE FROM role_permission WHERE permission_id=8");writer.update("DELETE FROM permission WHERE id=8");
        enableCatalog(new PolicyModel.Constant(true));
        writer.update("DELETE FROM role_permission WHERE permission_id<>8");
        assertEquals(2,catalog(decisions::add).findOptions(null,20).size());
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.approve(9L,null));
        assertEquals(0,targetGrants());
    }
    @Test void catalogRechecksCommittedRevocationAndCurrentIdentity() {
        enableCatalog(new PolicyModel.Constant(true));var catalog=catalog(decisions::add);
        assertEquals(2,catalog.findOptions(null,20).size());
        writer.update("UPDATE platform_user_profile SET status='DISABLED' WHERE user_id=7");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->catalog.findOptions(null,20));
        writer.update("UPDATE platform_user_profile SET status='ACTIVE' WHERE user_id=7");
        writer.update("UPDATE role_assignment SET status='REVOKED' WHERE id=1");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->catalog.findOptions(null,20));
    }
    @Test void catalogDenyAndMissingFactsExcludeRowsAndTenantTemplatesNeverLeak() {
        enableCatalog(new PolicyModel.Constant(true));
        writer.update("INSERT INTO role (id,role_level,tenant_id,code,name,enabled,builtin,risk_level,approval_mode,created_at) VALUES (3,'TENANT',NULL,'TEMPLATE','Template',TRUE,FALSE,'NORMAL','NONE',CURRENT_TIMESTAMP),(4,'PLATFORM',1,'WRONG_SCOPE','Wrong scope',TRUE,FALSE,'NORMAL','NONE',CURRENT_TIMESTAMP)");
        var rules=new ArrayList<>(transactions.execute(s1->policies.readActiveForExecution()).policies());
        rules.add(new PolicyModel.Policy("deny-target",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("platform-role-catalog.read")).action()),
            ("platform-role"),PolicyModel.Effect.DENY,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"code")),new PolicyModel.Text("TARGET")),Set.of()));
        policies.bootstrapIsolatedValidation(2,new PolicyRelease(3,rules,List.of()),"fixture-publisher");
        assertEquals(List.of(1L),catalog(decisions::add).findOptions(null,20).stream().map(r->r.roleId()).toList());
    }
    @Test void catalogFailsClosedOnAuditFailureExpiryAndOuterTransaction() {
        enableCatalog(new PolicyModel.Constant(true));
        assertThrows(IllegalStateException.class,()->catalog(record->{throw new IllegalStateException("audit unavailable");}).findOptions(null,20));
        assertThrows(IllegalStateException.class,()->transactions.execute(s->catalog(decisions::add).findOptions(null,20)));
        assertThrows(IllegalStateException.class,()->catalog(record->clock.advance()).findOptions(null,20));
    }
    @Test void catalogRejectsTenantScopeAndInvalidBounds() {
        enableCatalog(new PolicyModel.Constant(true));var catalog=catalog(decisions::add);
        for(int limit:List.of(-1,0,501)) assertThrows(IllegalArgumentException.class,()->catalog.findOptions(null,limit));
        assertThrows(IllegalArgumentException.class,()->catalog.findOptions("x".repeat(129),20));
        assertThrows(IllegalArgumentException.class,()->catalog.findOptions("\uD800",20));
        TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveTenantId(1L);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->catalog.findOptions(null,20));
    }

    @Test void catalogHttpUsesFinalPolicyWithRetainedAuthentication() throws Exception {
        enableCatalog(new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"id")),new PolicyModel.Text("2")));
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(
            new com.tiny.platform.identityaccess.adapter.web.role.PlatformRoleLookupController(catalog(decisions::add),org.mockito.Mockito.mock(com.tiny.platform.infrastructure.auth.role.service.PlatformRoleApplicationCandidates.class)))
            .addFilters(new org.springframework.security.web.access.ExceptionTranslationFilter(new org.springframework.security.web.authentication.HttpStatusEntryPoint(org.springframework.http.HttpStatus.UNAUTHORIZED)))
            .setControllerAdvice(new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/platform/roles/options").param("limit","1"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$[0].roleId").value("2"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.length()").value(1));
        writer.update("DELETE FROM role_permission WHERE permission_id=8");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/platform/roles/options"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
    }
    @Test void catalogMigrationReplacesLegacyAlternativesWithoutCopyingGrants() throws Exception {
        jdbc.execute("ALTER TABLE permission MODIFY id BIGINT NOT NULL AUTO_INCREMENT, ADD tenant_id BIGINT NULL, MODIFY permission_name VARCHAR(128) NULL, ADD module_code VARCHAR(64), ADD action_code VARCHAR(64), ADD permission_type VARCHAR(32), ADD description VARCHAR(512), ADD built_in_flag BOOLEAN, ADD created_at DATETIME, ADD updated_at DATETIME");
        jdbc.execute("CREATE TABLE api_endpoint (id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT,resource_level VARCHAR(32),name VARCHAR(128),title VARCHAR(128),uri VARCHAR(256),method VARCHAR(16),permission VARCHAR(128),required_permission_id BIGINT,enabled BOOLEAN,created_at DATETIME,updated_at DATETIME)");
        jdbc.execute("CREATE TABLE api_endpoint_permission_requirement (id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT,api_endpoint_id BIGINT,requirement_group INT,sort_order INT,permission_id BIGINT,negated BOOLEAN,created_at DATETIME,updated_at DATETIME)");
        jdbc.update("INSERT INTO api_endpoint (id,tenant_id,resource_level,uri,method,required_permission_id) VALUES (1,NULL,'PLATFORM','/platform/roles/options','GET',7),(2,1,'TENANT','/platform/roles/options','GET',7)");
        jdbc.update("INSERT INTO api_endpoint_permission_requirement (api_endpoint_id,requirement_group,permission_id) VALUES (1,0,7),(1,1,6),(2,0,7)");
        int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);
        for(int i=0;i<2;i++) { var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/310-pbac-platform-role-catalog.yaml");migration.afterPropertiesSet(); }
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri='/platform/roles/options'",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE p.permission_code=? AND p.tenant_id IS NULL",Integer.class,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("platform-role-catalog.read")).action())));
        assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission rp JOIN permission p ON p.id=rp.permission_id WHERE p.permission_code=?",Integer.class,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("platform-role-catalog.read")).action())));
        var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/312-pbac-platform-user-read.yaml");migration.afterPropertiesSet();
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id IS NULL AND method='GET' AND uri IN ('/platform/users','/platform/users/{id}','/platform/users/{id}/roles')",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission rp JOIN permission p ON p.id=rp.permission_id WHERE p.permission_code IN ('platform:user:read','platform:user:roles:read')",Integer.class));
        var deltaMigration=new SpringLiquibase();deltaMigration.setDataSource(source);deltaMigration.setChangeLog("classpath:db/changelog/313-pbac-platform-role-delta.yaml");deltaMigration.afterPropertiesSet();
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE method='PUT' AND uri='/platform/users/{id}/roles'",Integer.class));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE permission='platform:user:roles:change' AND tenant_id IS NULL",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission rp JOIN permission p ON p.id=rp.permission_id WHERE p.permission_code='platform:user:roles:change'",Integer.class));

        var profileMigration=new SpringLiquibase();profileMigration.setDataSource(source);profileMigration.setChangeLog("classpath:db/changelog/314-pbac-platform-user-mutations.yaml");profileMigration.afterPropertiesSet();
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE permission IN ('platform:user:profile:create','platform:user:profile:status')",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission rp JOIN permission p ON p.id=rp.permission_id WHERE p.permission_code IN ('platform:user:profile:create','platform:user:profile:status')",Integer.class));

        jdbc.update("INSERT INTO api_endpoint (id,tenant_id,uri,method) VALUES (1000,NULL,'/sys/roles/{id}/resources','GET'),(1001,1,'/sys/roles/{id}/resources','POST')");
        jdbc.update("INSERT INTO api_endpoint_permission_requirement (api_endpoint_id,permission_id) VALUES (1000,7),(1001,7)");
        var retirement=new SpringLiquibase();retirement.setDataSource(source);retirement.setChangeLog("classpath:db/changelog/315-retire-role-resource-alias.yaml");retirement.afterPropertiesSet();
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri='/sys/roles/{id}/resources'",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement WHERE api_endpoint_id IN (1000,1001)",Integer.class));
        jdbc.execute("CREATE TABLE tenant (id BIGINT PRIMARY KEY)");jdbc.update("INSERT INTO tenant VALUES (21)");
        jdbc.update("INSERT INTO api_endpoint (tenant_id,uri,method,required_permission_id) VALUES (21,'/sys/roles','GET',7),(21,'/sys/roles','POST',7)");
        for(int i=0;i<2;i++){var roleRead=new SpringLiquibase();roleRead.setDataSource(source);roleRead.setChangeLog("classpath:db/changelog/316-pbac-managed-role-read.yaml");roleRead.afterPropertiesSet();}
        assertEquals(6,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE permission='access:role:read'",Integer.class));
        assertEquals(6,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE p.permission_code='access:role:read'",Integer.class));
        assertEquals(7L,jdbc.queryForObject("SELECT required_permission_id FROM api_endpoint WHERE tenant_id=21 AND uri='/sys/roles' AND method='POST'",Long.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission rp JOIN permission p ON p.id=rp.permission_id WHERE p.permission_code='access:role:read'",Integer.class));
        jdbc.update("INSERT INTO api_endpoint (tenant_id,uri,method,required_permission_id) VALUES (21,'/sys/roles/{id}/permissions','POST',7)");
        var permissionMigration=new SpringLiquibase();permissionMigration.setDataSource(source);permissionMigration.setChangeLog("classpath:db/changelog/317-pbac-role-permission-delta.yaml");permissionMigration.afterPropertiesSet();
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri='/sys/roles/{id}/permissions' AND method='POST'",Integer.class));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri='/sys/roles/{id}/permissions' AND method='PATCH'",Integer.class));
        var permissionRead=new SpringLiquibase();permissionRead.setDataSource(source);permissionRead.setChangeLog("classpath:db/changelog/318-pbac-role-permission-read.yaml");permissionRead.afterPropertiesSet();
        var definitionsMigration=new SpringLiquibase();definitionsMigration.setDataSource(source);definitionsMigration.setChangeLog("classpath:db/changelog/319-pbac-role-definitions.yaml");definitionsMigration.afterPropertiesSet();
        var permissionQueriesMigration=new SpringLiquibase();permissionQueriesMigration.setDataSource(source);permissionQueriesMigration.setChangeLog("classpath:db/changelog/320-pbac-permission-queries.yaml");permissionQueriesMigration.afterPropertiesSet();
        var permissionStatusMigration=new SpringLiquibase();permissionStatusMigration.setDataSource(source);permissionStatusMigration.setChangeLog("classpath:db/changelog/321-pbac-permission-status.yaml");permissionStatusMigration.afterPropertiesSet();
        var retentionMigration=new SpringLiquibase();retentionMigration.setDataSource(source);retentionMigration.setChangeLog("classpath:db/changelog/322-pbac-authorization-audit-retention.yaml");retentionMigration.afterPropertiesSet();
        var retentionIndexMigration=new SpringLiquibase();retentionIndexMigration.setDataSource(source);retentionIndexMigration.setChangeLog("classpath:db/changelog/323-pbac-audit-retention-index.yaml");retentionIndexMigration.afterPropertiesSet();
        var auditQueryMigration=new SpringLiquibase();auditQueryMigration.setDataSource(source);auditQueryMigration.setChangeLog("classpath:db/changelog/324-pbac-authorization-audit-queries.yaml");auditQueryMigration.afterPropertiesSet();
        var authenticationQueryMigration=new SpringLiquibase();authenticationQueryMigration.setDataSource(source);authenticationQueryMigration.setChangeLog("classpath:db/changelog/325-pbac-authentication-audit-queries.yaml");authenticationQueryMigration.afterPropertiesSet();
        var memberMigration=new SpringLiquibase();memberMigration.setDataSource(source);memberMigration.setChangeLog("classpath:db/changelog/326-pbac-role-member-deltas.yaml");memberMigration.afterPropertiesSet();
        var selfMigration=new SpringLiquibase();selfMigration.setDataSource(source);selfMigration.setChangeLog("classpath:db/changelog/327-pbac-self-login-history.yaml");selfMigration.afterPropertiesSet();
        var userRoleMigration=new SpringLiquibase();userRoleMigration.setDataSource(source);userRoleMigration.setChangeLog("classpath:db/changelog/328-pbac-user-role-deltas.yaml");userRoleMigration.afterPropertiesSet();
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri='/sys/users/{id}/roles'",Integer.class));
        assertEquals(6,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri IN ('/sys/users/{id}/role-assignments','/sys/users/{id}/role-candidates')",Integer.class));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri='/sys/users/current/login-history' AND method='GET'",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri='/sys/roles/{id}/users'",Integer.class));
        assertEquals(6,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri IN ('/sys/roles/{id}/members','/sys/roles/{id}/member-candidates')",Integer.class));
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id IS NULL AND uri LIKE '/platform/audit/authentication%'",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id IS NOT NULL AND uri LIKE '/platform/audit/authentication%'",Integer.class));
        assertEquals(6,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id IS NULL AND uri LIKE '/platform/audit/authorization%'",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id IS NOT NULL AND uri LIKE '/platform/audit/authorization%'",Integer.class));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri='/sys/audit/authorization/purge' AND method='DELETE' AND permission='audit:authorization:purge'",Integer.class));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri='/sys/permissions/{id}/enabled' AND method='PATCH' AND permission='access:permission:status:update'",Integer.class));
        assertEquals(8,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE permission IN ('access:permission:read','access:permission:roles:read')",Integer.class));
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id IS NULL AND ((uri='/sys/roles' AND method='POST') OR (uri='/sys/roles/{id}' AND method IN ('PUT','DELETE'))) AND permission IN ('access:role:create','access:role:update','access:role:delete')",Integer.class));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id JOIN permission p ON p.id=r.permission_id WHERE e.uri='/sys/roles/{id}/permissions' AND e.method='GET' AND p.permission_code='access:role:permissions:read'",Integer.class));



        assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));

    }

    private com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestSubmitDto precheckProposal() {
        return new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestSubmitDto(10L,2L,"GRANT",null);
    }
    @Test void precheckProducesNoApplicationOrAssignmentAndRecordsOnlyDecision() {
        writer.update("DELETE FROM platform_role_assignment_request WHERE id=9");
        service.precheck(precheckProposal());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM platform_role_assignment_request",Integer.class));
        assertEquals(0,targetGrants());
        assertEquals("role-approval.precheck",decisions.getLast().invocation().executionPoint());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log",Integer.class));
        assertEquals("PBAC_DECISION",jdbc.queryForObject("SELECT event_type FROM authorization_audit_log",String.class));
    }
    @Test void precheckDoesNotReserveAuthorityAndFinalSubmissionRechecksRevocation() {
        writer.update("DELETE FROM platform_role_assignment_request WHERE id=9");
        service.precheck(precheckProposal());
        writer.update("DELETE FROM role_permission WHERE permission_id=7");
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.submit(precheckProposal()));
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.precheck(precheckProposal()));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM platform_role_assignment_request",Integer.class));
    }
    @Test void precheckUsesProposalPolicyAndSameBusinessStateValidation() {
        writer.update("DELETE FROM platform_role_assignment_request WHERE id=9");
        var wrongTarget=new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestSubmitDto(8L,2L,"GRANT",null);
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.precheck(wrongTarget));
        writer.update("UPDATE role SET approval_mode='NONE' WHERE id=2");
        assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,()->service.precheck(precheckProposal()));
        writer.update("UPDATE role SET approval_mode='ONE_STEP' WHERE id=2");
        writer.update("INSERT INTO role_assignment (id,principal_type,principal_id,role_id,scope_type,status,start_time,end_time,granted_at,updated_at) VALUES (2,'USER',10,2,'PLATFORM','ACTIVE','2000-01-01','2099-01-01','2000-01-01','2000-01-01')");
        assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,()->service.precheck(precheckProposal()));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM platform_role_assignment_request",Integer.class));
    }
    @Test void actualHttpPrecheckIsReadOnlyAndNeverActsAsAnAuthorizationToken() throws Exception {
        writer.update("DELETE FROM platform_role_assignment_request WHERE id=9");
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(
            new com.tiny.platform.application.controller.role.PlatformRoleAssignmentRequestController(service))
            .setControllerAdvice(new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();
        String body="{\"targetUserId\":10,\"roleId\":2,\"actionType\":\"GRANT\"}";
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/platform/role-assignment-requests/precheck")
            .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(body))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNoContent());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM platform_role_assignment_request",Integer.class));
        writer.update("UPDATE role_assignment SET status='REVOKED' WHERE id=1");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/platform/role-assignment-requests")
            .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(body))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM platform_role_assignment_request",Integer.class));
    }

    /** Focused query fixture: native profiles are independent rows, never a production legacy fallback. */
    private void nativeQueryProfiles() {
        boolean tenantTable=jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='tenant'",Integer.class)>0;
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='user_scope_profile'",Integer.class)==0) {
            try(var input=getClass().getResourceAsStream("/db/changelog/408-native-credential-realm.yaml")) {
                if(input==null)throw new IllegalStateException("Actual native profile schema required");
                String yaml=new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
                var ddl=java.util.regex.Pattern.compile("CREATE TABLE user_scope_profile \\([\\s\\S]*?\\);" ).matcher(yaml);
                if(!ddl.find())throw new IllegalStateException("Native profile DDL missing");
                // Some focused PLATFORM-only fixtures have no tenant model. Full FK/schema is separately exercised by actual master startup.
                String sql=ddl.group();if(!tenantTable)sql=sql.replace("CONSTRAINT fk_scope_profile_tenant FOREIGN KEY(tenant_id) REFERENCES tenant(id),","");
                jdbc.execute(sql);
            }catch(java.io.IOException failure){throw new IllegalStateException(failure);}
        }
        jdbc.update("INSERT INTO user_scope_profile(user_id,scope_type,tenant_id,display_name,email,phone) SELECT u.id,'PLATFORM',NULL,u.nickname,u.email,u.phone FROM `user` u JOIN platform_user_profile p ON p.user_id=u.id WHERE NOT EXISTS(SELECT 1 FROM user_scope_profile sp WHERE sp.user_id=u.id AND sp.scope_key='PLATFORM')");
        if(tenantTable&&jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='tenant_user'",Integer.class)>0)
            jdbc.update("INSERT INTO user_scope_profile(user_id,scope_type,tenant_id,display_name,email,phone) SELECT u.id,'TENANT',tu.tenant_id,u.nickname,u.email,u.phone FROM `user` u JOIN tenant_user tu ON tu.user_id=u.id WHERE NOT EXISTS(SELECT 1 FROM user_scope_profile sp WHERE sp.user_id=u.id AND sp.scope_key=CONCAT('TENANT:',tu.tenant_id))");
    }

    private com.tiny.platform.infrastructure.auth.user.pbac.JdbcPlatformUserQueries userQueries(java.util.function.Consumer<PbacExecutionService.AuditRecord> recorder) {
        nativeQueryProfiles();
        return new com.tiny.platform.infrastructure.auth.user.pbac.JdbcPlatformUserQueries(source,manager,policies,registry,clock,ZoneOffset.UTC,recorder);
    }
    private void enableUserReads() {
        for(var entry:Map.of(9,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("platform-user.detail","platform-user.list")).action()),10,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("platform-user.roles")).action())).entrySet()) {
            writer.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES (?,?,TRUE,0)",entry.getKey(),entry.getValue());
            writer.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (1,?,0)",entry.getKey());
        }
        var active=transactions.execute(status->policies.readActiveForExecution());
        var rules=new ArrayList<>(active.policies());
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        rules.add(new PolicyModel.Policy("profile-10",scope,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("platform-user.detail","platform-user.list")).action()),("platform-user"),PolicyModel.Effect.ALLOW,
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")),new PolicyModel.Text("10")),Set.of()));
        rules.add(new PolicyModel.Policy("roles-10-2",scope,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("platform-user.roles")).action()),("platform-user-role"),PolicyModel.Effect.ALLOW,
            new PolicyModel.All(List.of(new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")),new PolicyModel.Text("10")),new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new PolicyModel.Text("2")))),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.infrastructure.auth.role.pbac.JdbcPlatformRoleChanges roleChanges(java.util.function.Consumer<com.tiny.platform.infrastructure.auth.role.pbac.JdbcPlatformRoleChanges.Mutation> mutation) {
        return new com.tiny.platform.infrastructure.auth.role.pbac.JdbcPlatformRoleChanges(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),decisions::add,mutation);
    }
    private void enableRoleChanges() {
        writer.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES (11,'platform:user:roles:change',TRUE,0)");
        writer.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (1,11,0)");
        writer.update("UPDATE role SET approval_mode='NONE' WHERE id=2");
        var active=transactions.execute(status->policies.readActiveForExecution());
        var rules=new ArrayList<>(active.policies());
        rules.add(new PolicyModel.Policy("change-target-10",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),
            "platform:user:roles:change","platform-user",PolicyModel.Effect.ALLOW,
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")),new PolicyModel.Text("10")),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    @Test void explicitRoleDeltaPreservesHiddenFutureBindingAndUsesDecisionClock() {
        enableRoleChanges();
        writer.update("INSERT INTO role_assignment (id,principal_type,principal_id,role_id,scope_type,status,start_time,end_time,granted_at,updated_at) VALUES (3,'USER',10,1,'PLATFORM','ACTIVE','2080-01-01','2090-01-01','2000-01-01','2000-01-01')");
        var before=jdbc.queryForMap("SELECT * FROM role_assignment WHERE id=3");
        var add=new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta(List.of(2L),List.of());
        var records=new ArrayList<com.tiny.platform.infrastructure.auth.role.pbac.JdbcPlatformRoleChanges.Mutation>();
        roleChanges(records::add).execute(10,add,true,time->roleWrites.precheckUserPlatformRoleChanges(10L,add,time));
        assertEquals(0,records.size());assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE principal_id=10 AND role_id=2",Integer.class));
        roleChanges(records::add).execute(10,add,false,time->roleWrites.applyUserPlatformRoleChanges(10L,add,time));
        assertEquals(before,jdbc.queryForMap("SELECT * FROM role_assignment WHERE id=3"));assertEquals(1,records.size());
        assertEquals(java.time.LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC),jdbc.queryForObject("SELECT start_time FROM role_assignment WHERE principal_id=10 AND role_id=2",java.time.LocalDateTime.class));
        var remove=new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta(List.of(),List.of(2L));
        roleChanges(records::add).execute(10,remove,false,time->roleWrites.applyUserPlatformRoleChanges(10L,remove,time));
        assertEquals(before,jdbc.queryForMap("SELECT * FROM role_assignment WHERE id=3"));
    }
    @Test void idempotentRetryCannotDeleteSuccessfulRunningOrAmbiguousRecords() {
        jdbc.execute("CREATE TABLE sys_idempotent_token (id VARCHAR(512) PRIMARY KEY,state VARCHAR(20),expire_time DATETIME,created_time DATETIME) ENGINE=InnoDB COLLATE=utf8mb4_0900_ai_ci");
        for(String state:List.of("SUCCESS","PENDING","PROCESSING","FAILED","failed","UNKNOWN"))
            jdbc.update("INSERT INTO sys_idempotent_token VALUES (?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)","record-"+state+(state.equals("failed")?"-lower":""),state);
        jdbc.update("INSERT INTO sys_idempotent_token VALUES ('missing-state',NULL,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        enableIdempotentConsole();var console=consolePbac(record->{});
        for(String key:List.of("record-SUCCESS","record-PENDING","record-PROCESSING","record-failed-lower","record-UNKNOWN","missing-state","RECORD-FAILED")) {
            Class<? extends RuntimeException> expected=key.equals("RECORD-FAILED")?org.springframework.security.access.AccessDeniedException.class:IllegalArgumentException.class;
            assertThrows(expected,()->console.retry(new com.tiny.platform.application.idempotent.pbac.IdempotentConsoleCommands.Retry(key)));
            assertEquals(7,jdbc.queryForObject("SELECT COUNT(*) FROM sys_idempotent_token",Integer.class));
        }
        console.retry(new com.tiny.platform.application.idempotent.pbac.IdempotentConsoleCommands.Retry("record-FAILED"));
        assertEquals(6,jdbc.queryForObject("SELECT COUNT(*) FROM sys_idempotent_token",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM sys_idempotent_token WHERE id='record-FAILED'",Integer.class));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->console.retry(new com.tiny.platform.application.idempotent.pbac.IdempotentConsoleCommands.Retry("record-FAILED")));
    }
    private void enableDictionary() {
        jdbc.execute("CREATE TABLE dict_type (id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT,dict_code VARCHAR(64),dict_name VARCHAR(128),description VARCHAR(255),category_id BIGINT,enabled BOOLEAN,is_builtin BOOLEAN,builtin_locked BOOLEAN,sort_order INT,ext_attrs JSON,created_at DATETIME,updated_at DATETIME,created_by VARCHAR(64),updated_by VARCHAR(64),created_by_user_id BIGINT,UNIQUE KEY dict_code_owner ((COALESCE(tenant_id,0)),dict_code)) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE dict_item (id BIGINT AUTO_INCREMENT PRIMARY KEY,dict_type_id BIGINT,tenant_id BIGINT,value VARCHAR(64),label VARCHAR(128),description VARCHAR(255),enabled BOOLEAN,is_builtin BOOLEAN,sort_order INT,ext_attrs JSON,created_at DATETIME,updated_at DATETIME,created_by VARCHAR(64),updated_by VARCHAR(64),created_by_user_id BIGINT,baseline_item_id BIGINT,UNIQUE KEY uk_dict_type_value_tenant(dict_type_id,(CASE WHEN baseline_item_id IS NULL THEN COALESCE(tenant_id,0) ELSE NULL END),value),UNIQUE KEY uk_dict_overlay_tenant_baseline(tenant_id,baseline_item_id),CONSTRAINT fk_dict_item_baseline FOREIGN KEY(baseline_item_id) REFERENCES dict_item(id),CONSTRAINT ck_dict_baseline_owner CHECK(tenant_id IS NOT NULL OR baseline_item_id IS NULL)) ENGINE=InnoDB");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());int id=71;
        for(var operation:ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("platform-dict.item.batch-delete","platform-dict.item.code","platform-dict.item.create","platform-dict.item.delete","platform-dict.item.detail","platform-dict.item.label","platform-dict.item.list","platform-dict.item.map","platform-dict.item.type","platform-dict.item.update","platform-dict.override.read","platform-dict.override.summary","platform-dict.type.batch-delete","platform-dict.type.code","platform-dict.type.create","platform-dict.type.delete","platform-dict.type.detail","platform-dict.type.list","platform-dict.type.update")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()){
            jdbc.update("INSERT INTO permission (id,permission_code,enabled,normalized_tenant_id) VALUES (?,?,TRUE,0)",id,operation.action());jdbc.update("INSERT INTO role_permission (role_id,permission_id,normalized_tenant_id) VALUES (1,?,0)",id++);
            rules.add(new PolicyModel.Policy("dictionary-"+id,new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),operation.action(),operation.resourceType(),PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        }
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.core.dict.pbac.PbacPlatformDictionaryService dictionary(com.tiny.platform.core.dict.pbac.PbacPlatformDictionaryService.MutationAudit mutation) {
        return new com.tiny.platform.core.dict.pbac.PbacPlatformDictionaryService(source,new DriverManagerDataSource(((DriverManagerDataSource)source).getUrl(),((DriverManagerDataSource)source).getUsername(),((DriverManagerDataSource)source).getPassword()),manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),new tools.jackson.databind.ObjectMapper(),decisions::add,mutation);
    }
    private com.tiny.platform.core.dict.dto.PlatformDictionaryCommands.Type dictionaryType(String code){return new com.tiny.platform.core.dict.dto.PlatformDictionaryCommands.Type(code,code,null,null,true,0);}
    private com.tiny.platform.core.dict.dto.PlatformDictionaryCommands.Item dictionaryItem(long type,String value){return new com.tiny.platform.core.dict.dto.PlatformDictionaryCommands.Item(type,value,value,null,true,0);}
    @Test void dictionaryCurrentPolicyFiltersBeforePageAndRevocationStopsWrites() {
        enableDictionary();var service=dictionary((action,epoch,before,after)->{});long a=service.createType(dictionaryType("VISIBLE"));long b=service.createType(dictionaryType("HIDDEN"));
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());rules.add(new PolicyModel.Policy("hidden-type",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),"platform:dict:type:read","platform-dict-type",PolicyModel.Effect.DENY,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("code"))),new PolicyModel.Text("HIDDEN")),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
        var page=service.queryTypes(new com.tiny.platform.core.dict.dto.DictTypeQueryDto(),org.springframework.data.domain.PageRequest.of(0,1));assertEquals(1,page.getTotalElements());assertEquals(a,page.getContent().getFirst().getId());assertTrue(service.findTypeById(b).isEmpty());
        jdbc.update("DELETE rp FROM role_permission rp JOIN permission p ON p.id=rp.permission_id WHERE p.permission_code='platform:dict:type:update'");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.updateType(a,dictionaryType("CHANGED")));assertEquals("VISIBLE",jdbc.queryForObject("SELECT dict_code FROM dict_type WHERE id=?",String.class,a));
    }
    @Test void dictionaryBatchChecksEveryObjectAndAuditFailureRollsBack() {
        enableDictionary();var service=dictionary((action,epoch,before,after)->{});long a=service.createType(dictionaryType("ONE"));long b=service.createType(dictionaryType("TWO"));jdbc.update("UPDATE dict_type SET builtin_locked=TRUE WHERE id=?",b);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.batchDeleteTypes(new com.tiny.platform.core.dict.dto.PlatformDictionaryCommands.Batch(List.of(a,b))));assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM dict_type",Integer.class));
        assertThrows(IllegalStateException.class,()->dictionary((action,epoch,before,after)->{throw new IllegalStateException("audit unavailable");}).createType(dictionaryType("ROLLBACK")));assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM dict_type",Integer.class));
        assertThrows(IllegalStateException.class,()->transactions.execute(tx->{service.deleteType(a);return null;}));
    }
    @Test void dictionaryItemParentAndTenantOverlayPreventImplicitCascade() {
        enableDictionary();var service=dictionary((action,epoch,before,after)->{});long type=service.createType(dictionaryType("BASELINE"));long item=service.createItem(dictionaryItem(type,"a"));
        assertThrows(IllegalStateException.class,()->service.deleteType(type));
        jdbc.update("INSERT INTO dict_item(dict_type_id,tenant_id,value,label,enabled,is_builtin,sort_order,baseline_item_id) VALUES (?,21,'a','tenant label',TRUE,FALSE,0,?)",type,item);
        assertThrows(IllegalStateException.class,()->service.deleteItem(item));service.updateItem(item,dictionaryItem(type,"renamed"));assertEquals(item,jdbc.queryForObject("SELECT baseline_item_id FROM dict_item WHERE tenant_id=21",Long.class));
        long other=service.createType(dictionaryType("OTHER"));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.updateItem(item,dictionaryItem(other,"a")));
        jdbc.update("UPDATE dict_type SET tenant_id=21 WHERE id=?",other);assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.createItem(dictionaryItem(other,"x")));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM dict_item",Integer.class));
    }
    @Test void dictionaryOverlayProjectionSeparatesTenantSelectionAndDetailPolicy() {
        enableDictionary();jdbc.execute("CREATE TABLE tenant(id BIGINT PRIMARY KEY,code VARCHAR(64),name VARCHAR(128),lifecycle_status VARCHAR(16),deleted_at DATETIME)");jdbc.update("INSERT INTO tenant VALUES(21,'one','One','ACTIVE',NULL),(22,'two','Two','ACTIVE',NULL)");
        var service=dictionary((action,epoch,before,after)->{});long type=service.createType(dictionaryType("OVERLAY"));service.createItem(dictionaryItem(type,"a"));service.createItem(dictionaryItem(type,"b"));
        jdbc.update("INSERT INTO dict_item(dict_type_id,tenant_id,value,label,enabled,is_builtin,sort_order,baseline_item_id) VALUES (?,21,'a','changed',TRUE,FALSE,0,(SELECT baseline.id FROM (SELECT id FROM dict_item WHERE dict_type_id=? AND tenant_id IS NULL AND value='a') baseline)),(?,21,'orphan','orphan',TRUE,FALSE,0,NULL)",type,type,type);
        var summary=service.findTypeOverrideSummaries(type);assertEquals(2,summary.size());assertEquals(1,summary.getFirst().getOverriddenCount());assertEquals(1,summary.getFirst().getInheritedCount());assertEquals(1,summary.getFirst().getOrphanOverlayCount());assertEquals(2,summary.getLast().getInheritedCount());
        var detail=service.findTypeOverrideDetails(type,21);assertEquals(3,detail.size());assertEquals(Set.of("INHERITED","OVERRIDDEN","ORPHAN_OVERLAY"),detail.stream().map(com.tiny.platform.core.dict.dto.PlatformDictOverrideDetailDto::getStatus).collect(java.util.stream.Collectors.toSet()));
        jdbc.update("DELETE rp FROM role_permission rp JOIN permission p ON p.id=rp.permission_id WHERE p.permission_code='platform:dict:override:read'");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.findTypeOverrideDetails(type,21));assertEquals(2,service.findTypeOverrideSummaries(type).size());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.findTypeOverrideDetails(type,999));
    }
    @Test void dictionaryProposedFactsDenyBeforeWritingAndMutationAuditSharesCommit() {
        enableDictionary();var mapper=new tools.jackson.databind.ObjectMapper();var service=dictionary((action,epoch,before,after)->transactionalAudit.logPlatformDictionaryMutation(action,mapper.writeValueAsString(after)));
        long id=service.createType(dictionaryType("AUDITED"));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE event_type='PBAC_MUTATION'",Integer.class));
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());rules.add(new PolicyModel.Policy("deny-proposed-sort",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),"platform:dict:type:update","platform-dict-type",PolicyModel.Effect.DENY,
            new PolicyModel.Compare((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("proposedSortOrder"))),PolicyModel.Comparison.GT,new PolicyModel.IntegerValue(10)),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
        var command=new com.tiny.platform.core.dict.dto.PlatformDictionaryCommands.Type("AUDITED","changed",null,null,true,11);
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.updateType(id,command));assertEquals(0,jdbc.queryForObject("SELECT sort_order FROM dict_type WHERE id=?",Integer.class,id));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE event_type='PBAC_MUTATION'",Integer.class));
        jdbc.update("UPDATE dict_type SET builtin_locked=TRUE WHERE id=?",id);assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.updateType(id,dictionaryType("AUDITED")));
    }
    @Test void dictionaryCarriersMigrateFreshDatabaseWithoutImplicitGrants() throws Exception { dictionaryCarrierMigration(false); }
    @Test void dictionaryCarriersUpgradeOldBindingsWithoutImplicitGrants() throws Exception { dictionaryCarrierMigration(true); }
    private void dictionaryCarrierMigration(boolean existing) throws Exception {
        jdbc.execute("ALTER TABLE permission MODIFY id BIGINT NOT NULL AUTO_INCREMENT, ADD tenant_id BIGINT NULL, MODIFY permission_name VARCHAR(128) NULL, ADD module_code VARCHAR(64), ADD action_code VARCHAR(64), ADD permission_type VARCHAR(32), ADD description VARCHAR(512), ADD built_in_flag BOOLEAN, ADD created_at DATETIME, ADD updated_at DATETIME");
        jdbc.execute("CREATE TABLE api_endpoint (id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT,resource_level VARCHAR(32),name VARCHAR(128),title VARCHAR(128),uri VARCHAR(256),method VARCHAR(16),permission VARCHAR(128),required_permission_id BIGINT,enabled BOOLEAN,created_at DATETIME,updated_at DATETIME)");
        jdbc.execute("CREATE TABLE api_endpoint_permission_requirement (id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT,api_endpoint_id BIGINT,requirement_group INT,sort_order INT,permission_id BIGINT,negated BOOLEAN,created_at DATETIME,updated_at DATETIME)");
        jdbc.execute("CREATE TABLE menu (id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT,path VARCHAR(256),permission VARCHAR(128),required_permission_id BIGINT,updated_at DATETIME)");
        jdbc.execute("CREATE TABLE menu_permission_requirement (id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT,menu_id BIGINT,requirement_group INT,sort_order INT,permission_id BIGINT,negated BOOLEAN,created_at DATETIME,updated_at DATETIME)");
        jdbc.execute("CREATE TABLE runtime_version_signal (id BIGINT AUTO_INCREMENT PRIMARY KEY,version_domain VARCHAR(32),tenant_id BIGINT,scope_type VARCHAR(32),scope_id BIGINT,version_value VARCHAR(128),version_seq BIGINT,reason VARCHAR(256),created_at DATETIME,updated_at DATETIME,UNIQUE KEY platform_domain(version_domain,scope_type))");
        jdbc.update("INSERT INTO menu(id,tenant_id,path,permission,required_permission_id) VALUES(1,NULL,'/platform/dicts','legacy:dict:manage',1)");
        if(existing){jdbc.update("INSERT INTO api_endpoint(id,tenant_id,resource_level,uri,method,required_permission_id) VALUES(1,NULL,'PLATFORM','/platform/dict/types','GET',1),(2,21,'TENANT','/platform/dict/types','GET',1)");jdbc.update("INSERT INTO api_endpoint_permission_requirement(api_endpoint_id,requirement_group,permission_id) VALUES(1,0,1),(1,1,2),(2,0,1)");}
        int before=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);
        for(int attempt=0;attempt<2;attempt++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/336-pbac-platform-dictionary.yaml");migration.afterPropertiesSet();}
        assertEquals(10,jdbc.queryForObject("SELECT COUNT(*) FROM permission WHERE tenant_id IS NULL AND permission_code LIKE 'platform:dict:%'",Integer.class));
        assertEquals(19,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id IS NULL AND uri LIKE '/platform/dict/%'",Integer.class));
        assertEquals(19,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement r JOIN api_endpoint e ON e.id=r.api_endpoint_id WHERE e.uri LIKE '/platform/dict/%'",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id IS NOT NULL AND uri LIKE '/platform/dict/%'",Integer.class));
        assertEquals(4,jdbc.queryForObject("SELECT COUNT(DISTINCT requirement_group) FROM menu_permission_requirement WHERE menu_id=1",Integer.class));
        assertNull(jdbc.queryForObject("SELECT required_permission_id FROM menu WHERE id=1",Long.class));
        assertEquals(before,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT version_seq FROM runtime_version_signal WHERE version_domain='MENU_CONFIG'",Integer.class));
    }
    @Test void tenantDictionaryCarriersMigrateFreshAndKeepGrantCount() throws Exception { tenantDictionaryCarrierMigration(false); }
    @Test void tenantDictionaryCarriersUpgradeWithoutCopyingOldPermissionGrants() throws Exception { tenantDictionaryCarrierMigration(true); }
    private void tenantDictionaryCarrierMigration(boolean existing) throws Exception {
        dictionaryCarrierMigration(false);jdbc.execute("CREATE TABLE tenant(id BIGINT PRIMARY KEY)");jdbc.update("INSERT INTO tenant VALUES(21)");
        jdbc.update("INSERT INTO menu(id,tenant_id,path,permission,required_permission_id) VALUES(2,21,'/system/dict','dict:type:list',1)");
        if(existing) {jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(21,'TENANT','/dict/types','GET',1)");jdbc.update("INSERT INTO api_endpoint_permission_requirement(api_endpoint_id,requirement_group,permission_id) SELECT id,1,1 FROM api_endpoint WHERE uri='/dict/types'");}
        int before=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);
        for(int attempt=0;attempt<2;attempt++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/339-pbac-tenant-dictionary.yaml");migration.afterPropertiesSet();}
        for(String condition:List.of("tenant_id IS NULL","tenant_id=21")) {
            assertEquals(23,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE "+condition+" AND uri LIKE '/dict/%'",Integer.class));
            assertEquals(23,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement r JOIN api_endpoint e ON e.id=r.api_endpoint_id WHERE e."+condition+" AND e.uri LIKE '/dict/%'",Integer.class));
        }
        assertEquals(11,jdbc.queryForObject("SELECT COUNT(*) FROM permission WHERE tenant_id=21 AND permission_code LIKE 'dict:%'",Integer.class));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(DISTINCT requirement_group) FROM menu_permission_requirement WHERE menu_id=2",Integer.class));assertNull(jdbc.queryForObject("SELECT required_permission_id FROM menu WHERE id=2",Long.class));
        assertEquals(before,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));assertEquals(1,jdbc.queryForObject("SELECT version_seq FROM runtime_version_signal WHERE version_domain='MENU_CONFIG' AND tenant_id=21",Integer.class));
    }
    @Test void dictionaryStableIdentityMigrationPreservesHistoryAndNeverActivatesOrphans() throws Exception {
        jdbc.execute("CREATE TABLE dict_type(id BIGINT PRIMARY KEY,tenant_id BIGINT,created_by VARCHAR(64)) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE dict_item(id BIGINT AUTO_INCREMENT PRIMARY KEY,dict_type_id BIGINT,tenant_id BIGINT,value VARCHAR(64),label VARCHAR(128),created_by VARCHAR(64),UNIQUE KEY uk_dict_type_value_tenant(dict_type_id,(COALESCE(tenant_id,0)),value)) ENGINE=InnoDB");
        jdbc.update("INSERT INTO dict_type VALUES(1,NULL,'historical-name'),(2,21,'70007')");
        jdbc.update("INSERT INTO dict_item VALUES(1,1,NULL,'A','baseline','historical-name'),(2,1,21,'A','overlay','70007'),(3,1,21,'orphan','orphan label','70007'),(4,1,22,'a','case mismatch','70007'),(5,2,21,'A','custom','70007')");
        for(int attempt=0;attempt<2;attempt++)for(String file:List.of("337-dictionary-actor-identity.yaml","338-dictionary-overlay-identity.yaml")) {
            var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/"+file);migration.afterPropertiesSet();
        }
        assertEquals(1L,jdbc.queryForObject("SELECT baseline_item_id FROM dict_item WHERE id=2",Long.class));
        for(long id:List.of(1L,3L,4L,5L))assertNull(jdbc.queryForObject("SELECT baseline_item_id FROM dict_item WHERE id=?",Long.class,id));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM dict_item WHERE created_by_user_id IS NOT NULL",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM dict_type WHERE created_by_user_id IS NOT NULL",Integer.class));
        assertEquals("70007",jdbc.queryForObject("SELECT created_by FROM dict_item WHERE id=2",String.class));
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->jdbc.update("DELETE FROM dict_item WHERE id=1"));
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->jdbc.update("INSERT INTO dict_item(dict_type_id,tenant_id,value,label,baseline_item_id) VALUES(1,21,'other','duplicate',1)"));
        jdbc.update("UPDATE dict_item SET value='renamed' WHERE id=1");jdbc.update("INSERT INTO dict_item(dict_type_id,tenant_id,value,label) VALUES(1,NULL,'orphan','new baseline')");
        assertEquals(1L,jdbc.queryForObject("SELECT baseline_item_id FROM dict_item WHERE id=2",Long.class));assertNull(jdbc.queryForObject("SELECT baseline_item_id FROM dict_item WHERE id=3",Long.class));
        assertEquals("overlay",jdbc.queryForObject("SELECT label FROM dict_item WHERE id=2",String.class));
    }
    @Test void carrierBatchDenialAndMutationAuditFailureRollbackEveryTarget(){
        enableLeafCarriers(false);var kind=com.tiny.platform.accesscontrol.domain.model.CarrierKind.API_ENDPOINT;var service=carriers((tenant,actor,k,action,epoch,before,after)->{});long first=service.create(kind,endpoint("First","/sys/roles")),second=service.create(kind,endpoint("Second","/sys/permissions"));
        carrierDeny("protect-second",kind.action(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),"delete"),kind.resource(false),new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),new PolicyModel.Text(Long.toString(second))));
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.delete(kind,new com.tiny.platform.accesscontrol.adapter.web.dto.CarrierCommands.Batch(List.of(first,second))));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint",Integer.class));assertEquals(2,jdbc.queryForObject("SELECT version_value FROM menu_version",Integer.class));
    }
    @Test void carrierAuditRecordsStableActorAndCannotJoinOuterTransaction(){
        enableLeafCarriers(true);var kind=com.tiny.platform.accesscontrol.domain.model.CarrierKind.UI_ACTION;var mapper=new tools.jackson.databind.ObjectMapper();var service=carriers((tenant,actor,k,action,epoch,before,after)->transactionalAudit.logCarrierMutation(tenant,actor,k.key(),action,mapper.writeValueAsString(after)));
        service.create(kind,button("Audited"));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE event_type='PBAC_MUTATION' AND module='ui-action' AND resource_permission='access:ui-action:create' AND actor_user_id=70007 AND tenant_id=21",Integer.class));
        assertThrows(IllegalStateException.class,()->transactions.execute(tx->service.create(kind,button("Outer"))));
    }
    @Test void carrierMetadataFreshMigrationHasIndependentBindingsAndNoImplicitGrants()throws Exception{leafCarrierMigration(false);}
    @Test void carrierMetadataUpgradeRetiresOnlyOldManagementBindings()throws Exception{leafCarrierMigration(true);}
    private void leafCarrierMigration(boolean existing)throws Exception{
        menuCarrierMigration(false);
        if(existing){
            jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(21,'TENANT','/sys/resources/{id}','GET',1),(21,'TENANT','/sys/resources/runtime/api-access','GET',1),(21,'TENANT','/sys/api-endpoints','GET',1)");
            jdbc.update("INSERT INTO api_endpoint_permission_requirement(api_endpoint_id,requirement_group,permission_id) SELECT id,1,1 FROM api_endpoint WHERE uri IN('/sys/resources/{id}','/sys/resources/runtime/api-access','/sys/api-endpoints')");
        }
        int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);
        for(int attempt=0;attempt<2;attempt++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/345-pbac-leaf-carrier-administration.yaml");migration.afterPropertiesSet();}
        for(String owner:List.of("e.tenant_id IS NULL","e.tenant_id=21"))assertEquals(16,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN permission p ON p.id=e.required_permission_id AND p.tenant_id <=> e.tenant_id WHERE "+owner+" AND (e.uri LIKE '/sys/ui-actions%' OR e.uri LIKE '/sys/api-endpoints%') AND (p.permission_code LIKE 'access:ui-action:%' OR p.permission_code LIKE 'access:api-endpoint:%')",Integer.class));
        assertEquals(32,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement r JOIN api_endpoint e ON e.id=r.api_endpoint_id WHERE e.uri LIKE '/sys/ui-actions%' OR e.uri LIKE '/sys/api-endpoints%'",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri='/sys/resources/{id}'",Integer.class));
        if(existing)assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement r JOIN api_endpoint e ON e.id=r.api_endpoint_id WHERE e.uri='/sys/resources/runtime/api-access'",Integer.class));
        assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }
    @Test void uiProjectionMarksObjectDependentPolicyConditionalAndPreservesBooleanGroups(){
        enableUiProjection(false);long id=projectedButton();
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=active.policies().stream().map(rule->rule.action().equals("access:menu:read")?new PolicyModel.Policy(rule.id(),rule.scope(),rule.action(),rule.resourceType(),rule.effect(),new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"id"),new PolicyModel.Text("42")),rule.obligations()):rule).toList();
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");assertTrue(uiProjection().read("/fixture").items().getFirst().conditional());
        jdbc.update("UPDATE ui_action_permission_requirement SET negated=TRUE WHERE ui_action_id=?",id);assertTrue(uiProjection().read("/fixture").items().isEmpty());
        jdbc.update("DELETE rp FROM role_permission rp JOIN permission p ON p.id=rp.permission_id WHERE p.permission_code='access:menu:read'");assertEquals(1,uiProjection().read("/fixture").items().size());
        carrierDeny("hide-by-group","navigation:ui-action:read","ui-action-navigation",new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"hasNegated"),new PolicyModel.Flag(true)));assertTrue(uiProjection().read("/fixture").items().isEmpty());
    }
    @Test void uiProjectionFreshMigrationAddsIndependentNavigationWithoutGrants()throws Exception{uiProjectionMigration(false);}
    @Test void uiProjectionUpgradeRetiresBothOldRuntimeProbes()throws Exception{uiProjectionMigration(true);}
    private void uiProjectionMigration(boolean existing)throws Exception{
        navigationCarrierMigration(false);
        if(existing){jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(21,'TENANT','/sys/resources/runtime/api-access','GET',1),(21,'TENANT','/sys/resources/runtime/ui-actions','GET',1)");jdbc.update("INSERT INTO api_endpoint_permission_requirement(api_endpoint_id,requirement_group,permission_id) SELECT id,0,1 FROM api_endpoint WHERE uri LIKE '/sys/resources/runtime/%'");}
        int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);
        for(int attempt=0;attempt<2;attempt++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/346-pbac-ui-action-navigation.yaml");migration.afterPropertiesSet();}
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri LIKE '/sys/resources/runtime/%'",Integer.class));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id JOIN permission p ON p.id=r.permission_id AND p.tenant_id <=> e.tenant_id WHERE e.uri='/sys/navigation/ui-actions' AND p.permission_code='navigation:ui-action:read' AND r.requirement_group=0 AND r.negated=FALSE",Integer.class));
        assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }
    private void enableUiProjection(boolean tenant){
        enableLeafCarriers(tenant);enableUiProjectionAuthority(tenant,false);
    }
    private void enableUiProjectionAuthority(boolean tenant,boolean shared){
        jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(250,'navigation:ui-action:read',TRUE,?)",tenant?21:0);
        if(shared)jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(?,250,?)",tenant?70001:1,tenant?21:null);else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(?,250,?)",tenant?70001:1,tenant?21:0);
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        rules.add(new PolicyModel.Policy("ui-navigation",new PolicyModel.Scope(tenant?PolicyModel.ScopeKind.TENANT:PolicyModel.ScopeKind.PLATFORM,tenant?"21":"platform"),"navigation:ui-action:read","ui-action-navigation",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.infrastructure.auth.resource.pbac.PbacUiActionNavigation uiProjection(){return new com.tiny.platform.infrastructure.auth.resource.pbac.PbacUiActionNavigation(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),new tools.jackson.databind.ObjectMapper(),navigation(),decisions::add);}
    private long projectedButton(){
        var service=carriers((tenant,actor,kind,action,epoch,before,after)->{});long id=service.create(com.tiny.platform.accesscontrol.domain.model.CarrierKind.UI_ACTION,button("Projected"));
        long permission=jdbc.queryForObject("SELECT id FROM permission WHERE permission_code='access:menu:read'",Long.class);
        service.requirements(com.tiny.platform.accesscontrol.domain.model.CarrierKind.UI_ACTION,id,new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements("0",List.of(new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements.Requirement(permission,0,false))));return id;
    }
    @Test void uiProjectionUsesCurrentSourcesAndNeverReturnsBusinessAllow(){
        enableUiProjection(false);long id=projectedButton();var projection=uiProjection();var snapshot=projection.read("/fixture");assertEquals(1,snapshot.items().size());assertEquals("view",snapshot.items().getFirst().actionKey());assertEquals(id,snapshot.items().getFirst().id());
        jdbc.update("DELETE rp FROM role_permission rp JOIN permission p ON p.id=rp.permission_id WHERE p.permission_code='access:menu:read'");assertTrue(projection.read("/fixture").items().isEmpty());
        jdbc.update("DELETE FROM role_assignment");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->projection.read("/fixture"));
    }
    @Test void uiProjectionPolicyDenialDoesNotBecomeNegatedPermissionPresence(){
        enableUiProjection(false);long id=projectedButton();carrierDeny("ui-dependency-deny","access:menu:read","menu",new PolicyModel.Constant(true));assertTrue(uiProjection().read("/fixture").items().isEmpty());
        jdbc.update("UPDATE ui_action_permission_requirement SET negated=1 WHERE ui_action_id=?",id);assertTrue(uiProjection().read("/fixture").items().isEmpty());
    }
    @Test void uiProjectionRejectsRequirementDriftAndOuterSnapshot(){
        enableUiProjection(true);long id=projectedButton();var projection=uiProjection();assertEquals(21L,projection.read("/fixture").tenantId());assertThrows(IllegalArgumentException.class,()->projection.read("/fixture?other=1"));
        assertThrows(IllegalStateException.class,()->transactions.execute(tx->projection.read("/fixture")));
        jdbc.update("UPDATE ui_action_permission_requirement SET tenant_id=NULL WHERE ui_action_id=?",id);assertThrows(org.springframework.security.access.AccessDeniedException.class,()->projection.read("/fixture"));
    }
    @Test void uiProjectionFiltersRowsBeforeReturningMetadata(){
        enableUiProjection(false);projectedButton();carrierDeny("hide-ui","navigation:ui-action:read","ui-action-navigation",new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"actionKey"),new PolicyModel.Text("view")));assertTrue(uiProjection().read("/fixture").items().isEmpty());
    }

    private void enableLeafCarriers(boolean tenant) {enableLeafCarriers(tenant,false);}
    private void enableLeafCarriers(boolean tenant,boolean shared) {
        if(!shared)enableMenuAdministration(tenant);
        jdbc.execute("CREATE TABLE ui_action_function_reference(source_ui_action_id BIGINT PRIMARY KEY,"
                +"target_ui_action_id BIGINT NOT NULL,owner_scope_id BIGINT NOT NULL,INDEX(target_ui_action_id)) ENGINE=InnoDB");
        jdbc.execute("ALTER TABLE ui_action MODIFY id BIGINT NOT NULL AUTO_INCREMENT,ADD resource_level VARCHAR(16) NOT NULL,ADD name VARCHAR(100) NOT NULL,ADD title VARCHAR(100) NOT NULL,ADD action_key VARCHAR(100) NOT NULL,ADD page_path VARCHAR(200) NOT NULL,ADD sort INT NOT NULL DEFAULT 0,ADD enabled BOOLEAN NOT NULL DEFAULT TRUE,ADD permission VARCHAR(128) NOT NULL DEFAULT '',ADD required_permission_id BIGINT,ADD requirements_revision BIGINT NOT NULL DEFAULT 0,ADD created_at DATETIME(6),ADD updated_at DATETIME(6),ADD created_by BIGINT,ADD updated_by BIGINT");
        jdbc.execute("ALTER TABLE api_endpoint MODIFY id BIGINT NOT NULL AUTO_INCREMENT,ADD resource_level VARCHAR(16) NOT NULL,ADD name VARCHAR(100) NOT NULL,ADD title VARCHAR(100) NOT NULL,ADD uri VARCHAR(200) NOT NULL,ADD method VARCHAR(10) NOT NULL,ADD enabled BOOLEAN NOT NULL DEFAULT TRUE,ADD permission VARCHAR(128) NOT NULL DEFAULT '',ADD required_permission_id BIGINT,ADD requirements_revision BIGINT NOT NULL DEFAULT 0,ADD created_at DATETIME(6),ADD updated_at DATETIME(6),ADD created_by BIGINT,ADD updated_by BIGINT");
        for(String table:List.of("ui_action","api_endpoint"))jdbc.execute("CREATE TABLE "+table+"_permission_requirement(id BIGINT PRIMARY KEY AUTO_INCREMENT,tenant_id BIGINT,"+table+"_id BIGINT NOT NULL,requirement_group INT NOT NULL,sort_order INT NOT NULL,permission_id BIGINT NOT NULL,negated BOOLEAN NOT NULL,created_at DATETIME(6),updated_at DATETIME(6),created_by BIGINT,updated_by BIGINT)");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());int id=200;
        for(var operation:ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("api-endpoint.batch-delete","api-endpoint.create","api-endpoint.delete","api-endpoint.edit","api-endpoint.edit-read","api-endpoint.list","api-endpoint.requirements.change","api-endpoint.requirements.view","api-endpoint.view","ui-action.batch-delete","ui-action.create","ui-action.delete","ui-action.edit","ui-action.edit-read","ui-action.list","ui-action.requirements.change","ui-action.requirements.view","ui-action.view")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()){
            jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(?,?,TRUE,?)",id,operation.action(),tenant?21:0);if(shared)jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(?,?,?)",tenant?70001:1,id++,tenant?21:null);else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(?,?,?)",tenant?70001:1,id++,tenant?21:0);
            rules.add(new PolicyModel.Policy("carrier-"+id,new PolicyModel.Scope(tenant?PolicyModel.ScopeKind.TENANT:PolicyModel.ScopeKind.PLATFORM,tenant?"21":"platform"),operation.action(),operation.resourceType(),PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        }
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.infrastructure.auth.resource.pbac.PbacCarrierAdministration carriers(com.tiny.platform.infrastructure.auth.resource.pbac.PbacCarrierAdministration.MutationAudit audit){
        return new com.tiny.platform.infrastructure.auth.resource.pbac.PbacCarrierAdministration(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),new tools.jackson.databind.ObjectMapper(),decisions::add,audit,(tenant,actor,reason)->jdbc.update("UPDATE menu_version SET version_value=version_value+1 WHERE id=1"),CarrierHttpOwnershipFixture.ownership());
    }
    private com.tiny.platform.accesscontrol.adapter.web.dto.CarrierCommands.ApiEndpoint endpoint(String name,String uri){return new com.tiny.platform.accesscontrol.adapter.web.dto.CarrierCommands.ApiEndpoint(name,name,uri,"GET",true);}
    private com.tiny.platform.accesscontrol.adapter.web.dto.CarrierCommands.UiAction button(String name){return new com.tiny.platform.accesscontrol.adapter.web.dto.CarrierCommands.UiAction(name,name,"view","/fixture","UI_ACTION",null,null,0,true);}
    private void carrierDeny(String id,String action,String resource,PolicyModel.Condition condition){menuDeny(id,action,resource,condition);}
    @Test void carrierNamespaceIdentityNeverCrossesIntoAnotherCarrierOrRoleGrants(){
        enableLeafCarriers(false);var service=carriers((tenant,actor,kind,action,epoch,before,after)->{});var ui=com.tiny.platform.accesscontrol.domain.model.CarrierKind.UI_ACTION;var api=com.tiny.platform.accesscontrol.domain.model.CarrierKind.API_ENDPOINT;
        long button=service.create(ui,button("Button")),endpoint=service.create(api,endpoint("Endpoint","/sys/roles"));assertEquals(button,endpoint);
        int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);service.delete(ui,button);
        assertEquals("Endpoint",service.detail(api,endpoint).name());assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
        assertThrows(IllegalArgumentException.class,()->service.create(ui,endpoint("Wrong","/wrong")));
    }
    @Test void carrierQueryAppliesPoliciesBeforeLimitAndSeparatesDetailCapability(){
        enableLeafCarriers(false);var service=carriers((tenant,actor,kind,action,epoch,before,after)->{});var kind=com.tiny.platform.accesscontrol.domain.model.CarrierKind.API_ENDPOINT;
        service.create(kind,endpoint("Hidden","/sys/roles"));long visible=service.create(kind,endpoint("Visible","/sys/permissions"));
        carrierDeny("hide-carrier",kind.action(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),"list"),kind.resource(false),new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("name"))),new PolicyModel.Text("Hidden")));
        assertEquals(List.of(visible),service.list(kind,new com.tiny.platform.accesscontrol.adapter.web.dto.CarrierCommands.Query(null,null,1,0,null)).stream().map(com.tiny.platform.accesscontrol.adapter.web.dto.CarrierView::id).toList());
        jdbc.update("DELETE FROM role_permission WHERE permission_id IN(SELECT id FROM permission WHERE permission_code=?)",kind.action(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),"view"));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.detail(kind,visible));
    }
    @Test void carrierProposedIdentityAndAuditFailureRollbackDefinitionAndVersion(){
        enableLeafCarriers(false);var kind=com.tiny.platform.accesscontrol.domain.model.CarrierKind.API_ENDPOINT;var service=carriers((tenant,actor,k,action,epoch,before,after)->{});long id=service.create(kind,endpoint("Original","/sys/roles"));
        carrierDeny("protect-uri",kind.action(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),"edit"),kind.resource(false),new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("proposedUri"))),new PolicyModel.Text("/sys/permissions")));
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.update(kind,id,endpoint("Changed","/sys/permissions")));
        var failing=carriers((tenant,actor,k,action,epoch,before,after)->{throw new IllegalStateException("audit down");});assertThrows(IllegalStateException.class,()->failing.update(kind,id,endpoint("Changed","/sys/menus")));
        assertEquals("Original",service.detail(kind,id).name());assertEquals(1,jdbc.queryForObject("SELECT version_value FROM menu_version",Integer.class));
    }
    @Test void carrierRequirementChangePreservesGroupsAndRequiresSeparateDeletionAuthority(){
        enableLeafCarriers(false);var kind=com.tiny.platform.accesscontrol.domain.model.CarrierKind.API_ENDPOINT;var service=carriers((tenant,actor,k,action,epoch,before,after)->{});long id=service.create(kind,endpoint("Bound","/sys/roles"));long permission=jdbc.queryForObject("SELECT id FROM permission WHERE permission_code='access:menu:read'",Long.class);
        var binding=new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements("0",List.of(new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements.Requirement(permission,3,true)));service.requirements(kind,id,binding);assertEquals("Fixture permission",service.requirements(kind,id).values().getFirst().permissionName());assertEquals("access:menu:read",service.requirements(kind,id).values().getFirst().permissionCode());assertEquals(binding.values(),service.requirements(kind,id).values().stream().map(v->new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements.Requirement(v.requiredPermissionId(),v.group(),v.negated())).toList());
        jdbc.update("DELETE FROM role_permission WHERE permission_id IN(SELECT id FROM permission WHERE permission_code=?)",kind.requirementAction(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),"change"));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.delete(kind,id));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint",Integer.class));assertEquals(binding.values(),service.requirements(kind,id).values().stream().map(v->new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements.Requirement(v.requiredPermissionId(),v.group(),v.negated())).toList());
        service.update(kind,id,endpoint("Renamed","/sys/permissions"));assertEquals(binding.values(),service.requirements(kind,id).values().stream().map(v->new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements.Requirement(v.requiredPermissionId(),v.group(),v.negated())).toList());
    }
    @Test void carrierRequirementAtomDenialCannotPartiallyReplaceBindings(){
        enableLeafCarriers(false);var kind=com.tiny.platform.accesscontrol.domain.model.CarrierKind.UI_ACTION;var service=carriers((tenant,actor,k,action,epoch,before,after)->{});long id=service.create(kind,button("Bound"));long permission=jdbc.queryForObject("SELECT id FROM permission WHERE permission_code='access:menu:read'",Long.class);
        var initial=new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements("0",List.of(new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements.Requirement(permission,0,false)));service.requirements(kind,id,initial);
        carrierDeny("no-negation",kind.requirementAction(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),"change"),kind.resource(true),new PolicyModel.All(List.of(new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("projectionKind"))),new PolicyModel.Text("REQUIREMENT")),new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("proposedNegated"))),new PolicyModel.Flag(true)))));
        service.requirements(kind,id,new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements("1",initial.values()));
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.requirements(kind,id,new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements("0",List.of(new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements.Requirement(permission,2,true)))));assertEquals(initial.values(),service.requirements(kind,id).values().stream().map(v->new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements.Requirement(v.requiredPermissionId(),v.group(),v.negated())).toList());
    }
    @Test void carrierTenantOwnershipSourceExpiryAndEquivalentUriAreFailClosed(){
        enableLeafCarriers(true);var kind=com.tiny.platform.accesscontrol.domain.model.CarrierKind.API_ENDPOINT;var service=carriers((tenant,actor,k,action,epoch,before,after)->{});long id=service.create(kind,endpoint("Own","/sys/roles/{id}"));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.create(kind,endpoint("Alias","/sys/roles/{other}")));
        TenantContext.setActiveTenantId(22L);TenantContext.setActiveScopeId(22L);assertThrows(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected.class,()->service.detail(kind,id));TenantContext.setActiveTenantId(21L);TenantContext.setActiveScopeId(21L);
        jdbc.update("UPDATE role_assignment SET end_time=? WHERE id=70001",java.sql.Timestamp.from(clock.instant().plusSeconds(1)));clock.advanceMillis(2000);assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.delete(kind,id));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint",Integer.class));
    }
    private void enableMenuNavigation(boolean tenant) {enableMenuNavigation(tenant,false);}
    private void enableMenuNavigation(boolean tenant,boolean shared) {
        jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(880,'navigation:menu:read',TRUE,?)",tenant?21:0);
        if(shared)jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(?,880,?)",tenant?70001:1,tenant?21:null);
        else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(?,880,?)",tenant?70001:1,tenant?21:0);
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        rules.add(new PolicyModel.Policy("navigation",new PolicyModel.Scope(tenant?PolicyModel.ScopeKind.TENANT:PolicyModel.ScopeKind.PLATFORM,tenant?"21":"platform"),"navigation:menu:read","menu-navigation",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.infrastructure.menu.pbac.PbacMenuNavigation navigation() {
        return new com.tiny.platform.infrastructure.menu.pbac.PbacMenuNavigation(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),new tools.jackson.databind.ObjectMapper(),decisions::add);
    }
    @Test void navigationNaturalSourceExpiryRejectsUnchangedClientEtag() {
        enableMenuAdministration(false);enableMenuNavigation(false);menus((tenant,actor,action,epoch,before,after)->{}).create(menuCommand("EXPIRING",null));
        var runtime=new com.tiny.platform.application.controller.menu.runtime.MenuRuntimeTreeService(navigation(),
            (tenant,scope,id)->"constant-menu-version",new com.tiny.platform.core.oauth.security.DefaultAuthenticationResponseContext(mock(com.tiny.platform.core.oauth.security.PermissionVersionService.class)),new tools.jackson.databind.ObjectMapper());
        var auth=SecurityContextHolder.getContext().getAuthentication();var first=runtime.loadRuntimeTree(auth,null);
        assertTrue(runtime.loadRuntimeTree(auth,first.etag()).notModified());
        jdbc.update("UPDATE role_assignment SET end_time=? WHERE id=1",java.sql.Timestamp.from(clock.instant().plusSeconds(1)));
        clock.advanceMillis(2000);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->runtime.loadRuntimeTree(auth,first.etag()));
    }
    @Test void navigationDependencyFutureStartAndExpiryChangeProjectionWithoutVersionBump() {
        enableMenuAdministration(false);enableMenuNavigation(false);var menus=menus((tenant,actor,action,epoch,before,after)->{});
        long id=menus.create(menuCommand("TIMED",null));long permission=jdbc.queryForObject("SELECT id FROM permission WHERE permission_code='access:menu:read'",Long.class);
        menus.requirements(id,new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements("0",List.of(new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements.Requirement(permission,0,false))));
        jdbc.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=?",permission);
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(2,?,0)",permission);
        jdbc.update("INSERT INTO role_assignment(id,principal_type,principal_id,role_id,scope_type,status,start_time,end_time,granted_at,updated_at) VALUES(2,'USER',7,2,'PLATFORM','ACTIVE',?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",java.sql.Timestamp.from(clock.instant().plusSeconds(1)),java.sql.Timestamp.from(clock.instant().plusSeconds(3)));
        var runtime=new com.tiny.platform.application.controller.menu.runtime.MenuRuntimeTreeService(navigation(),
            (tenant,scope,owner)->"constant-menu-version",new com.tiny.platform.core.oauth.security.DefaultAuthenticationResponseContext(mock(com.tiny.platform.core.oauth.security.PermissionVersionService.class)),new tools.jackson.databind.ObjectMapper());
        var auth=SecurityContextHolder.getContext().getAuthentication();var first=runtime.loadRuntimeTree(auth,null);assertTrue(first.menus().isEmpty());
        clock.advanceMillis(2000);var active=runtime.loadRuntimeTree(auth,first.etag());assertFalse(active.notModified());assertEquals(1,active.menus().size());
        clock.advanceMillis(2000);var expired=runtime.loadRuntimeTree(auth,active.etag());assertFalse(expired.notModified());assertTrue(expired.menus().isEmpty());
    }
    @Test void navigationRequiresIndependentCurrentSourceAndOwnRowPolicy() {
        enableMenuAdministration(false);var menus=menus((tenant,actor,action,epoch,before,after)->{});menus.create(menuCommand("VISIBLE",null));menus.create(menuCommand("HIDDEN",null));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->navigation().read());
        enableMenuNavigation(false);
        menuDeny("hide-navigation","navigation:menu:read","menu-navigation",new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("name"))),new PolicyModel.Text("HIDDEN")));
        assertEquals(List.of("VISIBLE"),navigation().read().menus().stream().map(com.tiny.platform.accesscontrol.adapter.web.dto.MenuView::name).toList());
        jdbc.update("DELETE FROM role_permission WHERE permission_id=880");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->navigation().read());
    }
    @Test void navigationRecomputesPositiveAndNegatedDependenciesWithoutTreatingPolicyDenialAsNoSource() {
        enableMenuAdministration(false);enableMenuNavigation(false);var menus=menus((tenant,actor,action,epoch,before,after)->{});
        long positive=menus.create(menuCommand("POSITIVE",null)),negative=menus.create(menuCommand("NEGATIVE",null));
        long permission=jdbc.queryForObject("SELECT id FROM permission WHERE permission_code='access:menu:read'",Long.class);
        menus.requirements(positive,new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements("0",List.of(new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements.Requirement(permission,0,false))));
        menus.requirements(negative,new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements("0",List.of(new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements.Requirement(permission,0,true))));
        assertEquals(List.of("POSITIVE"),navigation().read().menus().stream().map(com.tiny.platform.accesscontrol.adapter.web.dto.MenuView::name).toList());
        writer.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=?",permission);
        assertEquals(List.of("NEGATIVE"),navigation().read().menus().stream().map(com.tiny.platform.accesscontrol.adapter.web.dto.MenuView::name).toList());
        writer.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(1,?,0)",permission);
        menuDeny("deny-dependency","access:menu:read","menu",new PolicyModel.Constant(true));
        assertTrue(navigation().read().menus().isEmpty());
    }
    @Test void navigationConditionalDependencyDoesNotAuthorizeTheActualBusinessObject() {
        enableMenuAdministration(false);enableMenuNavigation(false);var menus=menus((tenant,actor,action,epoch,before,after)->{});
        long id=menus.create(menuCommand("CONDITIONAL",null));long permission=jdbc.queryForObject("SELECT id FROM permission WHERE permission_code='access:menu:read'",Long.class);
        menus.requirements(id,new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements("0",List.of(new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements.Requirement(permission,0,false))));
        menuDeny("object-denied","access:menu:read","menu",new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("name"))),new PolicyModel.Text("CONDITIONAL")));
        assertEquals(1,navigation().read().menus().size());assertFalse(menus.nameExists("CONDITIONAL",null));
    }
    @Test void navigationRejectsMissingRequirementMetadataAndUnregisteredNegatedDependencies() {
        enableMenuAdministration(true);enableMenuNavigation(true);var menus=menus((tenant,actor,action,epoch,before,after)->{});long id=menus.create(menuCommand("METADATA",null));
        jdbc.update("UPDATE menu SET required_permission_id=1 WHERE id=?",id);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->navigation().read());
        jdbc.update("UPDATE menu SET required_permission_id=NULL WHERE id=?",id);
        jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(881,'unregistered:menu:read',TRUE,21)");
        jdbc.update("INSERT INTO menu_permission_requirement(tenant_id,menu_id,requirement_group,sort_order,permission_id,negated) VALUES(21,?,0,1,881,TRUE)",id);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->navigation().read());
    }
    private void enableMenuAdministration(boolean tenant) {enableMenuAdministration(tenant,false);}
    private void enableMenuAdministration(boolean tenant,boolean shared) {
        var menuModules = new SpringLiquibase();
        menuModules.setDataSource(source);
        menuModules.setChangeLog("classpath:db/changelog/610-tenant-user-management-module.yaml");
        assertDoesNotThrow(menuModules::afterPropertiesSet);
        jdbc.execute("CREATE TABLE menu(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT,resource_level VARCHAR(16) NOT NULL,name VARCHAR(100) NOT NULL,title VARCHAR(100) NOT NULL,path VARCHAR(200) NOT NULL,icon VARCHAR(200) NOT NULL,show_icon BOOLEAN NOT NULL,sort INT NOT NULL,component VARCHAR(200) NOT NULL,redirect VARCHAR(200) NOT NULL,hidden BOOLEAN NOT NULL,keep_alive BOOLEAN NOT NULL,permission VARCHAR(128),required_permission_id BIGINT,requirements_revision BIGINT NOT NULL DEFAULT 0,type INT NOT NULL,presentation VARCHAR(8) NOT NULL DEFAULT 'PAGE',parent_id BIGINT,content_page_id BIGINT,enabled BOOLEAN NOT NULL,created_at DATETIME(6),created_by BIGINT,updated_at DATETIME(6),updated_by BIGINT,KEY owner(tenant_id,id)) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE menu_permission_requirement(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT,menu_id BIGINT NOT NULL,requirement_group INT NOT NULL,sort_order INT NOT NULL,permission_id BIGINT NOT NULL,negated BOOLEAN NOT NULL,created_at DATETIME(6),created_by BIGINT,updated_at DATETIME(6),updated_by BIGINT,FOREIGN KEY(menu_id) REFERENCES menu(id) ON DELETE CASCADE) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE ui_action(id BIGINT PRIMARY KEY,tenant_id BIGINT,parent_menu_id BIGINT) ENGINE=InnoDB");jdbc.execute("CREATE TABLE api_endpoint(id BIGINT PRIMARY KEY,tenant_id BIGINT) ENGINE=InnoDB");jdbc.execute("CREATE TABLE menu_version(id INT PRIMARY KEY,version_value BIGINT NOT NULL)");jdbc.update("INSERT INTO menu_version VALUES(1,0)");
        if(tenant)enableRoleMembers(false);var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());int id=110;
        for(var operation:ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("menu.carrier.api-dependents","menu.carrier.batch-delete","menu.carrier.check-name","menu.carrier.check-url","menu.carrier.create","menu.carrier.delete","menu.carrier.list","menu.carrier.parent","menu.carrier.sort","menu.carrier.tree-all","menu.carrier.update","menu.carrier.edit-read","menu.requirement.change","menu.requirement.read")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()) {jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(?,?,TRUE,?)",id,operation.action(),tenant?21:0);if(shared)jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(?,?,?)",tenant?70001:1,id++,tenant?21:null);else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(?,?,?)",tenant?70001:1,id++,tenant?21:0);rules.add(new PolicyModel.Policy("menu-"+id,new PolicyModel.Scope(tenant?PolicyModel.ScopeKind.TENANT:PolicyModel.ScopeKind.PLATFORM,tenant?"21":"platform"),operation.action(),operation.resourceType(),PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));}
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.infrastructure.menu.pbac.PbacMenuAdministration menus(com.tiny.platform.infrastructure.menu.pbac.PbacMenuAdministration.MutationAudit audit) {
        return new com.tiny.platform.infrastructure.menu.pbac.PbacMenuAdministration(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),new tools.jackson.databind.ObjectMapper(),decisions::add,audit,(tenant,actor,reason)->jdbc.update("UPDATE menu_version SET version_value=version_value+1 WHERE id=1"),carriers((tenant,actor,kind,action,epoch,before,after)->{}));
    }
    private com.tiny.platform.accesscontrol.adapter.web.dto.MenuCommands.Mutation menuCommand(String name,Long parent) {
        return new com.tiny.platform.accesscontrol.adapter.web.dto.MenuCommands.Mutation(new com.tiny.platform.accesscontrol.adapter.web.dto.MenuCommands.Definition(name,name,"/"+name,"",true,0,"","",false,false,1,parent,true));
    }
    private void menuDeny(String id,String action,String resource,PolicyModel.Condition condition) {
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());rules.add(new PolicyModel.Policy(id,new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),action,resource,PolicyModel.Effect.DENY,condition,Set.of()));policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    @Test void menuPolicyFiltersBeforePaginationAndExistenceChecks() {
        enableMenuAdministration(false);var service=menus((tenant,actor,action,epoch,before,after)->{});service.create(menuCommand("HIDDEN",null));long visible=service.create(menuCommand("VISIBLE",null));
        menuDeny("hide-menu","access:menu:read","menu",new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("name"))),new PolicyModel.Text("HIDDEN")));
        assertEquals(visible,service.list(new com.tiny.platform.accesscontrol.adapter.web.dto.MenuQuery(null,null,null,null,null,1,0)).getFirst().id());assertTrue(service.list(new com.tiny.platform.accesscontrol.adapter.web.dto.MenuQuery(null,null,null,null,null,1,1)).isEmpty());assertFalse(service.nameExists("HIDDEN",null));assertEquals(1,service.treeAll().size());
    }
    @Test void menuHierarchyListsRootsAndDoesNotDiscloseDeniedChildrenInLeafFlag() {
        enableMenuAdministration(false);var service=menus((tenant,actor,action,epoch,before,after)->{});
        long root=service.create(menuCommand("ROOT",null));service.create(menuCommand("CHILD",root));
        var query=new com.tiny.platform.accesscontrol.adapter.web.dto.MenuQuery(null,null,null,null,null,10,0);
        assertEquals(1,service.list(query).size());assertFalse(service.list(query).getFirst().leaf());
        assertEquals(1,service.children(root).size());
        menuDeny("hide-child","access:menu:read","menu",new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("name"))),new PolicyModel.Text("CHILD")));
        assertTrue(service.list(query).getFirst().leaf());assertTrue(service.children(root).isEmpty());assertTrue(service.treeAll().getFirst().children().isEmpty());
    }
    @Test void menuRecursiveDeletionIsAtomicAndDoesNotCrossCarrierNamespaces() {
        enableMenuAdministration(false);var service=menus((tenant,actor,action,epoch,before,after)->{});long root=service.create(menuCommand("ROOT",null));long child=service.create(menuCommand("CHILD",root));jdbc.update("INSERT INTO ui_action VALUES(?,NULL,NULL)",root);jdbc.update("INSERT INTO api_endpoint VALUES(?,NULL)",child);
        menuDeny("protect-child","access:menu:delete","menu",new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),new PolicyModel.Text(Long.toString(child))));assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.delete(root));assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM menu",Integer.class));assertEquals(2,jdbc.queryForObject("SELECT version_value FROM menu_version",Integer.class));
        var active=transactions.execute(tx->policies.readActiveForExecution());policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,active.policies().stream().filter(policy->!policy.id().equals("protect-child")).toList(),active.platformConstraints()),"fixture-publisher");int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);service.delete(root);assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM menu",Integer.class));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM ui_action",Integer.class));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint",Integer.class));assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }
    @Test void menuRequirementMutationIsIndependentAndCannotBeBypassedByRenameOrDelete() {
        enableMenuAdministration(false);var service=menus((tenant,actor,action,epoch,before,after)->{});long id=service.create(menuCommand("PROTECTED",null));long permission=jdbc.queryForObject("SELECT id FROM permission WHERE permission_code='access:menu:read'",Long.class);var desired=new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements("0",List.of(new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements.Requirement(permission,0,false)));service.requirements(id,desired);assertEquals("Fixture permission",service.requirements(id).values().getFirst().permissionName());assertEquals("access:menu:read",service.requirements(id).values().getFirst().permissionCode());
        menuDeny("protect-requirements","access:menu:requirements:change","menu-requirement",new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("name"))),new PolicyModel.Text("PROTECTED")));
        var command=menuCommand("RENAMED",null);
        var clear=new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements(service.requirements(id).revision(),List.of());
        var mapper=new tools.jackson.databind.ObjectMapper();
        var injected=mapper.writeValueAsString(Map.of("definition",command.definition(),"requirements",clear));
        // A definition command cannot smuggle a requirements replacement; the dedicated write still executes its own PEP.
        assertThrows(RuntimeException.class,()->mapper.readValue(injected,com.tiny.platform.accesscontrol.adapter.web.dto.MenuCommands.Mutation.class));
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.requirements(id,clear));assertEquals("PROTECTED",jdbc.queryForObject("SELECT name FROM menu WHERE id=?",String.class,id));assertEquals(1,service.requirements(id).values().size());assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.delete(id));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM menu",Integer.class));assertEquals(2,jdbc.queryForObject("SELECT version_value FROM menu_version",Integer.class));
        jdbc.update("DELETE FROM role_permission WHERE permission_id IN(SELECT id FROM permission WHERE permission_code='access:menu:requirements:read')");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.requirements(id));assertEquals(1,service.list(new com.tiny.platform.accesscontrol.adapter.web.dto.MenuQuery(null,null,null,null,null,null,null)).size());
    }
    @Test void menuAuditFailureAndRevocationRollbackWritesAndVersion() {
        enableMenuAdministration(false);var service=menus((tenant,actor,action,epoch,before,after)->{});long id=service.create(menuCommand("ORIGINAL",null));var failing=menus((tenant,actor,action,epoch,before,after)->{throw new IllegalStateException("audit unavailable");});assertThrows(IllegalStateException.class,()->failing.update(id,menuCommand("CHANGED",null)));assertEquals("ORIGINAL",jdbc.queryForObject("SELECT name FROM menu",String.class));assertEquals(1,jdbc.queryForObject("SELECT version_value FROM menu_version",Integer.class));writer.update("UPDATE role_assignment SET status='REVOKED' WHERE id=1");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.delete(id));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM menu",Integer.class));
    }
    @Test void menuTenantOwnerCycleAndRelatedActionGuardsFailClosed() {
        enableMenuAdministration(true);var service=menus((tenant,actor,action,epoch,before,after)->{});long root=service.create(menuCommand("ROOT",null));long child=service.create(menuCommand("CHILD",root));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.update(root,menuCommand("ROOT",child)));jdbc.update("INSERT INTO ui_action VALUES(999,21,?)",child);assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.delete(root));assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM menu",Integer.class));TenantContext.setActiveTenantId(22L);TenantContext.setActiveScopeId(22L);assertThrows(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected.class,()->service.treeAll());
    }
    @Test void menuRequirementAtomPolicyDistinguishesCollectionAndNegation() {
        enableMenuAdministration(false);var service=menus((tenant,actor,action,epoch,before,after)->{});long id=service.create(menuCommand("ATOMS",null));long permission=jdbc.queryForObject("SELECT id FROM permission WHERE permission_code='access:menu:read'",Long.class);
        menuDeny("no-negation","access:menu:requirements:change","menu-requirement",new PolicyModel.All(List.of(new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("projectionKind"))),new PolicyModel.Text("REQUIREMENT")),new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("proposedNegated"))),new PolicyModel.Flag(true)))));
        service.requirements(id,new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements("0",List.of(new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements.Requirement(permission,0,false))));
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.requirements(id,new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements("0",List.of(new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements.Requirement(permission,0,true)))));assertFalse(service.requirements(id).values().getFirst().negated());assertEquals(2,jdbc.queryForObject("SELECT version_value FROM menu_version",Integer.class));
    }
    @Test void menuMutationAuditKeepsStableActorAndRejectsOuterTransaction() {
        enableMenuAdministration(true);
        var mapper = new tools.jackson.databind.ObjectMapper();
        var service = menus((tenant,actor,action,epoch,before,after) ->
            transactionalAudit.logMenuMutation(tenant,actor,action,mapper.writeValueAsString(after)));
        long id = service.create(menuCommand("AUDITED",null));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE event_type='PBAC_MUTATION' AND module='menu' AND actor_user_id=70007 AND tenant_id=21 AND resource_permission='access:menu:create'",Integer.class));
        assertThrows(RuntimeException.class,() -> transactions.execute(tx -> { service.delete(id); return null; }));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM menu",Integer.class));
        assertThrows(org.springframework.transaction.IllegalTransactionStateException.class,() -> transactionalAudit.logMenuMutation(21L,70007,"access:menu:update","{}"));
    }
    @Test void menuRequirementReadDeniesWholeSetAndCannotAttachCrossOwnerPermission() {
        enableMenuAdministration(false);var service=menus((tenant,actor,action,epoch,before,after)->{});
        long id=service.create(menuCommand("BINDINGS",null));
        long permission=jdbc.queryForObject("SELECT id FROM permission WHERE permission_code='access:menu:read'",Long.class);
        var atom=new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements.Requirement(permission,0,false);
        service.requirements(id,new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements("0",List.of(atom)));
        jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(999,'access:menu:read',TRUE,22)");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.requirements(id,new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements("0",List.of(new com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements.Requirement(999,0,false)))));
        menuDeny("hide-one-binding","access:menu:requirements:read","menu-requirement",new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("projectionKind"))),new PolicyModel.Text("REQUIREMENT")));
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.requirements(id));
        assertEquals(permission,jdbc.queryForObject("SELECT permission_id FROM menu_permission_requirement",Long.class));
        assertEquals(2,jdbc.queryForObject("SELECT version_value FROM menu_version",Integer.class));
    }
    @Test void numberingGrpcResetAfterAdmissionBeforeNativeSourceFenceIsUnauthenticated()throws Exception {
        enableBusinessFlow(false);nativeQueryProfiles();var original=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();
        var key=new com.nimbusds.jose.jwk.gen.RSAKeyGenerator(2048).keyID("owned-barrier-key").generate();var encoder=new org.springframework.security.oauth2.jwt.NimbusJwtEncoder(new com.nimbusds.jose.jwk.source.ImmutableJWKSet<>(new com.nimbusds.jose.jwk.JWKSet(key)));
        var decoder=org.springframework.security.oauth2.jwt.NimbusJwtDecoder.withPublicKey(key.toRSAPublicKey()).build();var timestamp=new org.springframework.security.oauth2.jwt.JwtTimestampValidator(java.time.Duration.ZERO);timestamp.setClock(clock);decoder.setJwtValidator(new org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator<>(timestamp,new org.springframework.security.oauth2.jwt.JwtIssuerValidator("https://owned-grpc.example")));
        var admitted=new java.util.concurrent.CountDownLatch(1);var proceed=new java.util.concurrent.CountDownLatch(1);
        var barrier=new io.grpc.ServerInterceptor(){public <Q,R>io.grpc.ServerCall.Listener<Q> interceptCall(io.grpc.ServerCall<Q,R> call,io.grpc.Metadata headers,io.grpc.ServerCallHandler<Q,R> next){return new io.grpc.ForwardingServerCallListener.SimpleForwardingServerCallListener<>(next.startCall(call,headers)){
            public void onHalfClose(){assertNotNull(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current());admitted.countDown();try{if(!proceed.await(5,java.util.concurrent.TimeUnit.SECONDS))throw new IllegalStateException("Reset barrier timed out");}catch(InterruptedException failure){Thread.currentThread().interrupt();throw new IllegalStateException(failure);}super.onHalfClose();}
        };}};
        var service=new com.tiny.platform.numbering.grpc.server.GrpcNumberingService(allocationCommands(mutation->{}),businessFlow(mutation->{}),regulatory(mutation->{}));
        var production=new com.tiny.platform.numbering.grpc.server.NumberingGrpcAuthenticationInterceptor(decoder,new com.tiny.platform.core.oauth.security.pbac.JdbcNumberingGrpcCredentialAdmission(source,clock,"https://owned-grpc.example",new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcCredentialAuthenticationAcceptance(source,clock,java.time.ZoneId.of("Asia/Shanghai")),new com.tiny.platform.accesscontrol.spring.pbac.NativeOriginalAuthenticationRiskProvider(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcOriginalCredentialTransactionFence(source,clock,java.time.ZoneId.of("Asia/Shanghai")),clock)));
        var server=io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder.forPort(0).addService(io.grpc.ServerInterceptors.intercept(service,barrier,production)).build().start();var channel=io.grpc.ManagedChannelBuilder.forAddress("127.0.0.1",server.getPort()).usePlaintext().build();
        String token=grpcSignedToken(encoder,original,21L,"TENANT",21L,"https://owned-grpc.example");
        try(var pool=java.util.concurrent.Executors.newSingleThreadExecutor()){
            var result=pool.submit(()->grpcStub(channel,token).registerExternalNumber(com.tiny.platform.numbering.grpc.v1.RegisterExternalNumberRequest.newBuilder().setAggregateType("invoice").setAggregateId("barrier-invoice").setExternalSystem("external").setExternalType("bill").setExternalNumber("MUST-NOT-COMMIT").setRequestId("grpc-reset-barrier").build()));
            assertTrue(admitted.await(5,java.util.concurrent.TimeUnit.SECONDS));jdbc.update("UPDATE user_token_security_state SET token_version=token_version+1 WHERE user_id=70007 AND scope_type='GLOBAL'");proceed.countDown();
            var failure=assertThrows(java.util.concurrent.ExecutionException.class,()->result.get(5,java.util.concurrent.TimeUnit.SECONDS));assertInstanceOf(io.grpc.StatusRuntimeException.class,failure.getCause());assertEquals(io.grpc.Status.Code.UNAUTHENTICATED,((io.grpc.StatusRuntimeException)failure.getCause()).getStatus().getCode());
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM numbering_external_identifier",Integer.class));
        }finally{proceed.countDown();channel.shutdownNow().awaitTermination(5,java.util.concurrent.TimeUnit.SECONDS);server.shutdownNow().awaitTermination(5,java.util.concurrent.TimeUnit.SECONDS);}
    }

    @Test void numberingGrpcProductionJwtNativePdpStrongResetAndTenantIsolation()throws Exception {
        enableBusinessFlow(false);nativeQueryProfiles();
        var original=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();
        var key=new com.nimbusds.jose.jwk.gen.RSAKeyGenerator(2048).keyID("owned-grpc-key").generate();
        var encoder=new org.springframework.security.oauth2.jwt.NimbusJwtEncoder(new com.nimbusds.jose.jwk.source.ImmutableJWKSet<>(new com.nimbusds.jose.jwk.JWKSet(key)));
        var decoder=org.springframework.security.oauth2.jwt.NimbusJwtDecoder.withPublicKey(key.toRSAPublicKey()).build();
        var timestamp=new org.springframework.security.oauth2.jwt.JwtTimestampValidator(java.time.Duration.ZERO);timestamp.setClock(clock);
        decoder.setJwtValidator(new org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator<>(timestamp,new org.springframework.security.oauth2.jwt.JwtIssuerValidator("https://owned-grpc.example")));
        var admission=new com.tiny.platform.core.oauth.security.pbac.JdbcNumberingGrpcCredentialAdmission(source,clock,"https://owned-grpc.example",new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcCredentialAuthenticationAcceptance(source,clock,java.time.ZoneId.of("Asia/Shanghai")),new com.tiny.platform.accesscontrol.spring.pbac.NativeOriginalAuthenticationRiskProvider(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcOriginalCredentialTransactionFence(source,clock,java.time.ZoneId.of("Asia/Shanghai")),clock));
        var service=new com.tiny.platform.numbering.grpc.server.GrpcNumberingService(allocationCommands(mutation->{}),businessFlow(mutation->{}),regulatory(mutation->{}));
        var interceptor=new com.tiny.platform.numbering.grpc.server.NumberingGrpcAuthenticationInterceptor(decoder,admission);
        var server=io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder.forPort(0).addService(io.grpc.ServerInterceptors.intercept(service,interceptor)).build().start();
        var channel=io.grpc.ManagedChannelBuilder.forAddress("127.0.0.1",server.getPort()).usePlaintext().build();
        try {
            String token=grpcSignedToken(encoder,original,21L,"TENANT",21L,"https://owned-grpc.example");
            var stub=grpcStub(channel,token);
            var request=com.tiny.platform.numbering.grpc.v1.RegisterExternalNumberRequest.newBuilder().setAggregateType("invoice").setAggregateId("invoice-grpc").setExternalSystem("external").setExternalType("bill").setExternalNumber("GRPC-NATIVE").setRequestId("grpc-native-1").build();
            assertEquals("GRPC-NATIVE",stub.registerExternalNumber(request).getExternalNumber());
            var saved=stub.listExternalNumbers(com.tiny.platform.numbering.grpc.v1.AggregateReferenceRequest.newBuilder()
                .setAggregateType("invoice").setAggregateId("invoice-grpc").build());
            assertEquals(List.of("GRPC-NATIVE"),saved.getItemsList().stream()
                .map(com.tiny.platform.numbering.grpc.v1.ExternalNumberResponse::getExternalNumber).toList());
            var linked=stub.linkBusinessNumber(com.tiny.platform.numbering.grpc.v1.LinkBusinessNumberRequest.newBuilder()
                .setRelationType("PUSH").setSourceType("invoice").setSourceId("invoice-grpc")
                .setTargetType("order").setTargetId("order-grpc").setRequestId("grpc-link-native").build());
            var relations=stub.listBusinessRelations(com.tiny.platform.numbering.grpc.v1.AggregateReferenceRequest.newBuilder()
                .setAggregateType("invoice").setAggregateId("invoice-grpc").build());
            assertEquals(List.of(linked),relations.getItemsList());
            assertSame(original,com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current());
            assertGrpcStatus(io.grpc.Status.Code.PERMISSION_DENIED,()->stub.registerExternalNumber(request.toBuilder().setAggregateType("secret").setRequestId("grpc-secret").build()));
            assertGrpcStatus(io.grpc.Status.Code.UNAUTHENTICATED,()->grpcStub(channel,grpcSignedToken(encoder,original,22L,"TENANT",22L,"https://owned-grpc.example")).registerExternalNumber(request));
            assertGrpcStatus(io.grpc.Status.Code.UNAUTHENTICATED,()->grpcStub(channel,grpcSignedToken(encoder,original,21L,"DEPT",21L,"https://owned-grpc.example")).registerExternalNumber(request));
            assertGrpcStatus(io.grpc.Status.Code.UNAUTHENTICATED,()->grpcStub(channel,grpcSignedToken(encoder,original,21L,"TENANT",21L,"https://wrong-issuer.example")).registerExternalNumber(request));
            var otherKey=new com.nimbusds.jose.jwk.gen.RSAKeyGenerator(2048).keyID("wrong-key").generate();var forgedEncoder=new org.springframework.security.oauth2.jwt.NimbusJwtEncoder(new com.nimbusds.jose.jwk.source.ImmutableJWKSet<>(new com.nimbusds.jose.jwk.JWKSet(otherKey)));
            assertGrpcStatus(io.grpc.Status.Code.UNAUTHENTICATED,()->grpcStub(channel,grpcSignedToken(forgedEncoder,original,21L,"TENANT",21L,"https://owned-grpc.example")).registerExternalNumber(request));
            assertGrpcStatus(io.grpc.Status.Code.UNAUTHENTICATED,()->grpcStub(channel,null).registerExternalNumber(request));
            jdbc.update("UPDATE user_token_security_state SET token_version=token_version+1 WHERE user_id=70007 AND scope_type='GLOBAL'");
            assertGrpcStatus(io.grpc.Status.Code.UNAUTHENTICATED,()->stub.registerExternalNumber(request));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM numbering_external_identifier",Integer.class));
        } finally {channel.shutdownNow().awaitTermination(5,java.util.concurrent.TimeUnit.SECONDS);server.shutdownNow().awaitTermination(5,java.util.concurrent.TimeUnit.SECONDS);}
    }
    @Test void numberingGrpcRegulatoryPostingAndIndependentVoidRoundTrip()throws Exception {
        enableNumberingRegulatory();
        nativeQueryProfiles();
        var requester=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();
        regulatoryApprover();
        var approver=com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();
        String issuer="https://owned-grpc.example";
        var key=new com.nimbusds.jose.jwk.gen.RSAKeyGenerator(2048).keyID("owned-regulatory-grpc").generate();
        var encoder=new org.springframework.security.oauth2.jwt.NimbusJwtEncoder(new com.nimbusds.jose.jwk.source.ImmutableJWKSet<>(new com.nimbusds.jose.jwk.JWKSet(key)));
        var decoder=org.springframework.security.oauth2.jwt.NimbusJwtDecoder.withPublicKey(key.toRSAPublicKey()).build();
        var timestamp=new org.springframework.security.oauth2.jwt.JwtTimestampValidator(java.time.Duration.ZERO);
        timestamp.setClock(clock);
        decoder.setJwtValidator(new org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator<>(timestamp,new org.springframework.security.oauth2.jwt.JwtIssuerValidator(issuer)));
        var admission=new com.tiny.platform.core.oauth.security.pbac.JdbcNumberingGrpcCredentialAdmission(source,clock,issuer,
            new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcCredentialAuthenticationAcceptance(source,clock,java.time.ZoneId.of("Asia/Shanghai")),
            new com.tiny.platform.accesscontrol.spring.pbac.NativeOriginalAuthenticationRiskProvider(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),
                new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcOriginalCredentialTransactionFence(source,clock,java.time.ZoneId.of("Asia/Shanghai")),clock));
        var interceptor=new com.tiny.platform.numbering.grpc.server.NumberingGrpcAuthenticationInterceptor(decoder,admission);
        var service=new com.tiny.platform.numbering.grpc.server.GrpcNumberingService(allocationCommands(mutation->{}),businessFlow(mutation->{}),regulatory(mutation->{}));
        var server=io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder.forPort(0).addService(io.grpc.ServerInterceptors.intercept(service,interceptor)).build().start();
        var channel=io.grpc.ManagedChannelBuilder.forAddress("127.0.0.1",server.getPort()).usePlaintext().build();
        try {
            var requesterStub=grpcStub(channel,grpcSignedToken(encoder,requester,21L,"TENANT",21L,issuer));
            var approverStub=grpcStub(channel,grpcSignedToken(encoder,approver,21L,"TENANT",21L,issuer));
            var entry=requesterStub.postRegulatoryNumber(com.tiny.platform.numbering.grpc.v1.PostRegulatoryNumberRequest.newBuilder()
                .setRuleCode("RULE").setRequestId("grpc-post").setLedgerBook("BOOK").setFiscalPeriod("2026")
                .setBusinessType("invoice").setBusinessId("grpc-invoice").build());
            var query=com.tiny.platform.numbering.grpc.v1.ListRegulatoryEntriesRequest.newBuilder()
                .setLedgerBook("BOOK").setFiscalPeriod("2026").setLimit(10).build();
            assertEquals(List.of(entry),requesterStub.listRegulatoryEntries(query).getItemsList());
            var request=requesterStub.requestRegulatoryAction(com.tiny.platform.numbering.grpc.v1.RequestRegulatoryActionRequest.newBuilder()
                .setLedgerEntryId(entry.getId()).setActionType("VOID").setReason("Isolated acceptance").setRequestId("grpc-void-request").build());
            assertEquals("PENDING",request.getStatus());
            var approval=com.tiny.platform.numbering.grpc.v1.ApproveRegulatoryActionRequest.newBuilder()
                .setGovernanceRequestId(request.getId()).setRequestId("grpc-void-approve").build();
            assertGrpcStatus(io.grpc.Status.Code.PERMISSION_DENIED,()->requesterStub.approveRegulatoryAction(approval));
            assertEquals("APPROVED",approverStub.approveRegulatoryAction(approval).getStatus());
            var saved=requesterStub.listRegulatoryEntries(query).getItemsList();
            assertEquals(List.of(entry.getId()),saved.stream().map(com.tiny.platform.numbering.grpc.v1.RegulatoryLedgerEntryResponse::getId).toList());
            assertEquals("VOIDED",saved.getFirst().getStatus());
            assertEquals(70008L,jdbc.queryForObject("SELECT approved_by_user_id FROM numbering_regulatory_governance WHERE id=?",Long.class,request.getId()));
        }finally{
            channel.shutdownNow().awaitTermination(5,java.util.concurrent.TimeUnit.SECONDS);
            server.shutdownNow().awaitTermination(5,java.util.concurrent.TimeUnit.SECONDS);
        }
    }
    private String grpcSignedToken(org.springframework.security.oauth2.jwt.JwtEncoder encoder,com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Snapshot original,Long tenant,String scope,Long scopeId,String issuer){
        var claims=org.springframework.security.oauth2.jwt.JwtClaimsSet.builder().issuer(issuer).subject(Long.toString(original.subjectId())).issuedAt(clock.instant()).expiresAt(clock.instant().plusSeconds(300))
            .claim("userId",original.subjectId()).claim("activeTenantId",tenant).claim("activeScopeType",scope).claim("activeScopeId",scopeId).claim("tokenSecurityVersion",original.tokenSecurityVersion())
            .claim("tokenNotBefore",original.tokenNotBefore().toString())
            .claim("verified_factors",original.originalFactors().stream().map(proof->{var factor=new java.util.LinkedHashMap<String,Object>();factor.put("authority",proof.factorAuthority());factor.put("verifiedAt",proof.verifiedAt().toString());factor.put("credentialId",Long.toString(proof.credentialId()));factor.put("credentialGeneration",Long.toString(proof.credentialGeneration()));factor.put("realmKey",proof.realm().key());factor.put("verificationOrigin",com.tiny.platform.core.oauth.security.VerifiedJwtFactorClaims.encodeOrigin(proof.verificationOrigin()));return factor;}).toList()).build();
        return encoder.encode(org.springframework.security.oauth2.jwt.JwtEncoderParameters.from(org.springframework.security.oauth2.jwt.JwsHeader.with(org.springframework.security.oauth2.jose.jws.SignatureAlgorithm.RS256).build(),claims)).getTokenValue();
    }
    private static com.tiny.platform.numbering.grpc.v1.NumberingServiceGrpc.NumberingServiceBlockingStub grpcStub(io.grpc.ManagedChannel channel,String token){
        var stub=com.tiny.platform.numbering.grpc.v1.NumberingServiceGrpc.newBlockingStub(channel).withDeadlineAfter(5,java.util.concurrent.TimeUnit.SECONDS);
        if(token==null)return stub;var headers=new io.grpc.Metadata();headers.put(io.grpc.Metadata.Key.of("authorization",io.grpc.Metadata.ASCII_STRING_MARSHALLER),"Bearer "+token);
        return stub.withInterceptors(io.grpc.stub.MetadataUtils.newAttachHeadersInterceptor(headers));
    }
    private static void assertGrpcStatus(io.grpc.Status.Code expected,org.junit.jupiter.api.function.Executable work){var failure=assertThrows(io.grpc.StatusRuntimeException.class,work);assertEquals(expected,failure.getStatus().getCode());}

    private void enableBusinessFlow(boolean shared)throws Exception {
        if(!shared)enableNumberingLedger();
        for(String file:List.of("240-numbering-business-flow-external-outbox.yaml","357-numbering-business-flow-authority.yaml")){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/"+file);migration.afterPropertiesSet();}
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());int id=278;
        for(String operation:(List.of("external:register","relation:link","external:list","relation:list"))){String action=((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((operation))){case "external:register" -> Set.of("numbering.flow.external.register"); case "relation:list" -> Set.of("numbering.flow.relation.list"); case "external:list" -> Set.of("numbering.flow.external.list"); case "relation:link" -> Set.of("numbering.flow.relation.link"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(?,?,TRUE,21)",id,action);if(shared){jdbc.update("UPDATE permission SET tenant_id=21 WHERE id=?",id);jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(70001,?,21)",id++);}else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(70001,?,21)",id++);rules.add(new PolicyModel.Policy("flow-"+operation,new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),action,("numbering-business-flow"),PolicyModel.Effect.ALLOW,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(operation.startsWith("external")?"proposedAggregateType":"proposedSourceType"))),new PolicyModel.Text("invoice")),Set.of()));}
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
        if(!shared) activateNumberingFixtureSources(active.epoch()+1,rules);
    }
    private void activateNumberingFixtureSources(long epoch,List<PolicyModel.Policy> rules)throws Exception {
        var migration=new SpringLiquibase(){
            @Override protected void performUpdate(liquibase.Liquibase runner)throws liquibase.exception.LiquibaseException{
                runner.update(1,new liquibase.Contexts(),new liquibase.LabelExpression());
            }
        };
        migration.setDataSource(source);
        migration.setChangeLog("classpath:db/changelog/479-source-authorization.yaml");
        migration.afterPropertiesSet();
        jdbc.execute("CREATE TABLE pbac_authorization_source_revision (source_kind VARCHAR(32) NOT NULL,source_id BIGINT NOT NULL,generation BIGINT NOT NULL,PRIMARY KEY(source_kind,source_id)) ENGINE=InnoDB");
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21");
        transactions.executeWithoutResult(tx -> {
            for(var row:jdbc.queryForList("SELECT rp.id,p.permission_code FROM role_permission rp JOIN permission p ON p.id=rp.permission_id WHERE rp.role_id=70001 AND p.permission_code LIKE 'numbering:%'")){
                long binding=((Number)row.get("id")).longValue();
                String action=(String)row.get("permission_code");
                jdbc.update("UPDATE role_permission SET tenant_id=21 WHERE id=? AND normalized_tenant_id=21", binding);
                jdbc.update("INSERT INTO pbac_authorization_source_revision VALUES ('ROLE_PERMISSION',?,1),('CONDITION',?,1)",binding,binding);
                var allows=rules.stream().filter(rule->rule.scope().equals(scope) && rule.action().equals(action) && rule.effect()==PolicyModel.Effect.ALLOW).toList();
                com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcSourceAuthorizationStore.activateInherited(jdbc,registry,binding,scope,action,
                    registry.requireAction(action).resourceType(),allows,UUID.randomUUID().toString(),epoch,java.time.LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC));
            }
        });
    }
    private com.tiny.platform.numbering.pbac.PbacNumberingBusinessFlowOperations businessFlow(java.util.function.Consumer<com.tiny.platform.numbering.pbac.PbacNumberingBusinessFlowOperations.Mutation> mutations){
        var domain=new com.tiny.platform.numbering.jdbc.JdbcNumberingBusinessFlowFacade(org.springframework.jdbc.core.simple.JdbcClient.create(source),()->TenantContext.getActiveTenantId().toString(),new com.tiny.platform.numbering.jdbc.JdbcDocumentNumberTransactionExecutor(manager),clock);
        return new com.tiny.platform.numbering.pbac.PbacNumberingBusinessFlowOperations(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),domain,decisions::add,mutations);
    }
    private com.tiny.platform.numbering.api.RegisterExternalNumberCommand externalCommand(String request,String number){return new com.tiny.platform.numbering.api.RegisterExternalNumberCommand("invoice","invoice-1","external","bill",number,Map.of("note","line\nquote\"\\\t😀"),request);}
    private com.tiny.platform.numbering.api.LinkBusinessNumberCommand relationCommand(String request,String target){return new com.tiny.platform.numbering.api.LinkBusinessNumberCommand(com.tiny.platform.numbering.api.BusinessNumberRelationType.PUSH,"invoice","invoice-1","order",target,Map.of(),request);}
    @Test void numberingBusinessFlowBindsStableActorCompleteReceiptAndJson() throws Exception {
        enableBusinessFlow(false);var service=businessFlow(record->{});var command=externalCommand("flow-register","EXT-1");var result=service.registerExternalNumber(command);
        assertEquals(70007L,jdbc.queryForObject("SELECT created_by_user_id FROM numbering_external_identifier WHERE id=?",Long.class,result.id()));
        assertEquals(command.metadata().get("note"),new tools.jackson.databind.ObjectMapper().readTree(result.metadataJson()).get("note").asText());
        assertEquals(result.id(),service.registerExternalNumber(command).id());assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM numbering_outbox_event",Integer.class));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.registerExternalNumber(externalCommand("flow-register","DIFFERENT")));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.registerExternalNumber(externalCommand("FLOW-REGISTER","EXT-1")));
        writer.update("DELETE FROM role_permission WHERE permission_id=278");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.registerExternalNumber(command));
    }
    @Test void numberingBusinessFlowLinkReauthorizesAndCannotReplayDifferentTarget() throws Exception {
        enableBusinessFlow(false);var service=businessFlow(record->{});var command=relationCommand("flow-link","order-1");var result=service.link(command);assertEquals(result.id(),service.link(command).id());assertEquals(70007L,jdbc.queryForObject("SELECT created_by_user_id FROM numbering_business_relation WHERE id=?",Long.class,result.id()));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.link(relationCommand("flow-link","order-2")));assertEquals(1,service.relations("order","order-1").size());
        writer.update("DELETE FROM role_permission WHERE permission_id=279");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.link(command));
    }
    @Test void numberingBusinessFlowQueryFiltersObjectsAndSeparatesReadFromWrite() throws Exception {
        enableBusinessFlow(false);var service=businessFlow(record->{});service.registerExternalNumber(externalCommand("visible","VISIBLE"));
        jdbc.update("INSERT INTO numbering_external_identifier(id,tenant_id,aggregate_type,aggregate_id,external_system,external_type,external_number,metadata_json,request_id,created_at) VALUES('hidden','21','secret','invoice-1','external','bill','HIDDEN','{}','hidden',NOW()),('foreign','22','invoice','invoice-1','external','bill','FOREIGN','{}','foreign',NOW())");
        assertEquals(List.of("VISIBLE"),service.externalNumbers("invoice","invoice-1").stream().map(com.tiny.platform.numbering.api.ExternalNumberMapping::externalNumber).toList());assertTrue(service.externalNumbers("secret","invoice-1").isEmpty());assertTrue(service.externalNumbers("invoice","%").isEmpty());
        writer.update("DELETE FROM role_permission WHERE permission_id=280");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.externalNumbers("invoice","invoice-1"));assertNotNull(service.registerExternalNumber(externalCommand("still-write","SECOND")));
    }
    @Test void numberingBusinessFlowDeniedWriteAndFailedAuditLeaveNoOutbox() throws Exception {
        enableBusinessFlow(false);var service=businessFlow(record->{});
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.registerExternalNumber(new com.tiny.platform.numbering.api.RegisterExternalNumberCommand("secret","secret-1","external","bill","DENIED",Map.of(),"denied")));
        assertThrows(IllegalStateException.class,()->businessFlow(record->{throw new IllegalStateException("audit unavailable");}).link(relationCommand("audit-failed","order-1")));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM numbering_external_identifier",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM numbering_business_relation",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM numbering_outbox_event",Integer.class));
    }
    @Test void numberingBusinessFlowDoesNotClaimHistoricalReceipt() throws Exception {
        enableBusinessFlow(false);var service=businessFlow(record->{});service.registerExternalNumber(externalCommand("historical","HISTORY"));jdbc.update("UPDATE numbering_external_identifier SET created_by_user_id=NULL,request_fingerprint=NULL");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.registerExternalNumber(externalCommand("historical","HISTORY")));assertNull(jdbc.queryForObject("SELECT created_by_user_id FROM numbering_external_identifier",Long.class));
    }
    @Test void numberingBusinessFlowFreshnessAndTransactionAuditAreMandatory() throws Exception {
        enableBusinessFlow(false);var mapper=new tools.jackson.databind.ObjectMapper();businessFlow(record->transactionalAudit.logNumberingBusinessFlowMutation(record.tenant(),record.actor(),record.action(),mapper.writeValueAsString(record))).link(relationCommand("audit-good","order-1"));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE module='numbering-business-flow' AND actor_user_id=70007 AND tenant_id=21",Integer.class));
        assertThrows(org.springframework.transaction.IllegalTransactionStateException.class,()->transactionalAudit.logNumberingBusinessFlowMutation(21,70007,"numbering:flow:relation:link","{}"));
        assertThrows(IllegalStateException.class,()->transactions.execute(tx->businessFlow(record->{}).link(relationCommand("outer","order-2"))));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->businessFlow(record->clock.advance()).link(relationCommand("expired","order-3")));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM numbering_business_relation",Integer.class));
    }
    @Test void numberingBusinessFlowHttpUsesFinalQueryAndExactBindings() throws Exception {
        enableBusinessFlow(false);var service=businessFlow(record->{});service.registerExternalNumber(externalCommand("http-flow","HTTP"));var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new com.tiny.platform.numbering.web.NumberingBusinessFlowController(service)).setControllerAdvice(new com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler(),new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/sys/numbering/business-flow/invoice/invoice-1/external-numbers")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Cache-Control","no-store"));
        writer.update("DELETE FROM role_permission WHERE permission_id=280");mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/sys/numbering/business-flow/invoice/invoice-1/external-numbers")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("NumberingBusinessFlow").resolve(new org.springframework.mock.web.MockHttpServletRequest("GET","/sys/numbering/business-flow/invoice/invoice-1/external-numbers")).isPresent());assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("NumberingBusinessFlow").resolve(new org.springframework.mock.web.MockHttpServletRequest("DELETE","/sys/numbering/business-flow/invoice/invoice-1/external-numbers")).isEmpty());
    }
    @Test void numberingBusinessFlowFiltersBeforeBudgetAndRejectsScopeDrift() throws Exception {
        enableBusinessFlow(false);var service=businessFlow(record->{});service.registerExternalNumber(externalCommand("visible-budget","VISIBLE"));
        for(int index=0;index<205;index++)jdbc.update("INSERT INTO numbering_external_identifier(id,tenant_id,aggregate_type,aggregate_id,external_system,external_type,external_number,metadata_json,request_id,created_at) VALUES(?,'21','invoice','invoice-1','hidden','bill',?,'{}',?,NOW())","hidden-"+index,"HIDDEN-"+index,"hidden-"+index);
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());rules.add(new PolicyModel.Policy("hide-external-system",new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),"numbering:flow:external:list",("numbering-business-flow"),PolicyModel.Effect.DENY,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("externalSystem"))),new PolicyModel.Text("hidden")),Set.of()));policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
        assertEquals(List.of("VISIBLE"),service.externalNumbers("invoice","invoice-1").stream().map(com.tiny.platform.numbering.api.ExternalNumberMapping::externalNumber).toList());
        TenantContext.setActiveTenantId(22L);TenantContext.setActiveScopeId(22L);assertThrows(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected.class,()->service.externalNumbers("invoice","invoice-1"));
    }
    @Test void numberingBusinessFlowFreshCarrierMigration() throws Exception {businessFlowCarrierMigration(false);}
    @Test void numberingBusinessFlowUpgradeCarrierMigration() throws Exception {businessFlowCarrierMigration(true);}
    private void businessFlowCarrierMigration(boolean existing) throws Exception {
        menuCarrierMigration(false);if(existing){jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(NULL,'PLATFORM','/sys/numbering/business-flow/external-numbers','POST',1),(21,'TENANT','/sys/numbering/business-flow/external-numbers','POST',1)");jdbc.update("INSERT INTO api_endpoint_permission_requirement(api_endpoint_id,requirement_group,permission_id) SELECT id,0,1 FROM api_endpoint WHERE uri='/sys/numbering/business-flow/external-numbers'");}
        int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);for(int attempt=0;attempt<2;attempt++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/358-pbac-numbering-business-flow.yaml");migration.afterPropertiesSet();}
        assertEquals(4,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id JOIN permission p ON p.id=r.permission_id AND p.tenant_id=e.tenant_id WHERE e.tenant_id=21 AND e.uri LIKE '/sys/numbering/business-flow/%'",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id IS NULL AND uri='/sys/numbering/business-flow/external-numbers'",Integer.class));assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }
    @Test void numberingGovernanceHttpRequiresExplicitCanonicalSelectionAndCurrentSource()throws Exception{
        enableGovernanceCandidate();var selection=seedGovernanceTemplate("HTTP");var service=governanceCandidate(record->{});var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new com.tiny.platform.numbering.web.NumberingGovernanceController(service)).setControllerAdvice(new com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler(),new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();
        String path="/sys/numbering/governance/derive-missing";for(String invalid:List.of("{}","{\"templates\":[{\"templateRuleId\":1,\"templateVersionId\":1}]}","{\"templates\":[],\"actorId\":7}","{\"templates\":[{\"templateRuleId\":\"01\",\"templateVersionId\":\"1\"}]}"))mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path).contentType("application/json").content(invalid)).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        String body=new tools.jackson.databind.ObjectMapper().writeValueAsString(governanceSelection(selection));mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path).contentType("application/json").content(body)).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Cache-Control","no-store"));
        writer.update("DELETE FROM role_permission WHERE permission_id=284");mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path).contentType("application/json").content(body)).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
    }
    @Test void numberingGovernanceAuditDeadlineAndFinalBatchFactsProtectCommit()throws Exception{
        enableGovernanceCandidate();var a=seedGovernanceTemplate("A");var b=seedGovernanceTemplate("B");var mapper=new tools.jackson.databind.ObjectMapper();
        var active=transactions.execute(tx->policies.readActiveForExecution());var constraints=new ArrayList<>(active.platformConstraints());constraints.add(new PolicyModel.PlatformConstraint("whole-batch-usage","numbering:governance:template:derive",("numbering-governance"),new PolicyModel.Not(new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("proposedRuleUsage"))),new PolicyModel.IntegerValue(2)))));policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,active.policies(),constraints),"fixture-publisher");
        var service=governanceCandidate(record->transactionalAudit.logNumberingGovernanceMutation(record.tenant(),record.actor(),record.action(),mapper.writeValueAsString(record)));assertEquals(2,service.deriveMissingTemplateRules(governanceSelection(a,b)).derivedRules());assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE module='numbering-governance' AND actor_user_id=70007 AND tenant_id=21",Integer.class));
        assertThrows(org.springframework.transaction.IllegalTransactionStateException.class,()->transactionalAudit.logNumberingGovernanceMutation(21,70007,"numbering:governance:template:derive","{}"));assertThrows(IllegalStateException.class,()->transactions.execute(tx->service.currentQuota()));
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->governanceCandidate(record->clock.advance()).deriveMissingTemplateRules(governanceSelection(a,b)));
    }
    @Test void numberingGovernanceDoesNotInferUnlimitedQuotaFromMissingOrDisabledSubscription()throws Exception{
        enableGovernanceCandidate();var selection=seedGovernanceTemplate("A");var service=governanceCandidate(record->{});jdbc.update("UPDATE numbering_plan_quota SET enabled=FALSE");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.currentQuota());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.deriveMissingTemplateRules(governanceSelection(selection)));jdbc.update("UPDATE numbering_plan_quota SET enabled=TRUE");jdbc.update("DELETE FROM numbering_tenant_subscription");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.currentQuota());assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM document_number_rule WHERE tenant_id='21'",Integer.class));
    }
    @Test void numberingGovernanceFreshCarrierMigration()throws Exception{governanceCarrierMigration(false);}
    @Test void numberingGovernanceUpgradeCarrierMigration()throws Exception{governanceCarrierMigration(true);}
    private void governanceCarrierMigration(boolean existing)throws Exception{
        menuCarrierMigration(false);if(existing){jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(NULL,'PLATFORM','/sys/numbering/governance/derive-missing','POST',1),(21,'TENANT','/sys/numbering/governance/derive-missing','POST',1)");jdbc.update("INSERT INTO api_endpoint_permission_requirement(api_endpoint_id,requirement_group,permission_id) SELECT id,0,1 FROM api_endpoint WHERE uri='/sys/numbering/governance/derive-missing'");}
        int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);for(int attempt=0;attempt<2;attempt++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/360-pbac-numbering-governance.yaml");migration.afterPropertiesSet();}
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id JOIN permission p ON p.id=r.permission_id AND p.tenant_id=e.tenant_id WHERE e.tenant_id=21 AND e.uri LIKE '/sys/numbering/governance/%'",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id IS NULL AND uri='/sys/numbering/governance/derive-missing'",Integer.class));assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }
    private void enableGovernanceCandidate()throws Exception{enableGovernanceCandidate(false);}
    private void enableGovernanceCandidate(boolean shared)throws Exception{
        if(!shared)enableNumberingRules(true);var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/359-numbering-template-provenance.yaml");migration.afterPropertiesSet();
        jdbc.execute("CREATE TABLE numbering_plan_quota(plan_code VARCHAR(64) PRIMARY KEY,rule_limit INT,monthly_allocation_limit BIGINT,enabled BOOLEAN)");jdbc.execute("CREATE TABLE numbering_tenant_subscription(tenant_id VARCHAR(64) PRIMARY KEY,plan_code VARCHAR(64),rule_limit_override INT,monthly_allocation_limit_override BIGINT,enabled BOOLEAN)");jdbc.execute("CREATE TABLE numbering_monthly_usage(tenant_id VARCHAR(64),usage_month VARCHAR(7),allocation_count BIGINT,PRIMARY KEY(tenant_id,usage_month))");
        jdbc.update("INSERT INTO numbering_plan_quota VALUES('TEST',10,1000,TRUE)");jdbc.update("INSERT INTO numbering_tenant_subscription VALUES('21','TEST',NULL,NULL,TRUE)");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());int id=282;
        for(String operation:(List.of("quota:read","template:diff","template:derive"))){String action=((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((operation))){case "template:diff" -> Set.of("numbering.governance.template.diff"); case "template:derive" -> Set.of("numbering.governance.template.derive"); case "quota:read" -> Set.of("numbering.governance.quota.read"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(?,?,TRUE,21)",id,action);if(shared){jdbc.update("UPDATE permission SET tenant_id=21 WHERE id=?",id);jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(70001,?,21)",id++);}else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(70001,?,21)",id++);rules.add(new PolicyModel.Policy("governance-"+operation,new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),action,("numbering-governance"),PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));}
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.numbering.pbac.PbacNumberingGovernanceOperations governanceCandidate(java.util.function.Consumer<com.tiny.platform.numbering.pbac.PbacNumberingGovernanceOperations.Mutation> audit){return new com.tiny.platform.numbering.pbac.PbacNumberingGovernanceOperations(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),new tools.jackson.databind.ObjectMapper(),decisions::add,audit);}
    private com.tiny.platform.numbering.api.DeriveNumberingTemplatesCommand.Selection seedGovernanceTemplate(String code){
        jdbc.update("INSERT INTO document_number_rule(tenant_id,rule_code,status,lock_version,created_at,updated_at) VALUES(NULL,?,'ENABLED',0,NOW(),NOW())",code);long id=jdbc.queryForObject("SELECT id FROM document_number_rule WHERE tenant_id IS NULL AND rule_code=?",Long.class,code);
        jdbc.update("INSERT INTO document_number_rule_version(tenant_id,rule_id,version_no,pattern,reset_cycle,timezone,allowed_variables,status,published_at,created_at,updated_at) VALUES(NULL,?,1,'P-{seq:4}','DAY','UTC','foo,bar','PUBLISHED',NOW(),NOW(),NOW())",id);long version=jdbc.queryForObject("SELECT id FROM document_number_rule_version WHERE rule_id=?",Long.class,id);jdbc.update("UPDATE document_number_rule SET current_version_id=? WHERE id=?",version,id);
        jdbc.update("INSERT INTO document_number_rule_element(tenant_id,rule_version_id,element_key,order_no,element_type,literal_value,separator_before,separator_after,padding_direction,padding_char,overflow_policy,default_value,sequence_partition_flag,created_at,updated_at) VALUES(NULL,?,'LITERAL',1,'LITERAL','prefix','[',']','LEFT','0','ERROR','fallback',FALSE,NOW(),NOW())",version);
        return new com.tiny.platform.numbering.api.DeriveNumberingTemplatesCommand.Selection(Long.toString(id),Long.toString(version));
    }
    private com.tiny.platform.numbering.api.DeriveNumberingTemplatesCommand governanceSelection(com.tiny.platform.numbering.api.DeriveNumberingTemplatesCommand.Selection... selections){return new com.tiny.platform.numbering.api.DeriveNumberingTemplatesCommand(List.of(selections));}
    private void governanceDeny(String action,String field,String value){var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());rules.add(new PolicyModel.Policy("governance-deny",new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),action,("numbering-governance"),PolicyModel.Effect.DENY,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(field))),new PolicyModel.Text(value)),Set.of()));policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");}
    @Test void numberingGovernanceCandidateCopiesAllFieldsAndRecordsStableProvenance()throws Exception{
        enableGovernanceCandidate();var selection=seedGovernanceTemplate("A");var service=governanceCandidate(record->assertEquals(70007,record.actor()));assertEquals(1,service.currentTemplateDiff().missing());assertEquals(1,service.deriveMissingTemplateRules(governanceSelection(selection)).derivedRules());assertEquals(0,service.deriveMissingTemplateRules(governanceSelection(selection)).derivedRules());assertTrue(service.currentTemplateDiff().entries().isEmpty());
        assertEquals(selection.templateRuleId(),jdbc.queryForObject("SELECT CAST(source_template_rule_id AS CHAR) FROM document_number_rule WHERE tenant_id='21'",String.class));assertEquals(selection.templateVersionId(),jdbc.queryForObject("SELECT CAST(source_template_version_id AS CHAR) FROM document_number_rule WHERE tenant_id='21'",String.class));assertEquals("foo,bar",jdbc.queryForObject("SELECT allowed_variables FROM document_number_rule_version WHERE tenant_id='21'",String.class));assertEquals("]",jdbc.queryForObject("SELECT separator_after FROM document_number_rule_element WHERE tenant_id='21'",String.class));assertEquals("fallback",jdbc.queryForObject("SELECT default_value FROM document_number_rule_element WHERE tenant_id='21'",String.class));assertEquals(1,service.currentQuota().ruleUsage());
        jdbc.update("UPDATE document_number_rule_element SET separator_after='!' WHERE tenant_id='21'");assertEquals(1,service.currentTemplateDiff().changed());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.deriveMissingTemplateRules(governanceSelection(selection)));
    }
    @Test void numberingGovernanceCandidateDoesNotInferSameNameProvenance()throws Exception{
        enableGovernanceCandidate();var selection=seedGovernanceTemplate("COLLISION");jdbc.update("INSERT INTO document_number_rule(tenant_id,rule_code,status,lock_version,created_at,updated_at) VALUES('21','COLLISION','DISABLED',0,NOW(),NOW())");var service=governanceCandidate(record->{});assertEquals(1,service.currentTemplateDiff().conflicts());assertEquals(0,service.currentTemplateDiff().missing());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.deriveMissingTemplateRules(governanceSelection(selection)));assertNull(jdbc.queryForObject("SELECT source_template_rule_id FROM document_number_rule WHERE tenant_id='21'",Long.class));assertNull(jdbc.queryForObject("SELECT current_version_id FROM document_number_rule WHERE tenant_id='21'",Long.class));
    }
    @Test void numberingGovernanceCandidateRejectsStaleVersionAndWrongScope()throws Exception{
        enableGovernanceCandidate();var selection=seedGovernanceTemplate("A");var service=governanceCandidate(record->{});assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.deriveMissingTemplateRules(governanceSelection(new com.tiny.platform.numbering.api.DeriveNumberingTemplatesCommand.Selection(selection.templateRuleId(),"9999"))));TenantContext.setActiveScopeType("PLATFORM");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.currentTemplateDiff());assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM document_number_rule WHERE tenant_id='21'",Integer.class));
    }
    @Test void numberingGovernanceCandidateBatchPolicyFailureIsAtomic()throws Exception{
        enableGovernanceCandidate();var a=seedGovernanceTemplate("A");var b=seedGovernanceTemplate("B");governanceDeny("numbering:governance:template:derive","proposedCode","B");assertThrows(PbacExecutionService.AuthorizationRejected.class,()->governanceCandidate(record->{}).deriveMissingTemplateRules(governanceSelection(a,b)));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM document_number_rule WHERE tenant_id='21'",Integer.class));
    }
    @Test void numberingGovernanceCandidateAuditFailureRollsBackWholeBatch()throws Exception{
        enableGovernanceCandidate();var a=seedGovernanceTemplate("A");var b=seedGovernanceTemplate("B");assertThrows(IllegalStateException.class,()->governanceCandidate(record->{throw new IllegalStateException("audit unavailable");}).deriveMissingTemplateRules(governanceSelection(a,b)));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM document_number_rule WHERE tenant_id='21'",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM document_number_rule_version WHERE tenant_id='21'",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM document_number_rule_element WHERE tenant_id='21'",Integer.class));
    }
    @Test void numberingGovernanceCandidateQuotaAndReplayUseCurrentAuthority()throws Exception{
        enableGovernanceCandidate();var a=seedGovernanceTemplate("A");var b=seedGovernanceTemplate("B");jdbc.update("UPDATE numbering_plan_quota SET rule_limit=1");var service=governanceCandidate(record->{});assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.deriveMissingTemplateRules(governanceSelection(a,b)));assertEquals(1,service.deriveMissingTemplateRules(governanceSelection(a)).derivedRules());writer.update("DELETE FROM role_permission WHERE permission_id=284");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.deriveMissingTemplateRules(governanceSelection(a)));assertEquals(1,service.currentQuota().ruleUsage());
    }
    @Test void numberingGovernanceCandidateFiltersBeforeSummaryCounts()throws Exception{
        enableGovernanceCandidate();seedGovernanceTemplate("A");seedGovernanceTemplate("B");governanceDeny("numbering:governance:template:diff","code","B");var diff=governanceCandidate(record->{}).currentTemplateDiff();assertEquals(1,diff.templateRules());assertEquals(1,diff.missing());assertEquals(List.of("A"),diff.entries().stream().map(com.tiny.platform.numbering.api.NumberingTemplateDiff.Entry::ruleCode).toList());
    }
    private void enableRegulatoryLedgerSchema() throws Exception {var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/242-numbering-regulatory-ledger-governance.yaml");migration.afterPropertiesSet();}
    /** Test-only DDL delegation: fixed immutable triggers, never arbitrary SQL or root credentials. */
    private SpringLiquibase regulatoryMigration() {
        if (!"true".equals(System.getenv("PBAC_PROBE_ADMIN_TRIGGERS"))) return new SpringLiquibase();
        String prefix=System.getenv("PBAC_TEST_DATABASE_PREFIX");
        String database=jdbc.queryForObject("SELECT DATABASE()",String.class);
        if(prefix==null || !prefix.matches("tp_pbac_[a-z0-9_]+_") || !database.matches(java.util.regex.Pattern.quote(prefix)+"[a-f0-9]{32}"))
            throw new IllegalStateException("Trigger delegation requires this run's isolated database");
        jdbc.execute("CREATE TABLE IF NOT EXISTS pbac_probe_trigger_request(event_name VARCHAR(6) PRIMARY KEY,status VARCHAR(8) NOT NULL)");
        return new SpringLiquibase() {
            @Override protected void performUpdate(liquibase.Liquibase migration) throws liquibase.exception.LiquibaseException {
                var executors=liquibase.Scope.getCurrentScope().getSingleton(liquibase.executor.ExecutorService.class);
                var database=migration.getDatabase();var original=executors.getExecutor("jdbc",database);
                var executor=new liquibase.executor.jvm.JdbcExecutor() {
                    @Override public void execute(liquibase.statement.SqlStatement statement,List<liquibase.sql.visitor.SqlVisitor> visitors) throws liquibase.exception.DatabaseException {
                        if(statement instanceof liquibase.statement.core.RawSqlStatement raw) {
                            String sql=raw.getSql().trim().replaceAll("\\s+"," ");
                            for(String event:List.of("UPDATE","DELETE")) {
                                String expected="CREATE TRIGGER trg_numbering_regulatory_audit_no_"+event.toLowerCase(java.util.Locale.ROOT)+" BEFORE "+event+" ON numbering_regulatory_audit FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='regulatory audit is immutable'";
                                if(sql.equals(expected) && visitors.isEmpty()) {
                                    jdbc.update("INSERT INTO pbac_probe_trigger_request VALUES(?,'PENDING')",event);
                                    long deadline=System.nanoTime()+java.time.Duration.ofSeconds(45).toNanos();
                                    while(System.nanoTime()<deadline) {
                                        if("READY".equals(jdbc.queryForObject("SELECT status FROM pbac_probe_trigger_request WHERE event_name=?",String.class,event))) {
                                            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA=DATABASE() AND TRIGGER_NAME=? AND EVENT_MANIPULATION=? AND ACTION_TIMING='BEFORE' AND EVENT_OBJECT_TABLE='numbering_regulatory_audit' AND ACTION_STATEMENT=?",Integer.class,"trg_numbering_regulatory_audit_no_"+event.toLowerCase(java.util.Locale.ROOT),event,"SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='regulatory audit is immutable'"));
                                            return;
                                        }
                                        try { Thread.sleep(200); } catch(InterruptedException interrupted) {Thread.currentThread().interrupt();throw new liquibase.exception.DatabaseException(interrupted);}
                                    }
                                    throw new liquibase.exception.DatabaseException("Timed out provisioning immutable audit trigger");
                                }
                            }
                        }
                        super.execute(statement,visitors);
                    }
                };
                executor.setDatabase(database);executors.setExecutor("jdbc",database,executor);
                try {super.performUpdate(migration);} finally {executors.setExecutor("jdbc",database,original);}
            }
        };
    }
    @Test void numberingRegulatoryAuditTriggersRejectUpdateAndDelete() throws Exception {
        enableNumberingRegulatory();regulatory(record->{}).post(regulatoryPosting("immutable-post","immutable-business"));
        int count=jdbc.queryForObject("SELECT COUNT(*) FROM numbering_regulatory_audit",Integer.class);assertTrue(count>0);
        var update=assertThrows(org.springframework.dao.DataAccessException.class,()->jdbc.update("UPDATE numbering_regulatory_audit SET actor_id='forged'"));
        var delete=assertThrows(org.springframework.dao.DataAccessException.class,()->jdbc.update("DELETE FROM numbering_regulatory_audit"));
        assertTrue(update.getMostSpecificCause().getMessage().contains("regulatory audit is immutable"));
        assertTrue(delete.getMostSpecificCause().getMessage().contains("regulatory audit is immutable"));
        assertEquals(count,jdbc.queryForObject("SELECT COUNT(*) FROM numbering_regulatory_audit",Integer.class));
    }
    private void enableNumberingRegulatory() throws Exception {enableNumberingRegulatory(false);}
    private void enableNumberingRegulatory(boolean shared) throws Exception {
        if(!shared)enableNumberingAllocationCommands();
        for(String file:List.of("243-numbering-regulatory-tamper-evident-audit.yaml","355-numbering-regulatory-authority.yaml")){var migration=regulatoryMigration();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/"+file);migration.afterPropertiesSet();}
        if(!shared)jdbc.update("INSERT INTO role_assignment(id,principal_type,principal_id,role_id,tenant_id,scope_type,scope_id,status,start_time,end_time,granted_at,updated_at) VALUES(70008,'USER',70008,70001,21,'TENANT',21,'ACTIVE','2000-01-01','2099-01-01','2000-01-01','2000-01-01')");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());int id=273;
        for(String operation:(List.of("post","request","approve","reject","list"))){String action=((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((operation))){case "post" -> Set.of("numbering.regulatory.post"); case "list" -> Set.of("numbering.regulatory.list"); case "request" -> Set.of("numbering.regulatory.request"); case "reject" -> Set.of("numbering.regulatory.reject"); case "approve" -> Set.of("numbering.regulatory.approve"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(?,?,TRUE,21)",id,action);if(shared){jdbc.update("UPDATE permission SET tenant_id=21 WHERE id=?",id);jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(70001,?,21)",id++);}else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(70001,?,21)",id++);rules.add(new PolicyModel.Policy("regulatory-"+operation,new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),action,("numbering-regulatory"),PolicyModel.Effect.ALLOW,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("proposedBusinessType"))),new PolicyModel.Text("invoice")),Set.of()));}
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
        if(!shared) activateNumberingFixtureSources(active.epoch()+1,rules);
    }
    private com.tiny.platform.numbering.pbac.PbacNumberingRegulatoryOperations regulatory(java.util.function.Consumer<com.tiny.platform.numbering.pbac.PbacNumberingRegulatoryOperations.Mutation> mutations){
        var client=org.springframework.jdbc.core.simple.JdbcClient.create(source);var tx=new com.tiny.platform.numbering.jdbc.JdbcDocumentNumberTransactionExecutor(manager);
        com.tiny.platform.numbering.core.CurrentTenantProvider tenant=()->TenantContext.getActiveTenantId().toString();
        var numbers=new com.tiny.platform.numbering.core.DefaultNumberingService(tenant,new com.tiny.platform.numbering.jdbc.JdbcDocumentNumberRuleProvider(client),new com.tiny.platform.numbering.jdbc.JdbcSequenceAllocator(client,manager),new com.tiny.platform.numbering.jdbc.JdbcDocumentNumberAllocationStore(client),clock,tx,new com.tiny.platform.numbering.jdbc.JdbcNumberingRulePolicyProvider(client),com.tiny.platform.numbering.core.NumberingQuotaGuard.unlimited(),com.tiny.platform.numbering.core.NumberingAttributeResolver.none());
        var domain=new com.tiny.platform.numbering.jdbc.JdbcRegulatoryNumberingFacade(client,tenant,tx,numbers,clock);
        return new com.tiny.platform.numbering.pbac.PbacNumberingRegulatoryOperations(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),domain,decisions::add,mutations);
    }
    private com.tiny.platform.numbering.api.PostRegulatoryNumberCommand regulatoryPosting(String request,String business){return new com.tiny.platform.numbering.api.PostRegulatoryNumberCommand("RULE",request,"BOOK","2026","invoice",business,Map.of(),new com.tiny.platform.numbering.api.NumberingFacade.Invocation("WEB","forged",null));}
    private void regulatoryApprover(){var principal=new SecurityUser(70008L,21L,"member_70008","",List.of(),true,true,true,true);SecurityContextHolder.getContext().setAuthentication(org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(principal,null,List.of()));fixtureLoginCredential();}
    @Test void numberingRegulatoryCannotBeBypassedThroughGenericAllocationCommands() throws Exception {
        enableNumberingRegulatory();var entry=regulatory(record->{}).post(regulatoryPosting("posting-protected","protected-business"));var generic=allocationCommands(record->{});
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->generic.voidNumber(new com.tiny.platform.numbering.api.VoidNumberCommand(entry.allocationId(),"bypass","bypass-void")));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->generic.replace(new com.tiny.platform.numbering.api.ReplaceNumberCommand(entry.allocationId(),"RULE","bypass-replace","bypass",Map.of())));
        assertEquals("BOUND",jdbc.queryForObject("SELECT status FROM document_number_allocation WHERE id=?",String.class,entry.allocationId()));
        jdbc.update("UPDATE document_number_rule_version SET gap_policy='REGULATED_LEDGER' WHERE id=1");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->generic.generateAndBind(new com.tiny.platform.numbering.api.GenerateNumberCommand("RULE","bypass-generate","invoice","bypass-business",Map.of())));
        assertNotNull(regulatory(record->{}).post(regulatoryPosting("regulated-valid","regulated-business")));
    }
    @Test void numberingRegulatoryCannotPostAnAlreadyVoidedGenericReplay() throws Exception {
        enableNumberingRegulatory();var generic=allocationCommands(record->{});var allocated=generic.generateAndBind(new com.tiny.platform.numbering.api.GenerateNumberCommand("RULE","reused-request","invoice","reused-business",Map.of()));generic.voidNumber(new com.tiny.platform.numbering.api.VoidNumberCommand(allocated.allocationId(),"void","void-request"));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->regulatory(record->{}).post(regulatoryPosting("reused-request","reused-business")));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM numbering_regulatory_ledger",Integer.class));assertEquals("VOIDED",jdbc.queryForObject("SELECT status FROM document_number_allocation WHERE id=?",String.class,allocated.allocationId()));
    }
    @Test void numberingRegulatoryQueryFiltersBeforeLimitAndRejectDecisionIsIndependent() throws Exception {
        enableNumberingRegulatory();var service=regulatory(record->{});var entry=service.post(regulatoryPosting("posting-new","posting-business"));
        jdbc.update("INSERT INTO numbering_regulatory_ledger(id,tenant_id,allocation_id,number_value,rule_code,ledger_book,fiscal_period,business_type,business_id,status,request_id,posted_by,posted_at,updated_at) VALUES(900,'21',1,'HIDDEN','RULE','BOOK','2026','secret','b1','POSTED','hidden','history',NOW(),NOW()),(901,'22',3,'FOREIGN','RULE','BOOK','2026','invoice','b3','POSTED','foreign','history',NOW(),NOW())");
        assertEquals(List.of(entry.id()),service.entries("BOOK","2026",1).stream().map(com.tiny.platform.numbering.api.RegulatoryLedgerEntry::id).toList());
        var request=service.requestAction(new com.tiny.platform.numbering.api.RequestRegulatoryActionCommand(entry.id(),com.tiny.platform.numbering.api.RegulatoryActionType.VOID,"reason","request-new",null));regulatoryApprover();
        jdbc.update("DELETE FROM role_permission WHERE permission_id=276");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.rejectAction(new com.tiny.platform.numbering.api.RejectRegulatoryActionCommand(request.id(),"reject","reject-new",null)));
        assertEquals("APPROVED",service.approveAction(new com.tiny.platform.numbering.api.ApproveRegulatoryActionCommand(request.id(),"approve-new",null,null,Map.of(),null)).status());
    }
    @Test void numberingRegulatoryDurableAuditAndFreshnessOwnTransaction() throws Exception {
        enableNumberingRegulatory();var mapper=new tools.jackson.databind.ObjectMapper();regulatory(record->transactionalAudit.logNumberingRegulatoryMutation(record.tenant(),record.actor(),record.action(),mapper.writeValueAsString(record))).post(regulatoryPosting("audited-post","audited-business"));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE module='numbering-regulatory' AND tenant_id=21 AND actor_user_id=70007",Integer.class));
        assertThrows(org.springframework.transaction.IllegalTransactionStateException.class,()->transactionalAudit.logNumberingRegulatoryMutation(21,70007,"numbering:regulatory:post","{}"));
        assertThrows(IllegalStateException.class,()->transactions.execute(tx->regulatory(record->{}).post(regulatoryPosting("outer-post","outer-business"))));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->regulatory(record->clock.advance()).post(regulatoryPosting("expired-post","expired-business")));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM numbering_regulatory_ledger",Integer.class));
    }
    @Test void numberingRegulatoryHttpFinalQueryAndRevocation() throws Exception {
        enableNumberingRegulatory();var service=regulatory(record->{});service.post(regulatoryPosting("http-post","http-business"));var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new com.tiny.platform.numbering.web.RegulatoryNumberingController(service)).setControllerAdvice(new com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler(),new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/sys/numbering/regulatory/entries").param("ledgerBook","BOOK").param("fiscalPeriod","2026")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Cache-Control","no-store"));
        writer.update("DELETE FROM role_permission WHERE permission_id=277");mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/sys/numbering/regulatory/entries").param("ledgerBook","BOOK").param("fiscalPeriod","2026")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
    }
    @Test void numberingRegulatoryFreshCarrierMigration() throws Exception {numberingRegulatoryCarrierMigration(false);}
    @Test void numberingRegulatoryUpgradeCarrierMigration() throws Exception {numberingRegulatoryCarrierMigration(true);}
    private void numberingRegulatoryCarrierMigration(boolean existing) throws Exception {
        menuCarrierMigration(false);if(existing){jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(NULL,'PLATFORM','/sys/numbering/regulatory/entries','GET',1),(21,'TENANT','/sys/numbering/regulatory/entries','GET',1)");jdbc.update("INSERT INTO api_endpoint_permission_requirement(api_endpoint_id,requirement_group,permission_id) SELECT id,0,1 FROM api_endpoint WHERE uri='/sys/numbering/regulatory/entries'");}
        int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);for(int attempt=0;attempt<2;attempt++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/356-pbac-numbering-regulatory.yaml");migration.afterPropertiesSet();}
        assertEquals(5,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id JOIN permission p ON p.id=r.permission_id AND p.tenant_id=e.tenant_id WHERE e.tenant_id=21 AND e.uri LIKE '/sys/numbering/regulatory/%'",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id IS NULL AND uri='/sys/numbering/regulatory/entries'",Integer.class));assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }
    @Test void numberingRegulatoryPostingBindsStableActorAndCompleteReplay() throws Exception {
        enableNumberingRegulatory();var service=regulatory(record->{});var command=regulatoryPosting("posting-new","posting-business");var result=service.post(command);
        assertEquals(70007L,jdbc.queryForObject("SELECT posted_by_user_id FROM numbering_regulatory_ledger WHERE id=?",Long.class,result.id()));assertEquals(result.id(),service.post(command).id());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.post(regulatoryPosting("posting-new","other-business")));assertEquals(1,service.entries("BOOK","2026",1).size());
        jdbc.update("UPDATE role_assignment SET status='REVOKED' WHERE id=70001");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.post(command));
    }
    @Test void numberingRegulatoryFourEyesNeverInfersHistoricalRequester() throws Exception {
        enableNumberingRegulatory();var service=regulatory(record->{});var entry=service.post(regulatoryPosting("posting-new","posting-business"));var request=service.requestAction(new com.tiny.platform.numbering.api.RequestRegulatoryActionCommand(entry.id(),com.tiny.platform.numbering.api.RegulatoryActionType.VOID,"void reason","request-new",null));
        var command=new com.tiny.platform.numbering.api.ApproveRegulatoryActionCommand(request.id(),"decision-new",null,null,Map.of(),null);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.approveAction(command));regulatoryApprover();jdbc.update("UPDATE numbering_regulatory_governance SET requested_by_user_id=NULL WHERE id=?",request.id());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.approveAction(command));
        jdbc.update("UPDATE numbering_regulatory_governance SET requested_by_user_id=70007 WHERE id=?",request.id());assertEquals("APPROVED",service.approveAction(command).status());assertEquals("VOIDED",jdbc.queryForObject("SELECT status FROM numbering_regulatory_ledger WHERE id=?",String.class,entry.id()));assertEquals(70008L,jdbc.queryForObject("SELECT approved_by_user_id FROM numbering_regulatory_governance WHERE id=?",Long.class,request.id()));
    }
    @Test void numberingRegulatoryReversalKeepsAllocationAndLedgerBusinessIdentical() throws Exception {
        enableNumberingRegulatory();var service=regulatory(record->{});var entry=service.post(regulatoryPosting("posting-new","original-business"));var request=service.requestAction(new com.tiny.platform.numbering.api.RequestRegulatoryActionCommand(entry.id(),com.tiny.platform.numbering.api.RegulatoryActionType.REVERSE,"reversal reason","request-new",null));regulatoryApprover();
        var result=service.approveAction(new com.tiny.platform.numbering.api.ApproveRegulatoryActionCommand(request.id(),"decision-new","invoice","reversal-business",Map.of(),null));assertNotNull(result.resultLedgerEntryId());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM numbering_regulatory_ledger l JOIN document_number_allocation a ON a.id=l.allocation_id WHERE l.id=? AND l.business_id='reversal-business' AND a.business_id=l.business_id AND a.business_type=l.business_type",Integer.class,result.resultLedgerEntryId()));
        assertEquals("REVERSED",jdbc.queryForObject("SELECT status FROM numbering_regulatory_ledger WHERE id=?",String.class,entry.id()));
    }
    @Test void numberingRegulatoryAuditFailureRollsBackLedgerNumberAndHashHead() throws Exception {
        enableNumberingRegulatory();assertThrows(IllegalStateException.class,()->regulatory(record->{throw new IllegalStateException("audit unavailable");}).post(regulatoryPosting("failed-posting","failed-business")));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM numbering_regulatory_ledger",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM numbering_regulatory_audit",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM numbering_regulatory_audit_head",Integer.class));assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM document_number_allocation",Integer.class));
    }
    private void enableNumberingAllocationCommands() throws Exception {
        enableNumberingLedger();
        var schema=new String(new org.springframework.core.io.ClassPathResource("db/tiny-numbering-schema.sql").getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
        for(String statement:schema.split(";"))if(statement.stripLeading().matches("(?s)CREATE TABLE (document_number_rule|document_number_rule_version|sequence_allocation|document_number_replacement) .*"))jdbc.execute(statement);
        jdbc.execute("ALTER TABLE document_number_rule_version ADD encoding_mode VARCHAR(24) NOT NULL DEFAULT 'AUTO_OR_MANUAL',ADD duplicate_policy VARCHAR(32) NOT NULL DEFAULT 'REJECT',ADD gap_policy VARCHAR(32) NOT NULL DEFAULT 'ALLOW_WITH_AUDIT',ADD identifier_flag BOOLEAN NOT NULL DEFAULT TRUE");
        jdbc.execute("ALTER TABLE document_number_allocation ADD duplicate_policy VARCHAR(32) NOT NULL DEFAULT 'REJECT'");
        jdbc.update("INSERT INTO document_number_rule(id,tenant_id,rule_code,current_version_id,status,created_at,updated_at) VALUES(1,'21','RULE',1,'ENABLED',NOW(),NOW())");
        jdbc.update("INSERT INTO document_number_rule_version(id,tenant_id,rule_id,version_no,pattern,reset_cycle,timezone,status,created_at,updated_at) VALUES(1,'21',1,1,'N-{seq:4}','DAY','UTC','PUBLISHED',NOW(),NOW())");
        enableRegulatoryLedgerSchema();
        enableNumberingAllocationAuthority(false);
    }
    private void enableNumberingAllocationAuthority(boolean shared){
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());int id=266;
        for(String operation:(List.of("generate","manual","reserve","bind","release","void","replace"))){String action=((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((operation))){case "bind" -> Set.of("numbering.allocation.bind"); case "manual" -> Set.of("numbering.allocation.manual"); case "release" -> Set.of("numbering.allocation.release"); case "void" -> Set.of("numbering.allocation.void"); case "reserve" -> Set.of("numbering.allocation.reserve"); case "generate" -> Set.of("numbering.allocation.generate"); case "replace" -> Set.of("numbering.allocation.replace"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(?,?,TRUE,21)",id,action);if(shared){jdbc.update("UPDATE permission SET tenant_id=21 WHERE id=?",id);jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(70001,?,21)",id++);}else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(70001,?,21)",id++);rules.add(new PolicyModel.Policy("allocation-"+operation,new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),action,("numbering-allocation-command"),PolicyModel.Effect.ALLOW,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("proposedBusinessType"))),new PolicyModel.Text("invoice")),Set.of()));}
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.numbering.pbac.PbacNumberingAllocationCommands allocationCommands(java.util.function.Consumer<com.tiny.platform.numbering.pbac.PbacNumberingAllocationCommands.Mutation> mutations){
        var client=org.springframework.jdbc.core.simple.JdbcClient.create(source);
        var domain=new com.tiny.platform.numbering.core.DefaultNumberingService(()->TenantContext.getActiveTenantId().toString(),new com.tiny.platform.numbering.jdbc.JdbcDocumentNumberRuleProvider(client),new com.tiny.platform.numbering.jdbc.JdbcSequenceAllocator(client,manager),new com.tiny.platform.numbering.jdbc.JdbcDocumentNumberAllocationStore(client),clock,new com.tiny.platform.numbering.jdbc.JdbcDocumentNumberTransactionExecutor(manager),new com.tiny.platform.numbering.jdbc.JdbcNumberingRulePolicyProvider(client),com.tiny.platform.numbering.core.NumberingQuotaGuard.unlimited(),com.tiny.platform.numbering.core.NumberingAttributeResolver.none());
        return new com.tiny.platform.numbering.pbac.PbacNumberingAllocationCommands(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),domain,decisions::add,mutations);
    }
    @Test void numberingAllocationAttributesRejectUsernamesAndLegacyOrganizationFacts() throws Exception {
        enableNumberingAllocationCommands();var resolver=new com.tiny.platform.config.NumberingAttributeConfiguration().numberingAttributeResolver(source);
        assertEquals("member_70007",transactions.execute(tx->resolver.resolve("21","70007",Set.of("userCode"))).get("userCode"));
        assertThrows(IllegalStateException.class,()->transactions.execute(tx->resolver.resolve("21","member_70007",Set.of("userCode"))));
        assertThrows(IllegalStateException.class,()->transactions.execute(tx->resolver.resolve("21","70007",Set.of("organizationCode"))));
        assertThrows(IllegalStateException.class,()->transactions.execute(tx->resolver.resolve("22","70007",Set.of("userCode"))));
    }
    @Test void numberingAllocationDurableAuditAndExpiryAreAtomic() throws Exception {
        enableNumberingAllocationCommands();var mapper=new tools.jackson.databind.ObjectMapper();var command=new com.tiny.platform.numbering.api.RegisterManualNumberCommand("RULE","audited-manual","invoice","audit-business","AUDIT-1","reason");
        allocationCommands(record->transactionalAudit.logNumberingAllocationMutation(record.tenant(),record.actor(),record.action(),mapper.writeValueAsString(record))).registerManualAndBind(command);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE module='numbering-allocation' AND tenant_id=21 AND actor_user_id=70007",Integer.class));
        assertThrows(org.springframework.transaction.IllegalTransactionStateException.class,()->transactionalAudit.logNumberingAllocationMutation(21,70007,"numbering:allocation:manual","{}"));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->allocationCommands(record->clock.advance()).generateAndBind(new com.tiny.platform.numbering.api.GenerateNumberCommand("RULE","expired-new","invoice","expiry-business",Map.of())));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM document_number_allocation WHERE request_id='expired-new'",Integer.class));
    }
    @Test void numberingAllocationHttpRejectsRevokedAndWrongTenantCommands() throws Exception {
        enableNumberingAllocationCommands();var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new com.tiny.platform.numbering.web.NumberingOperationController(allocationCommands(record->{}),numberingLedger(decisions::add)))
            .setControllerAdvice(new com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler(),new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();
        String body="{\"requestId\":\"http-void\",\"reason\":\"void\"}";
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/sys/numbering/numbers/3/void").contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(body)).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/sys/numbering/numbers/2/void").contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(body)).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNoContent());
        writer.update("UPDATE role_assignment SET status='REVOKED' WHERE id=70001");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/sys/numbering/numbers/2/void").contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(body)).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
    }
    @Test void numberingAllocationFreshMigration() throws Exception {numberingAllocationMigration(false);}
    @Test void numberingAllocationUpgradeMigration() throws Exception {numberingAllocationMigration(true);}
    private void numberingAllocationMigration(boolean existing) throws Exception {
        menuCarrierMigration(false);
        if(existing){jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(NULL,'PLATFORM','/sys/numbering/numbers/manual','POST',1),(21,'TENANT','/sys/numbering/numbers/manual','POST',1)");jdbc.update("INSERT INTO api_endpoint_permission_requirement(api_endpoint_id,requirement_group,permission_id) SELECT id,0,1 FROM api_endpoint WHERE uri='/sys/numbering/numbers/manual'");}
        int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);
        for(int attempt=0;attempt<2;attempt++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/354-pbac-numbering-allocation.yaml");migration.afterPropertiesSet();}
        assertEquals(7,jdbc.queryForObject("SELECT COUNT(*) FROM permission WHERE tenant_id=21 AND permission_code IN('numbering:allocation:manual','numbering:allocation:generate','numbering:allocation:reserve','numbering:allocation:bind','numbering:allocation:release','numbering:allocation:void','numbering:allocation:replace')",Integer.class));
        assertEquals(4,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id JOIN permission p ON p.id=r.permission_id AND p.tenant_id=e.tenant_id WHERE e.tenant_id=21 AND e.method='POST' AND e.uri LIKE '/sys/numbering/numbers/%'",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id IS NULL AND uri='/sys/numbering/numbers/manual'",Integer.class));assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }
    @Test void numberingAllocationManualUsesStableActorAndRechecksReplay() throws Exception {
        enableNumberingAllocationCommands();var service=allocationCommands(record->{});var command=new com.tiny.platform.numbering.api.RegisterManualNumberCommand("RULE","manual-new","invoice","new","MANUAL-1","manual reason",new com.tiny.platform.numbering.api.NumberingFacade.Invocation("REST","forged-user",null));var result=service.registerManualAndBind(command);
        assertEquals("70007",jdbc.queryForObject("SELECT actor_id FROM document_number_allocation WHERE id=?",String.class,result.allocationId()));assertEquals(result,service.registerManualAndBind(command));
        jdbc.update("UPDATE role_assignment SET status='REVOKED' WHERE id=70001");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.registerManualAndBind(command));
    }
    @Test void numberingAllocationTransitionsAreCurrentTenantAndPolicyBound() throws Exception {
        enableNumberingAllocationCommands();var service=allocationCommands(record->{});
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.voidNumber(new com.tiny.platform.numbering.api.VoidNumberCommand(1,"hidden","void-hidden")));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.voidNumber(new com.tiny.platform.numbering.api.VoidNumberCommand(3,"foreign","void-foreign")));
        service.voidNumber(new com.tiny.platform.numbering.api.VoidNumberCommand(2,"void visible","void-visible"));assertEquals("VOIDED",jdbc.queryForObject("SELECT status FROM document_number_allocation WHERE id=2",String.class));
        assertThrows(IllegalStateException.class,()->transactions.execute(tx->{service.voidNumber(new com.tiny.platform.numbering.api.VoidNumberCommand(2,"outer","outer"));return null;}));
    }
    @Test void numberingAllocationAuditFailureRollsBackGeneratedSequenceAndAllocation() throws Exception {
        enableNumberingAllocationCommands();var service=allocationCommands(record->{throw new IllegalStateException("audit unavailable");});
        assertThrows(IllegalStateException.class,()->service.generateAndBind(new com.tiny.platform.numbering.api.GenerateNumberCommand("RULE","new-generated","invoice","new-business",Map.of())));
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM document_number_allocation",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM sequence_allocation",Integer.class));
    }
    @Test void numberingAllocationReserveBindReleaseAndReplacePreserveAtomicState() throws Exception {
        enableNumberingAllocationCommands();var service=allocationCommands(record->{});
        var reservation=service.reserve(new com.tiny.platform.numbering.api.ReserveNumberCommand("RULE","reserve-new","invoice",Map.of(),clock.instant().plusSeconds(300)));
        service.bind(new com.tiny.platform.numbering.api.BindNumberCommand(reservation.allocationId(),"invoice","bound-new","bind-new"));
        var replacement=service.replace(new com.tiny.platform.numbering.api.ReplaceNumberCommand(reservation.allocationId(),"RULE","replace-new","replacement",Map.of()));
        assertEquals("70007",jdbc.queryForObject("SELECT actor_id FROM document_number_allocation WHERE id=?",String.class,replacement.allocationId()));
        assertEquals("VOIDED",jdbc.queryForObject("SELECT status FROM document_number_allocation WHERE id=?",String.class,reservation.allocationId()));assertEquals(replacement.allocationId(),jdbc.queryForObject("SELECT replacement_allocation_id FROM document_number_replacement WHERE original_allocation_id=?",Long.class,reservation.allocationId()));
        var unused=service.reserve(new com.tiny.platform.numbering.api.ReserveNumberCommand("RULE","reserve-unused","invoice",Map.of(),clock.instant().plusSeconds(300)));service.release(new com.tiny.platform.numbering.api.ReleaseNumberCommand(unused.allocationId(),"unused","release-unused"));assertEquals("RELEASED",jdbc.queryForObject("SELECT status FROM document_number_allocation WHERE id=?",String.class,unused.allocationId()));
    }
    private void enableNumberingLedger()throws Exception{enableNumberingLedger(false);}
    private void enableNumberingLedger(boolean shared)throws Exception{
        if(!shared)enableRoleMembers(false);var schema=new String(new org.springframework.core.io.ClassPathResource("db/tiny-numbering-schema.sql").getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
        for(String statement:schema.split(";"))if(statement.stripLeading().matches("(?s)CREATE TABLE (sequence_state|document_number_allocation|document_number_allocation_history) .*"))jdbc.execute(statement);
        jdbc.execute("ALTER TABLE document_number_allocation ADD source_type VARCHAR(20) NOT NULL DEFAULT 'AUTO',ADD call_entry VARCHAR(32),ADD actor_id VARCHAR(128),ADD correlation_id VARCHAR(128),ADD node_id VARCHAR(128)");
        jdbc.update("INSERT INTO document_number_allocation(id,tenant_id,rule_code,rule_version,request_id,request_fingerprint,business_type,business_id,document_number,sequence_value,period_key,status,created_at) VALUES(1,'21','RULE',1,'r1',REPEAT('a',64),'secret','b1','HIDDEN',1,'2026','BOUND',NOW()),(2,'21','RULE',1,'r2',REPEAT('b',64),'invoice','b2','=1+1',2,'2026','BOUND',NOW()),(3,'22','RULE',1,'r3',REPEAT('c',64),'invoice','b3','FOREIGN',3,'2026','BOUND',NOW())");
        jdbc.update("INSERT INTO document_number_allocation_history(id,tenant_id,allocation_id,target_status,request_id,request_fingerprint,reason,created_at) VALUES(1,'21',1,'BOUND','h1',REPEAT('a',64),'hidden',NOW()),(2,'21',2,'BOUND','h2',REPEAT('b',64),'visible',NOW()),(3,'22',2,'BOUND','h3',REPEAT('c',64),'foreign',NOW())");
        jdbc.update("INSERT INTO sequence_state(id,tenant_id,namespace,sequence_key,period_key,partition_key,current_value,version,created_at,updated_at) VALUES(1,'21','hidden','RULE','2026','',99,1,NOW(),NOW()),(2,'21','document','RULE','2026','',2,1,NOW(),NOW()),(3,'22','document','RULE','2026','',3,1,NOW(),NOW())");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());int id=262;
        for(String operation:List.of("list","history","export","sequences")){String action=((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((operation))){case "export" -> Set.of("numbering.ledger.export"); case "list" -> Set.of("numbering.ledger.list"); case "sequences" -> Set.of("numbering.ledger.sequences"); case "history" -> Set.of("numbering.ledger.history"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(?,?,TRUE,21)",id,action);if(shared){jdbc.update("UPDATE permission SET tenant_id=21 WHERE id=?",id);jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(70001,?,21)",id++);}else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(70001,?,21)",id++);rules.add(new PolicyModel.Policy("ledger-"+operation,new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),action,(switch((operation)){case "history"->"numbering-allocation-history";case "sequences"->"numbering-sequence";default->"numbering-allocation";}),PolicyModel.Effect.ALLOW,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(operation.equals("sequences")?"namespace":"businessType"))),new PolicyModel.Text(operation.equals("sequences")?"document":"invoice")),Set.of()));}
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.numbering.pbac.PbacNumberingLedgerQueries numberingLedger(java.util.function.Consumer<PbacExecutionService.AuditRecord> audit){return new com.tiny.platform.numbering.pbac.PbacNumberingLedgerQueries(source,manager,policies,registry,clock,ZoneOffset.UTC,new tools.jackson.databind.ObjectMapper(),audit);}
    @Test void numberingLedgerHttpUsesFinalQueriesAndIndependentExport() throws Exception {
        enableNumberingLedger();
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new com.tiny.platform.numbering.web.NumberingOperationController(mock(com.tiny.platform.numbering.api.NumberingFacade.class),numberingLedger(decisions::add)))
            .setControllerAdvice(new com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler(),new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/sys/numbering/numbers").param("limit","1"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Cache-Control","no-store"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$[0].allocationId").value(2));
        writer.update("DELETE FROM role_permission WHERE permission_id=264");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/sys/numbering/numbers/export"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/sys/numbering/numbers/2/history"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
    }
    @Test void numberingLedgerMetadataRejectsUnknownMethodsAliasesAndInvalidIds() {
        for(String path:List.of("/sys/numbering/numbers/0/history","/sys/numbering/numbers/9223372036854775808/history","/sys/numbering/numbers/export/","/sys/numbering/numbers/unknown"))
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("NumberingLedger").resolve(new org.springframework.mock.web.MockHttpServletRequest("GET",path)).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("NumberingLedger").resolve(new org.springframework.mock.web.MockHttpServletRequest("POST","/sys/numbering/numbers/export")).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("NumberingLedger").resolve(new org.springframework.mock.web.MockHttpServletRequest("GET","/sys/numbering/numbers/2/history")).isPresent());
    }
    @Test void numberingLedgerFreshMigration() throws Exception { numberingLedgerMigration(false); }
    @Test void numberingLedgerUpgradeMigration() throws Exception { numberingLedgerMigration(true); }
    private void numberingLedgerMigration(boolean existing) throws Exception {
        menuCarrierMigration(false);
        if (existing) {
            jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(NULL,'PLATFORM','/sys/numbering/numbers','GET',1),(21,'TENANT','/sys/numbering/numbers','GET',1)");
            jdbc.update("INSERT INTO api_endpoint_permission_requirement(api_endpoint_id,requirement_group,permission_id) SELECT id,0,1 FROM api_endpoint WHERE uri='/sys/numbering/numbers'");
        }
        int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);
        for(int attempt=0;attempt<2;attempt++) { var migration=new SpringLiquibase(); migration.setDataSource(source); migration.setChangeLog("classpath:db/changelog/353-pbac-numbering-ledger.yaml"); migration.afterPropertiesSet(); }
        assertEquals(4,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id JOIN permission p ON p.id=r.permission_id AND p.tenant_id=e.tenant_id WHERE e.tenant_id=21 AND p.permission_code IN('numbering:allocation:list','numbering:allocation:history:read','numbering:allocation:export','numbering:sequence:read')",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id IS NULL AND uri='/sys/numbering/numbers'",Integer.class));
        assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }
    @Test void numberingLedgerFiltersBeforePaginationAndSeparatesTenantFacts()throws Exception{
        enableNumberingLedger();var service=numberingLedger(decisions::add);assertEquals(List.of(2L),service.listAllocations(null,null,null,null,null,null,null,1,0).stream().map(com.tiny.platform.numbering.api.NumberAllocationRecord::allocationId).toList());assertTrue(service.listHistory(1).isEmpty());assertEquals(List.of("visible"),service.listHistory(2).stream().map(com.tiny.platform.numbering.api.NumberAllocationHistoryRecord::reason).toList());assertEquals(List.of(2L),service.listSequenceStates(null,1,0).stream().map(com.tiny.platform.numbering.api.SequenceStateRecord::stateId).toList());assertTrue(service.listAllocations(null,null,"%",null,null,null,null,20,0).isEmpty());
    }
    @Test void numberingLedgerExportIsIndependentAndNeutralizesFormulaCells()throws Exception{
        enableNumberingLedger();var service=numberingLedger(decisions::add);String csv=service.exportAllocations(null,null,null,null,null,null,null);assertTrue(csv.contains("'=1+1"));assertFalse(csv.contains("HIDDEN"));assertFalse(csv.contains("FOREIGN"));jdbc.update("DELETE FROM role_permission WHERE permission_id=264");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.exportAllocations(null,null,null,null,null,null,null));assertEquals(1,service.listAllocations(null,null,null,null,null,null,null,20,0).size());
    }
    @Test void numberingLedgerRejectsWrongScopeOuterSnapshotsAndCommittedRevocation()throws Exception{
        enableNumberingLedger();var service=numberingLedger(decisions::add);assertThrows(IllegalStateException.class,()->transactions.execute(tx->service.listHistory(2)));TenantContext.setActiveScopeType("PLATFORM");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.listHistory(2));TenantContext.setActiveScopeType("TENANT");jdbc.update("UPDATE role_assignment SET status='REVOKED' WHERE id=70001");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.listHistory(2));
    }
    @Test void numberingLedgerAuditAndFreshnessFailureCannotReturnRows()throws Exception{
        enableNumberingLedger();assertThrows(IllegalStateException.class,()->numberingLedger(record->{throw new IllegalStateException("audit unavailable");}).listHistory(2));assertThrows(RuntimeException.class,()->numberingLedger(record->clock.advance()).listHistory(2));assertThrows(IllegalArgumentException.class,()->numberingLedger(decisions::add).listAllocations(null,null,null,null,null,null,null,201,0));
    }
    private void enableNumberingRules(boolean tenant) throws Exception {enableNumberingRules(tenant,false);}
    private void enableNumberingRules(boolean tenant,boolean shared) throws Exception {
        String schema=new String(new org.springframework.core.io.ClassPathResource("db/tiny-numbering-schema.sql").getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
        for(String statement:schema.split(";",3)) {if(statement.contains("CREATE TABLE document_number_rule"))jdbc.execute(statement);else break;}
        jdbc.execute("ALTER TABLE document_number_rule DROP INDEX uk_document_number_rule_tenant_code,MODIFY tenant_id VARCHAR(64) NULL,ADD normalized_tenant_id VARCHAR(64) GENERATED ALWAYS AS(COALESCE(tenant_id,'__PLATFORM_TEMPLATE__')) STORED,ADD UNIQUE KEY uk_document_number_rule_scope_code(normalized_tenant_id,rule_code)");
        jdbc.execute("ALTER TABLE document_number_rule_version MODIFY tenant_id VARCHAR(64) NULL,ADD version_lock BIGINT NOT NULL DEFAULT 0,ADD encoding_mode VARCHAR(24) NOT NULL DEFAULT 'AUTO',ADD duplicate_policy VARCHAR(32) NOT NULL DEFAULT 'REJECT',ADD gap_policy VARCHAR(32) NOT NULL DEFAULT 'ALLOW_WITH_AUDIT',ADD synchronization_policy VARCHAR(32) NOT NULL DEFAULT 'SNAPSHOT_ON_GENERATE',ADD identifier_flag BOOLEAN NOT NULL DEFAULT TRUE");
        jdbc.execute(new String(new org.springframework.core.io.ClassPathResource("db/tiny-numbering-structured-rule-002.sql").getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));jdbc.execute("ALTER TABLE document_number_rule_element MODIFY tenant_id VARCHAR(64) NULL");
        jdbc.execute("CREATE TABLE numbering_rule_administration_audit(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id VARCHAR(64),rule_code VARCHAR(64),version_no INT,action VARCHAR(40),reason VARCHAR(500),before_snapshot LONGTEXT,after_snapshot LONGTEXT,call_entry VARCHAR(32),actor_id VARCHAR(128),correlation_id VARCHAR(128),node_id VARCHAR(128),created_at DATETIME(6)) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE numbering_rule_publication_schedule(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id VARCHAR(64) NOT NULL,rule_code VARCHAR(64) NOT NULL,version_no INT NOT NULL,expected_lock_version BIGINT NOT NULL,publish_at DATETIME(6) NOT NULL,status VARCHAR(16) NOT NULL,attempts INT NOT NULL DEFAULT 0,lease_until DATETIME(6),lease_token CHAR(32),requested_by_user_id BIGINT,last_error VARCHAR(500),completed_at DATETIME(6),created_at DATETIME(6) NOT NULL,updated_at DATETIME(6) NOT NULL,UNIQUE KEY uk_schedule(tenant_id,rule_code,version_no)) ENGINE=InnoDB");
        if(tenant&&!shared)enableRoleMembers(false);
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());int id=100;
        for(var operation:ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("numbering.audit.list","numbering.rule.copy","numbering.rule.delete","numbering.rule.detailed-preview","numbering.rule.list","numbering.rule.preview","numbering.rule.publish","numbering.rule.retire","numbering.rule.save","numbering.rule.save-structured","numbering.rule.schedule","numbering.rule.scheduled-publish","numbering.rule.structured","numbering.rule.update-structured","numbering.rule.versions")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()) {
            jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(?,?,TRUE,?)",id,operation.action(),tenant?21:0);if(shared){jdbc.update("UPDATE permission SET tenant_id=21 WHERE id=?",id);jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(?,?,?)",70001,id++,21);}else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(?,?,?)",tenant?70001:1,id++,tenant?21:0);
            rules.add(new PolicyModel.Policy("numbering-"+id,new PolicyModel.Scope(tenant?PolicyModel.ScopeKind.TENANT:PolicyModel.ScopeKind.PLATFORM,tenant?"21":"platform"),operation.action(),operation.resourceType(),PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        }
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private void ensureOwnedDurableSourceSchema()throws Exception{
            if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='permission' AND column_name='tenant_id'",Integer.class)==0){jdbc.execute("ALTER TABLE permission ADD tenant_id BIGINT");jdbc.update("UPDATE permission SET tenant_id=NULLIF(normalized_tenant_id,0)");}
            if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='role_permission' AND column_name='tenant_id'",Integer.class)==0){jdbc.execute("ALTER TABLE role_permission ADD tenant_id BIGINT");jdbc.update("UPDATE role_permission SET tenant_id=NULLIF(normalized_tenant_id,0)");}
            jdbc.execute("CREATE TABLE IF NOT EXISTS tenant(id BIGINT PRIMARY KEY,enabled BOOLEAN,lifecycle_status VARCHAR(16),expires_at DATETIME)");
            jdbc.execute("CREATE TABLE IF NOT EXISTS tenant_user(id BIGINT PRIMARY KEY,user_id BIGINT,tenant_id BIGINT,status VARCHAR(16),joined_at DATETIME,left_at DATETIME,INDEX idx_tenant_user_tenant_status(tenant_id,status))");
            if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='tenant_user' AND column_name='revision'",Integer.class)==0){
                var membershipMigration=new SpringLiquibase();membershipMigration.setDataSource(source);membershipMigration.setChangeLog("classpath:db/changelog/361-tenant-membership-revision.yaml");membershipMigration.afterPropertiesSet();
            }
            if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='pbac_delegation'",Integer.class)==0){
            jdbc.execute("DROP TABLE pbac_grant_condition");
            for(String file:List.of("386-pbac-durable-delegation-source-proof.yaml","389-pbac-workload-principal.yaml","394-pbac-schedule-consent.yaml","519-workload-independent-source.yaml","520-workload-source-governance.yaml")){
                var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/"+file);migration.afterPropertiesSet();
            }
            }
            // Explicit predicates are fixture-owned, not a production grant fallback.
            jdbc.update("INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) SELECT rp.id,'{\"kind\":\"constant\",\"value\":true}',0 FROM role_permission rp LEFT JOIN pbac_grant_condition c ON c.role_permission_id=rp.id WHERE c.role_permission_id IS NULL");
    }
    private com.tiny.platform.identityaccess.application.port.DelegationAuthority numberingPublicationDelegation;
    private com.tiny.platform.identityaccess.application.port.DelegationAuthority nativeNumberingPublicationDelegation() {
        if(numberingPublicationDelegation!=null)return numberingPublicationDelegation;
        try {
            ensureOwnedDurableSourceSchema();
            var publicationMigration=new SpringLiquibase();publicationMigration.setDataSource(source);publicationMigration.setChangeLog("classpath:db/changelog/417-native-numbering-publication-authorization.yaml");publicationMigration.afterPropertiesSet();
            String secret="owned-numbering-publication-workload-secret-32-bytes";
            String digest=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            jdbc.update("INSERT INTO pbac_workload_principal(principal_id,credential_digest,enabled,revision,expires_at) VALUES('numbering-publication-worker',?,TRUE,0,'2099-01-01')",digest);
            WorkloadSourceFixture.install(jdbc,"numbering-publication-worker",digest,List.of(new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcWorkloadSourceStore.Grant(0,"TENANT",21L,"numbering:rule:publish","numbering-rule","{\"kind\":\"constant\",\"value\":true}")),clock.instant().minusSeconds(60),clock.instant().plusSeconds(3600));
            var tokens=new com.tiny.platform.core.oauth.security.TokenSecurityStateService(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(source));
            var resolver=new com.tiny.platform.numbering.pbac.NumberingPublicationResourceResolver(source,ZoneOffset.UTC,com.tiny.platform.testsupport.OperationConfigurationFixture.load());
            var current=new com.tiny.platform.core.oauth.security.pbac.JdbcDelegationCurrentAuthority(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(source,ZoneOffset.UTC),tokens,policies,registry,List.of(resolver),new com.tiny.platform.core.oauth.security.pbac.WorkloadCredentialAuthenticator(Map.of("numbering-publication-worker",secret)),new tools.jackson.databind.ObjectMapper(),clock,ZoneOffset.UTC,decisions::addAll);
            numberingPublicationDelegation=new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcDelegationAuthority(source,current,clock,ZoneOffset.UTC);
            return numberingPublicationDelegation;
        }catch(Exception failure){throw new IllegalStateException("Owned native publication delegation setup failed",failure);}
    }
    private com.tiny.platform.numbering.pbac.PbacNumberingRuleAdministration numberingRules(com.tiny.platform.numbering.pbac.PbacNumberingRuleAdministration.MutationAudit audit) {
        var client=org.springframework.jdbc.core.simple.JdbcClient.create(source);
        return new com.tiny.platform.numbering.pbac.PbacNumberingRuleAdministration(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),new tools.jackson.databind.ObjectMapper(),decisions::add,audit,
            new com.tiny.platform.numbering.jdbc.JdbcDocumentNumberRuleAdministrationStore(client,manager),new com.tiny.platform.numbering.jdbc.JdbcScheduledRulePublicationStore(client,manager),new com.tiny.platform.numbering.jdbc.JdbcRuleAdministrationAuditStore(client),new com.tiny.platform.numbering.jdbc.JdbcDocumentNumberTransactionExecutor(manager),com.tiny.platform.numbering.core.NumberingQuotaGuard.unlimited(),nativeNumberingPublicationDelegation(),new com.tiny.platform.accesscontrol.spring.pbac.NativeOriginalAuthenticationRiskProvider(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcOriginalCredentialTransactionFence(source,clock,ZoneOffset.UTC),clock));
    }
    private com.tiny.platform.numbering.api.SaveNumberingRuleDraftCommand numberingDraft(String code) {return new com.tiny.platform.numbering.api.SaveNumberingRuleDraftCommand(code,"N-{seq:4}","DAY","UTC",1,1,null,Set.of());}
    @Test void numberingRulesCurrentPolicyFiltersBeforePaginationAndAuditIsIndependent() throws Exception {
        enableNumberingRules(false);var rules=numberingRules((tenant,actor,action,epoch,before,after)->{});rules.saveDraft(numberingDraft("VISIBLE"));rules.saveDraft(numberingDraft("HIDDEN"));
        var active=transactions.execute(tx->policies.readActiveForExecution());var policy=new ArrayList<>(active.policies());policy.add(new PolicyModel.Policy("hide-numbering",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),"numbering:rule:read","numbering-rule",PolicyModel.Effect.DENY,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("code"))),new PolicyModel.Text("HIDDEN")),Set.of()));policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,policy,active.platformConstraints()),"fixture-publisher");
        assertEquals("VISIBLE",rules.listRules(0,1).getFirst().ruleCode());assertTrue(rules.listRules(1,1).isEmpty());assertTrue(rules.listVersions("HIDDEN").isEmpty());assertThrows(PbacExecutionService.AuthorizationRejected.class,()->rules.getStructuredVersion("HIDDEN",1));
        jdbc.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id IN(SELECT id FROM permission WHERE permission_code='numbering:rule:audit:read')");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->rules.listAudits(null,null,10,0));assertEquals(1,rules.listRules(0,10).size());
    }
    @Test void numberingRulesAtomicAuditFailureAndRevocationPreventMutation() throws Exception {
        enableNumberingRules(false);var rules=numberingRules((tenant,actor,action,epoch,before,after)->{});var created=rules.saveDraft(numberingDraft("RULE"));assertEquals("N-0001",rules.preview(new com.tiny.platform.numbering.api.PreviewNumberingRuleCommand("RULE",1,1,Map.of(),clock.instant())));
        var failing=numberingRules((tenant,actor,action,epoch,before,after)->{throw new IllegalStateException("audit unavailable");});assertThrows(IllegalStateException.class,()->failing.publish(new com.tiny.platform.numbering.api.PublishNumberingRuleCommand("RULE",1,created.lockVersion())));assertEquals("DRAFT",jdbc.queryForObject("SELECT status FROM document_number_rule_version",String.class));
        writer.update("UPDATE role_assignment SET status='REVOKED' WHERE id=1");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->rules.saveDraft(numberingDraft("OTHER")));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM document_number_rule",Integer.class));
    }
    @Test void numberingRulesTenantAndPlatformOwnersNeverMix() throws Exception {
        enableNumberingRules(true);var rules=numberingRules((tenant,actor,action,epoch,before,after)->{});rules.saveDraft(numberingDraft("OWN"));jdbc.update("INSERT INTO document_number_rule(tenant_id,rule_code,status,lock_version,created_at,updated_at) VALUES('22','OTHER','DISABLED',0,NOW(),NOW()),(NULL,'PLATFORM','DISABLED',0,NOW(),NOW())");assertEquals(List.of("OWN"),rules.listRules(0,10).stream().map(com.tiny.platform.numbering.api.NumberingRuleSummary::ruleCode).toList());
        assertTrue(rules.listVersions("OTHER").isEmpty());TenantContext.setActiveTenantId(22L);TenantContext.setActiveScopeId(22L);assertThrows(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected.class,()->rules.listRules(0,10));
    }
    private record NativePublicationFixture(com.tiny.platform.numbering.pbac.PbacNumberingRuleAdministration rules,com.tiny.platform.numbering.core.ScheduledPublication claim) {}
    private NativePublicationFixture pendingNativePublication(String code)throws Exception {
        enableNumberingRules(true);var rules=numberingRules((tenant,actor,action,epoch,before,after)->{});var draft=rules.saveDraft(numberingDraft(code));
        rules.schedulePublication(new com.tiny.platform.numbering.api.ScheduleRulePublicationCommand(code,1,draft.lockVersion(),clock.instant().plusSeconds(1)));clock.advance();
        var store=new com.tiny.platform.numbering.jdbc.JdbcScheduledRulePublicationStore(org.springframework.jdbc.core.simple.JdbcClient.create(source),manager);
        var claim=store.claimDue(clock.instant(),clock.instant().plusSeconds(300)).orElseThrow();SecurityContextHolder.clearContext();com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();TenantContext.clear();return new NativePublicationFixture(rules,claim);
    }
    private void assertPublicationUnchanged(){assertEquals("DRAFT",jdbc.queryForObject("SELECT status FROM document_number_rule_version",String.class));assertEquals("RUNNING",jdbc.queryForObject("SELECT status FROM numbering_rule_publication_schedule",String.class));assertNull(jdbc.queryForObject("SELECT completed_at FROM numbering_rule_publication_schedule",java.sql.Timestamp.class));}
    @Test void numberingPublicationOriginalSourceCannotBeReplacedByRegrant()throws Exception {
        var fixture=pendingNativePublication("ABA");long permission=jdbc.queryForObject("SELECT id FROM permission WHERE permission_code='numbering:rule:publish'",Long.class);
        long original=jdbc.queryForObject("SELECT id FROM role_permission WHERE role_id=70001 AND permission_id=?",Long.class,permission);
        jdbc.update("DELETE FROM role_permission WHERE id=?",original);jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id,normalized_tenant_id) VALUES(70001,?,21,21)",permission);
        assertNotEquals(original,jdbc.queryForObject("SELECT id FROM role_permission WHERE role_id=70001 AND permission_id=?",Long.class,permission));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->fixture.rules().execute(fixture.claim()));assertPublicationUnchanged();
    }
    @Test void numberingPublicationFrozenDefinitionRejectsChangedPattern()throws Exception {
        var fixture=pendingNativePublication("INPUT");jdbc.update("UPDATE document_number_rule_version SET pattern='DIFFERENT-{seq:4}'");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->fixture.rules().execute(fixture.claim()));assertPublicationUnchanged();
    }
    @Test void numberingPublicationWorkerRevocationCannotUseOriginalUserAlone()throws Exception {
        var fixture=pendingNativePublication("WORKLOAD");WorkloadSourceFixture.revoke(jdbc,jdbc.queryForObject("SELECT current_source_id FROM pbac_workload_source_head WHERE principal_id='numbering-publication-worker'",String.class),clock.instant());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->fixture.rules().execute(fixture.claim()));assertPublicationUnchanged();
    }
    @Test void numberingPublicationStrongResetRejectsOriginalProofWithoutAmbientLogin()throws Exception {
        var fixture=pendingNativePublication("STRONG");jdbc.update("UPDATE user_token_security_state SET token_version=token_version+1 WHERE user_id=70007 AND scope_type='GLOBAL'");
        assertThrows(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected.class,()->fixture.rules().execute(fixture.claim()));assertPublicationUnchanged();
        assertNull(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current());assertNull(SecurityContextHolder.getContext().getAuthentication());
    }
    @Test void numberingPublicationOriginalDelegationIdentityCannotBeReplaced()throws Exception {
        var fixture=pendingNativePublication("IMMUTABLE");
        assertThrows(org.springframework.dao.DataAccessException.class,()->jdbc.update("UPDATE numbering_publication_authorization SET input_hash=REPEAT('f',64)"));
        fixture.rules().execute(fixture.claim());assertEquals("PUBLISHED",jdbc.queryForObject("SELECT status FROM document_number_rule_version",String.class));
    }
    @Test void numberingScheduledPublicationUsesStoredOriginAndAtomicCompletion() throws Exception {
        enableNumberingRules(true);var rules=numberingRules((tenant,actor,action,epoch,before,after)->{});var draft=rules.saveDraft(numberingDraft("SCHEDULED"));
        long id=rules.schedulePublication(new com.tiny.platform.numbering.api.ScheduleRulePublicationCommand("SCHEDULED",1,draft.lockVersion(),clock.instant().plusSeconds(1)));
        assertEquals(70007L,jdbc.queryForObject("SELECT requested_by_user_id FROM numbering_rule_publication_schedule WHERE id=?",Long.class,id));clock.advance();
        var store=new com.tiny.platform.numbering.jdbc.JdbcScheduledRulePublicationStore(org.springframework.jdbc.core.simple.JdbcClient.create(source),manager);
        var claim=store.claimDue(clock.instant(),clock.instant().plusSeconds(300)).orElseThrow();SecurityContextHolder.clearContext();com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();TenantContext.clear();
        rules.execute(new com.tiny.platform.numbering.core.ScheduledPublication(claim.scheduleId(),"22","FORGED",999,999,claim.leaseToken()));
        assertEquals("PUBLISHED",jdbc.queryForObject("SELECT status FROM document_number_rule_version",String.class));assertEquals("COMPLETED",jdbc.queryForObject("SELECT status FROM numbering_rule_publication_schedule",String.class));
        assertNull(SecurityContextHolder.getContext().getAuthentication());assertNull(TenantContext.getActiveTenantId());
    }
    @Test void numberingScheduledPublicationRechecksRevocationAndFencesExpiredWorker() throws Exception {
        enableNumberingRules(true);var rules=numberingRules((tenant,actor,action,epoch,before,after)->{});var draft=rules.saveDraft(numberingDraft("SCHEDULED"));
        rules.schedulePublication(new com.tiny.platform.numbering.api.ScheduleRulePublicationCommand("SCHEDULED",1,draft.lockVersion(),clock.instant().plusSeconds(1)));clock.advance();
        var store=new com.tiny.platform.numbering.jdbc.JdbcScheduledRulePublicationStore(org.springframework.jdbc.core.simple.JdbcClient.create(source),manager);
        var stale=store.claimDue(clock.instant(),clock.instant().plusSeconds(1)).orElseThrow();clock.advance();var current=store.claimDue(clock.instant(),clock.instant().plusSeconds(300)).orElseThrow();
        assertNotEquals(stale.leaseToken(),current.leaseToken());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->rules.execute(stale));store.fail(stale,"stale",clock.instant());assertEquals("RUNNING",jdbc.queryForObject("SELECT status FROM numbering_rule_publication_schedule",String.class));
        jdbc.update("UPDATE role_assignment SET status='REVOKED' WHERE id=70001");SecurityContextHolder.clearContext();com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();TenantContext.clear();assertThrows(org.springframework.security.access.AccessDeniedException.class,()->rules.execute(current));
        assertEquals("DRAFT",jdbc.queryForObject("SELECT status FROM document_number_rule_version",String.class));assertEquals("RUNNING",jdbc.queryForObject("SELECT status FROM numbering_rule_publication_schedule",String.class));
    }
    @Test void numberingScheduledPublicationAuditFailureRollsBackBusinessAndCompletion() throws Exception {
        enableNumberingRules(true);var rules=numberingRules((tenant,actor,action,epoch,before,after)->{});var draft=rules.saveDraft(numberingDraft("SCHEDULED"));rules.schedulePublication(new com.tiny.platform.numbering.api.ScheduleRulePublicationCommand("SCHEDULED",1,draft.lockVersion(),clock.instant().plusSeconds(1)));clock.advance();
        var store=new com.tiny.platform.numbering.jdbc.JdbcScheduledRulePublicationStore(org.springframework.jdbc.core.simple.JdbcClient.create(source),manager);var claim=store.claimDue(clock.instant(),clock.instant().plusSeconds(300)).orElseThrow();
        SecurityContextHolder.clearContext();com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();TenantContext.clear();var failing=numberingRules((tenant,actor,action,epoch,before,after)->{throw new IllegalStateException("audit unavailable");});assertThrows(IllegalStateException.class,()->failing.execute(claim));
        assertEquals("DRAFT",jdbc.queryForObject("SELECT status FROM document_number_rule_version",String.class));assertEquals("RUNNING",jdbc.queryForObject("SELECT status FROM numbering_rule_publication_schedule",String.class));assertNull(jdbc.queryForObject("SELECT completed_at FROM numbering_rule_publication_schedule",java.sql.Timestamp.class));
    }
    @Test void numberingPublicationChecksRetirementOfPreviousVersion() throws Exception {
        enableNumberingRules(false);var rules=numberingRules((tenant,actor,action,epoch,before,after)->{});var first=rules.saveDraft(numberingDraft("REPLACE"));rules.publish(new com.tiny.platform.numbering.api.PublishNumberingRuleCommand("REPLACE",1,first.lockVersion()));var second=rules.saveDraft(numberingDraft("REPLACE"));
        var active=transactions.execute(tx->policies.readActiveForExecution());var policy=new ArrayList<>(active.policies());policy.add(new PolicyModel.Policy("protect-current",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),"numbering:rule:publish","numbering-rule",PolicyModel.Effect.DENY,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("proposedStatus"))),new PolicyModel.Text("RETIRED")),Set.of()));policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,policy,active.platformConstraints()),"fixture-publisher");
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->rules.publish(new com.tiny.platform.numbering.api.PublishNumberingRuleCommand("REPLACE",second.version(),second.lockVersion())));assertEquals(List.of("PUBLISHED","DRAFT"),jdbc.queryForList("SELECT status FROM document_number_rule_version ORDER BY version_no",String.class));assertEquals(1,jdbc.queryForObject("SELECT v.version_no FROM document_number_rule r JOIN document_number_rule_version v ON v.id=r.current_version_id",Integer.class));
    }
    @Test void numberingScheduledPublicationNeverFabricatesRecentAuthentication() throws Exception {
        enableNumberingRules(true);var rules=numberingRules((tenant,actor,action,epoch,before,after)->{});var draft=rules.saveDraft(numberingDraft("SCHEDULED"));rules.schedulePublication(new com.tiny.platform.numbering.api.ScheduleRulePublicationCommand("SCHEDULED",1,draft.lockVersion(),clock.instant().plusSeconds(1)));clock.advance();
        var store=new com.tiny.platform.numbering.jdbc.JdbcScheduledRulePublicationStore(org.springframework.jdbc.core.simple.JdbcClient.create(source),manager);var claim=store.claimDue(clock.instant(),clock.instant().plusSeconds(300)).orElseThrow();
        var active=transactions.execute(tx->policies.readActiveForExecution());var constraints=new ArrayList<>(active.platformConstraints());constraints.add(new PolicyModel.PlatformConstraint("numbering-job-mfa","numbering:rule:publish","numbering-rule",new PolicyModel.Not(new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text("RECENT")))));policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,active.policies(),constraints),"fixture-publisher");
        SecurityContextHolder.clearContext();com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();TenantContext.clear();assertThrows(PbacExecutionService.AuthorizationRejected.class,()->rules.execute(claim));assertEquals("DRAFT",jdbc.queryForObject("SELECT status FROM document_number_rule_version",String.class));
    }
    @Test void navigationCarrierFreshMigrationDoesNotGrantRoles() throws Exception {navigationCarrierMigration(false);}
    @Test void navigationCarrierUpgradeReplacesOldBindingWithoutGrantingRoles() throws Exception {navigationCarrierMigration(true);}
    private void navigationCarrierMigration(boolean existing) throws Exception {
        menuCarrierMigration(existing);
        if(existing){
            jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(21,'TENANT','/sys/menus/tree','GET',1)");
            jdbc.update("INSERT INTO api_endpoint_permission_requirement(api_endpoint_id,requirement_group,permission_id) SELECT id,1,1 FROM api_endpoint WHERE uri='/sys/menus/tree'");
        }
        int before=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);
        for(int attempt=0;attempt<2;attempt++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/344-pbac-menu-navigation.yaml");migration.afterPropertiesSet();}
        for(String owner:List.of("e.tenant_id IS NULL","e.tenant_id=21")){
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN permission p ON p.id=e.required_permission_id AND p.tenant_id <=> e.tenant_id WHERE "+owner+" AND e.uri='/sys/menus/tree' AND e.method='GET' AND p.permission_code='navigation:menu:read'",Integer.class));
        }
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement r JOIN api_endpoint e ON e.id=r.api_endpoint_id JOIN permission p ON p.id=r.permission_id WHERE e.uri='/sys/menus/tree' AND p.permission_code='navigation:menu:read' AND r.requirement_group=0 AND r.negated=FALSE",Integer.class));
        assertEquals(before,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }
    @Test void menuCarriersMigrateFreshWithoutImplicitGrants() throws Exception {menuCarrierMigration(false);}
    @Test void menuCarriersUpgradeBindingsWithoutWideningRequirementGroups() throws Exception {menuCarrierMigration(true);}
    private void menuCarrierMigration(boolean existing) throws Exception {
        dictionaryCarrierMigration(false);
        jdbc.execute("ALTER TABLE menu ADD parent_id BIGINT DEFAULT 0");
        jdbc.execute("CREATE TABLE tenant(id BIGINT PRIMARY KEY)");jdbc.update("INSERT INTO tenant VALUES(21)");
        if(existing) {
            jdbc.update("INSERT INTO permission(permission_code,enabled,tenant_id) VALUES('system:menu:list',TRUE,21)");
            long old=jdbc.queryForObject("SELECT id FROM permission WHERE permission_code='system:menu:list'",Long.class);
            jdbc.update("INSERT INTO menu(id,tenant_id,path,required_permission_id) VALUES(90,21,'/system/menu',?)",old);
            jdbc.update("INSERT INTO menu_permission_requirement(tenant_id,menu_id,requirement_group,sort_order,permission_id,negated) VALUES(21,90,3,1,?,FALSE),(21,90,3,2,1,TRUE)",old);
            jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(21,'TENANT','/sys/menus','GET',?)",old);
            jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(21,'TENANT','/sys/menus/parent/{id}','GET',?)",old);
            jdbc.update("INSERT INTO api_endpoint_permission_requirement(api_endpoint_id,requirement_group,permission_id) SELECT id,1,? FROM api_endpoint WHERE uri LIKE '/sys/menus%'",old);
        }
        int before=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);
        for(int attempt=0;attempt<2;attempt++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/342-pbac-menu-administration.yaml");migration.afterPropertiesSet();}
        for(int attempt=0;attempt<2;attempt++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/343-retire-menu-parent-template-alias.yaml");migration.afterPropertiesSet();}
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri='/sys/menus/parent/{id}'",Integer.class));
        for(String owner:List.of("tenant_id IS NULL","tenant_id=21")) {
            assertEquals(12,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE "+owner+" AND uri LIKE '/sys/menus%'",Integer.class));
            assertEquals(6,jdbc.queryForObject("SELECT COUNT(*) FROM permission WHERE "+owner+" AND permission_code LIKE 'access:menu:%'",Integer.class));
        }
        assertEquals(24,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement r JOIN api_endpoint e ON e.id=r.api_endpoint_id WHERE e.uri LIKE '/sys/menus%'",Integer.class));
        assertEquals(before,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM menu WHERE parent_id=0",Integer.class));
        if(existing){assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM menu_permission_requirement WHERE menu_id=90 AND requirement_group=3",Integer.class));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM menu_permission_requirement WHERE menu_id=90 AND negated=TRUE AND permission_id=1",Integer.class));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM menu_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE r.menu_id=90 AND p.permission_code='access:menu:read'",Integer.class));}
    }
    @Test void numberingCarriersMigrateFreshWithoutImplicitGrants() throws Exception {numberingCarrierMigration(false);}
    @Test void numberingCarriersUpgradeAuditBindingWithoutImplicitGrants() throws Exception {numberingCarrierMigration(true);}
    private void numberingCarrierMigration(boolean existing) throws Exception {
        dictionaryCarrierMigration(false);jdbc.execute("CREATE TABLE tenant(id BIGINT PRIMARY KEY)");jdbc.update("INSERT INTO tenant VALUES(21)");
        if(existing){jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(21,'TENANT','/sys/numbering/rules/audit','GET',1)");jdbc.update("INSERT INTO api_endpoint_permission_requirement(api_endpoint_id,requirement_group,permission_id) SELECT id,1,1 FROM api_endpoint WHERE uri='/sys/numbering/rules/audit'");}
        int before=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);
        for(int attempt=0;attempt<2;attempt++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/341-pbac-numbering-rules.yaml");migration.afterPropertiesSet();}
        for(String owner:List.of("tenant_id IS NULL","tenant_id=21")){assertEquals(14,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE "+owner+" AND uri LIKE '/sys/numbering/rules%'",Integer.class));assertEquals(8,jdbc.queryForObject("SELECT COUNT(*) FROM permission WHERE "+owner+" AND permission_code LIKE 'numbering:rule:%'",Integer.class));}
        assertEquals(28,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint_permission_requirement r JOIN api_endpoint e ON e.id=r.api_endpoint_id WHERE e.uri LIKE '/sys/numbering/rules%'",Integer.class));assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN permission p ON p.id=e.required_permission_id WHERE e.uri='/sys/numbering/rules/audit' AND p.permission_code='numbering:rule:audit:read'",Integer.class));assertEquals(before,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }
    @Test void numberingScheduledMutationAuditPersistsStableActorWithoutSecurityContext() throws Exception {
        enableNumberingRules(true);var mapper=new tools.jackson.databind.ObjectMapper();var rules=numberingRules((tenant,actor,action,epoch,before,after)->transactionalAudit.logNumberingRuleMutation(tenant,actor,action,mapper.writeValueAsString(after)));
        var draft=rules.saveDraft(numberingDraft("AUDITED_JOB"));rules.schedulePublication(new com.tiny.platform.numbering.api.ScheduleRulePublicationCommand("AUDITED_JOB",1,draft.lockVersion(),clock.instant().plusSeconds(1)));clock.advance();
        var store=new com.tiny.platform.numbering.jdbc.JdbcScheduledRulePublicationStore(org.springframework.jdbc.core.simple.JdbcClient.create(source),manager);var claim=store.claimDue(clock.instant(),clock.instant().plusSeconds(300)).orElseThrow();SecurityContextHolder.clearContext();com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();TenantContext.clear();rules.execute(claim);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE event_type='PBAC_MUTATION' AND module='numbering-rule' AND resource_permission='numbering:rule:publish' AND actor_user_id=70007 AND tenant_id=21 AND event_detail LIKE '%PUBLISHED%'",Integer.class));
    }
    @Test void numberingHistoricalJobsRemainUnknownAndCannotPublish() throws Exception {
        enableNumberingRules(true);var rules=numberingRules((tenant,actor,action,epoch,before,after)->{});var draft=rules.saveDraft(numberingDraft("OLD"));rules.schedulePublication(new com.tiny.platform.numbering.api.ScheduleRulePublicationCommand("OLD",1,draft.lockVersion(),clock.instant().plusSeconds(1)));
        jdbc.execute("ALTER TABLE numbering_rule_publication_schedule DROP COLUMN requested_by_user_id,DROP COLUMN lease_token");
        for(int attempt=0;attempt<2;attempt++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/340-numbering-publication-authority.yaml");migration.afterPropertiesSet();}
        assertNull(jdbc.queryForObject("SELECT requested_by_user_id FROM numbering_rule_publication_schedule",Long.class));clock.advance();var store=new com.tiny.platform.numbering.jdbc.JdbcScheduledRulePublicationStore(org.springframework.jdbc.core.simple.JdbcClient.create(source),manager);var claim=store.claimDue(clock.instant(),clock.instant().plusSeconds(300)).orElseThrow();assertThrows(org.springframework.security.access.AccessDeniedException.class,()->rules.execute(claim));assertEquals("DRAFT",jdbc.queryForObject("SELECT status FROM document_number_rule_version",String.class));
    }
    private void enableTenantDictionary() {
        enableRoleMembers(false);enableTenantDictionaryAuthority(false);
    }
    private void enableTenantDictionaryAuthority(boolean shared) {
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());int id=81;
        for(var operation:ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("tenant-dict.item.batch-delete","tenant-dict.item.code","tenant-dict.item.create","tenant-dict.item.delete","tenant-dict.item.detail","tenant-dict.item.label","tenant-dict.item.list","tenant-dict.item.map","tenant-dict.item.overlay-candidates","tenant-dict.item.overlay-detail","tenant-dict.item.type","tenant-dict.item.update","tenant-dict.overlay.create","tenant-dict.overlay.delete","tenant-dict.overlay.update","tenant-dict.type.batch-delete","tenant-dict.type.code","tenant-dict.type.create","tenant-dict.type.current","tenant-dict.type.delete","tenant-dict.type.detail","tenant-dict.type.list","tenant-dict.type.update")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()){
            jdbc.update("INSERT INTO permission (id,permission_code,enabled,normalized_tenant_id) VALUES (?,?,TRUE,21)",id,operation.action());if(shared){jdbc.update("UPDATE permission SET tenant_id=21 WHERE id=?",id);jdbc.update("INSERT INTO role_permission (role_id,permission_id,tenant_id) VALUES (70001,?,21)",id++);}
            else jdbc.update("INSERT INTO role_permission (role_id,permission_id,normalized_tenant_id) VALUES (70001,?,21)",id++);
            rules.add(new PolicyModel.Policy("tenant-dictionary-"+id,new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),operation.action(),operation.resourceType(),PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        }
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.core.dict.pbac.PbacTenantDictionaryService tenantDictionary(com.tiny.platform.core.dict.pbac.PbacTenantDictionaryService.MutationAudit audit) {
        return new com.tiny.platform.core.dict.pbac.PbacTenantDictionaryService(source,new DriverManagerDataSource(((DriverManagerDataSource)source).getUrl(),((DriverManagerDataSource)source).getUsername(),((DriverManagerDataSource)source).getPassword()),manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),new tools.jackson.databind.ObjectMapper(),decisions::add,audit);
    }
    @Test void tenantDictionaryVisibleOverlayPrecedenceFollowsPolicyBeforeCount() {
        enableDictionary();var platform=dictionary((action,epoch,before,after)->{});long type=platform.createType(dictionaryType("SHARED"));long base=platform.createItem(dictionaryItem(type,"a"));enableTenantDictionary();var tenant=tenantDictionary((tenantId,action,epoch,before,after)->{});
        long overlay=tenant.createOverlay(new com.tiny.platform.core.dict.dto.TenantDictionaryCommands.OverlayCreate(base,"tenant-secret"));var query=new com.tiny.platform.core.dict.dto.DictItemQueryDto();query.setDictTypeId(type);
        var page=tenant.queryItems(query,org.springframework.data.domain.PageRequest.of(0,1));assertEquals(1,page.getTotalElements());assertEquals(overlay,page.getContent().getFirst().getId());assertEquals(base,page.getContent().getFirst().getBaselineItemId());assertEquals("tenant-secret",tenant.getLabel("SHARED","a"));
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());rules.add(new PolicyModel.Policy("hidden-overlay",new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),"dict:item:read","tenant-dict-item",PolicyModel.Effect.DENY,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("label"))),new PolicyModel.Text("tenant-secret")),Set.of()));policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
        page=tenant.queryItems(query,org.springframework.data.domain.PageRequest.of(0,1));assertEquals(1,page.getTotalElements());assertEquals(base,page.getContent().getFirst().getId());assertEquals("a",tenant.getLabel("SHARED","a"));assertTrue(tenant.overlayDetail(overlay).isEmpty());
    }
    @Test void tenantDictionaryStableBaselineIdentitySurvivesRenameAndOrphanNeverActivates() {
        enableDictionary();var platform=dictionary((action,epoch,before,after)->{});long type=platform.createType(dictionaryType("SHARED"));long base=platform.createItem(dictionaryItem(type,"a"));enableTenantDictionary();var tenant=tenantDictionary((tenantId,action,epoch,before,after)->{});long overlay=tenant.createOverlay(new com.tiny.platform.core.dict.dto.TenantDictionaryCommands.OverlayCreate(base,"tenant label"));
        jdbc.update("INSERT INTO dict_item(dict_type_id,tenant_id,value,label,enabled,is_builtin,sort_order) VALUES (?,21,'ghost','must-not-activate',TRUE,FALSE,0)",type);
        assertFalse(tenant.getDictMap("SHARED").containsKey("ghost"));login();platform.updateItem(base,dictionaryItem(type,"renamed"));platform.createItem(dictionaryItem(type,"ghost"));memberContext();
        assertEquals("tenant label",tenant.getLabel("SHARED","renamed"));assertEquals("ghost",tenant.getLabel("SHARED","ghost"));assertEquals(base,tenant.overlayDetail(overlay).orElseThrow().getBaselineItemId());
        assertEquals(3,tenant.findItemsByType(type).size());tenant.updateOverlay(overlay,new com.tiny.platform.core.dict.dto.TenantDictionaryCommands.OverlayUpdate("changed"));assertEquals("changed",tenant.getLabel("SHARED","renamed"));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tenant.updateItem(base,new com.tiny.platform.core.dict.dto.TenantDictionaryCommands.Item(type,"x","x",null,true,0)));
    }
    @Test void tenantDictionaryCustomNamespaceAndCreatorIdentityAreExplicit() {
        enableDictionary();var platform=dictionary((action,epoch,before,after)->{});long shared=platform.createType(dictionaryType("SHARED"));platform.createItem(dictionaryItem(shared,"public"));enableTenantDictionary();var tenant=tenantDictionary((tenantId,action,epoch,before,after)->{});
        long custom=tenant.createType(new com.tiny.platform.core.dict.dto.TenantDictionaryCommands.Type("SHARED","Own",null,null,true,0));long item=tenant.createItem(new com.tiny.platform.core.dict.dto.TenantDictionaryCommands.Item(custom,"private","own label",null,true,0));
        assertEquals(Map.of("private","own label"),tenant.getDictMap("SHARED"));assertEquals(70007L,tenant.findTypeById(custom).orElseThrow().getCreatedByUserId());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tenant.createItem(new com.tiny.platform.core.dict.dto.TenantDictionaryCommands.Item(shared,"x","x",null,true,0)));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tenant.createOverlay(new com.tiny.platform.core.dict.dto.TenantDictionaryCommands.OverlayCreate(item,"not a baseline")));
        assertThrows(IllegalStateException.class,()->tenant.deleteType(custom));tenant.deleteItem(item);tenant.deleteType(custom);assertEquals(Map.of("public","public"),tenant.getDictMap("SHARED"));
    }
    @Test void tenantDictionaryCrossTenantOwnershipAndBaselineMetadataStayAuthoritative() {
        enableDictionary();var platform=dictionary((action,epoch,before,after)->{});long shared=platform.createType(dictionaryType("SHARED"));long base=platform.createItem(new com.tiny.platform.core.dict.dto.PlatformDictionaryCommands.Item(shared,"a","base label","base description",false,9));
        enableTenantDictionary();var tenant=tenantDictionary((tenantId,action,epoch,before,after)->{});long overlay=tenant.createOverlay(new com.tiny.platform.core.dict.dto.TenantDictionaryCommands.OverlayCreate(base,"own label"));
        jdbc.update("INSERT INTO dict_type(id,tenant_id,dict_code,dict_name,enabled,is_builtin,builtin_locked,sort_order) VALUES(90001,22,'OTHER','Other',TRUE,FALSE,FALSE,0)");
        jdbc.update("INSERT INTO dict_item(id,dict_type_id,tenant_id,value,label,enabled,is_builtin,sort_order) VALUES(90002,90001,22,'other','Other',TRUE,FALSE,0)");
        assertTrue(tenant.findTypeById(90001).isEmpty());assertTrue(tenant.findItemById(90002).isEmpty());assertFalse(tenant.currentTypes().stream().anyMatch(row->row.getId()==90001));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tenant.updateType(shared,new com.tiny.platform.core.dict.dto.TenantDictionaryCommands.Type("SHARED","Modified",null,null,true,0)));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tenant.deleteType(90001));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tenant.deleteItem(90002));
        var query=new com.tiny.platform.core.dict.dto.DictItemQueryDto();
        for(Long type:java.util.Arrays.asList(null,shared)) {
            query.setDictTypeId(type);var page=tenant.queryItems(query,org.springframework.data.domain.PageRequest.of(0,10));assertEquals(1,page.getTotalElements());var item=page.getContent().getFirst();
            assertEquals(overlay,item.getId());assertEquals("own label",item.getLabel());assertEquals("base description",item.getDescription());assertFalse(item.getEnabled());assertEquals(9,item.getSortOrder());
        }
        tenant.updateOverlay(overlay,new com.tiny.platform.core.dict.dto.TenantDictionaryCommands.OverlayUpdate("Changed"));assertEquals("base description",tenant.overlayDetail(overlay).orElseThrow().getDescription());
    }
    @Test void tenantDictionaryMutationAuditUsesSameBusinessTransaction() {
        enableDictionary();enableTenantDictionary();var mapper=new tools.jackson.databind.ObjectMapper();
        var tenant=tenantDictionary((tenantId,action,epoch,before,after)->transactionalAudit.logTenantDictionaryMutation(tenantId,action,mapper.writeValueAsString(after)));
        long type=tenant.createType(new com.tiny.platform.core.dict.dto.TenantDictionaryCommands.Type("AUDITED","Audited",null,null,true,0));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE event_type='PBAC_MUTATION' AND tenant_id=21 AND scope_type='TENANT' AND scope_id=21",Integer.class));
        var failing=tenantDictionary((tenantId,action,epoch,before,after)->{transactionalAudit.logTenantDictionaryMutation(tenantId,action,mapper.writeValueAsString(after));throw new IllegalStateException("after audit");});
        assertThrows(IllegalStateException.class,()->failing.updateType(type,new com.tiny.platform.core.dict.dto.TenantDictionaryCommands.Type("AUDITED","Changed",null,null,true,0)));
        assertEquals("Audited",jdbc.queryForObject("SELECT dict_name FROM dict_type WHERE id=?",String.class,type));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE event_type='PBAC_MUTATION'",Integer.class));
    }
    @Test void tenantDictionaryMissingCreatorRemainsUnknownAndBatchDeleteIsAtomic() {
        enableDictionary();enableTenantDictionary();var tenant=tenantDictionary((tenantId,action,epoch,before,after)->{});long first=tenant.createType(new com.tiny.platform.core.dict.dto.TenantDictionaryCommands.Type("FIRST","First",null,null,true,0));long second=tenant.createType(new com.tiny.platform.core.dict.dto.TenantDictionaryCommands.Type("SECOND","Second",null,null,true,0));
        long item=tenant.createItem(new com.tiny.platform.core.dict.dto.TenantDictionaryCommands.Item(second,"a","A",null,true,0));
        assertThrows(IllegalStateException.class,()->tenant.batchDeleteTypes(new com.tiny.platform.core.dict.dto.TenantDictionaryCommands.Batch(List.of(first,second))));assertTrue(tenant.findTypeById(first).isPresent());
        jdbc.update("UPDATE dict_type SET created_by_user_id=NULL,created_by='70007' WHERE id=?",first);
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());rules.removeIf(rule->rule.action().equals("dict:type:read"));
        rules.add(new PolicyModel.Policy("known-creator-only",new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),"dict:type:read","tenant-dict-type",PolicyModel.Effect.ALLOW,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("creatorId"))),new PolicyModel.Text("70007")),Set.of()));policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
        assertTrue(tenant.findTypeById(first).isEmpty());assertTrue(tenant.findTypeById(second).isPresent());tenant.deleteItem(item);tenant.batchDeleteTypes(new com.tiny.platform.core.dict.dto.TenantDictionaryCommands.Batch(List.of(first,second)));
    }
    @Test void tenantDictionaryRevocationAuditFailureAndScopeMismatchFailClosed() {
        enableDictionary();enableTenantDictionary();var command=new com.tiny.platform.core.dict.dto.TenantDictionaryCommands.Type("FAIL","Fail",null,null,true,0);
        assertThrows(IllegalStateException.class,()->tenantDictionary((tenantId,action,epoch,before,after)->{throw new IllegalStateException("audit unavailable");}).createType(command));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM dict_type WHERE tenant_id=21",Integer.class));
        var tenant=tenantDictionary((tenantId,action,epoch,before,after)->{});assertThrows(IllegalStateException.class,()->transactions.execute(tx->tenant.createType(command)));
        jdbc.update("DELETE FROM role_permission WHERE role_id=70001 AND permission_id IN (SELECT id FROM permission WHERE permission_code='dict:type:create')");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tenant.createType(command));
        TenantContext.setActiveTenantId(22L);TenantContext.setActiveScopeId(22L);assertThrows(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected.class,()->tenant.currentTypes());assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM dict_type",Integer.class));
    }
    private void enableTokenInspection() {
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,normalized_tenant_id) VALUES (70,'platform:token:inspect',TRUE,0)");
        jdbc.update("INSERT INTO role_permission (role_id,permission_id,normalized_tenant_id) VALUES (1,70,0)");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        rules.add(new PolicyModel.Policy("inspect-tenant21",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),"platform:token:inspect","token-diagnostic",PolicyModel.Effect.ALLOW,
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tokenTenantId")),new PolicyModel.Text("21")),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private org.springframework.security.oauth2.jwt.Jwt diagnosticJwt(long tenant) {
        return org.springframework.security.oauth2.jwt.Jwt.withTokenValue("fixture").header("alg","RS256").issuer("https://fixture.invalid").subject("diagnostic")
            .issuedAt(clock.instant()).expiresAt(clock.instant().plusSeconds(60)).claim("userId",10L).claim("activeScopeType","TENANT").claim("activeTenantId",tenant)
            .claim("permissions",List.of("issued:snapshot:read")).claim("privateClaim","must-not-project").build();
    }
    private com.tiny.platform.application.token.PbacTokenInspectionService tokenInspection(org.springframework.security.oauth2.jwt.JwtDecoder decoder,java.util.function.Consumer<PbacExecutionService.AuditRecord> audit) {
        return new com.tiny.platform.application.token.PbacTokenInspectionService(source,manager,policies,registry,decoder,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),audit);
    }
    @Test void tokenInspectionBindsVerifiedTargetAndNeverReturnsPrivateClaimsOrRawTokenInAudit() {
        enableTokenInspection();var decoder=mock(org.springframework.security.oauth2.jwt.JwtDecoder.class);when(decoder.decode("fixture")).thenReturn(diagnosticJwt(21));
        var inspection=tokenInspection(decoder,decisions::add);var result=inspection.inspect("fixture");
        assertEquals(List.of("issued:snapshot:read"), result.authorities());
        assertTrue(result.authenticationMethods().isEmpty());
        assertFalse(result.claims().containsKey("privateClaim"));
        assertEquals(64,decisions.getLast().invocation().resourceId().length());assertNotEquals("fixture",decisions.getLast().invocation().resourceId());
        when(decoder.decode("other")).thenReturn(diagnosticJwt(22));
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->inspection.inspect("other"));
        writer.update("UPDATE role_assignment SET status='REVOKED' WHERE id=1");clearInvocations(decoder);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->inspection.inspect("fixture"));verifyNoInteractions(decoder);
    }
    @Test void tokenInspectionAuditFailureExpiryAndOuterTransactionsFailClosed() {
        enableTokenInspection();var decoder=mock(org.springframework.security.oauth2.jwt.JwtDecoder.class);when(decoder.decode("fixture")).thenReturn(diagnosticJwt(21));
        assertThrows(IllegalStateException.class,()->tokenInspection(decoder,record->{throw new IllegalStateException("audit unavailable");}).inspect("fixture"));
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->tokenInspection(decoder,record->clock.advanceMillis(61000)).inspect("fixture"));
        assertThrows(IllegalStateException.class,()->transactions.execute(tx->tokenInspection(decoder,decisions::add).inspect("fixture")));
        assertThrows(IllegalArgumentException.class,()->tokenInspection(decoder,decisions::add).inspect("fixture"));
        TenantContext.setActiveScopeType("TENANT");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tokenInspection(decoder,decisions::add).inspect("fixture"));
    }
    @Test void tokenInspectionActualHttpChecksSignedTokenAndCurrentPolicy() throws Exception {
        enableTokenInspection();var generator=java.security.KeyPairGenerator.getInstance("RSA");generator.initialize(2048);var pair=generator.generateKeyPair();
        var decoder=org.springframework.security.oauth2.jwt.NimbusJwtDecoder.withPublicKey((java.security.interfaces.RSAPublicKey)pair.getPublic()).build();
        var timestamps=new org.springframework.security.oauth2.jwt.JwtTimestampValidator(java.time.Duration.ZERO);timestamps.setClock(clock);
        decoder.setJwtValidator(new org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator<>(timestamps,new org.springframework.security.oauth2.jwt.JwtIssuerValidator("https://fixture.invalid")));
        var signed=new com.nimbusds.jwt.SignedJWT(new com.nimbusds.jose.JWSHeader(com.nimbusds.jose.JWSAlgorithm.RS256),
            new com.nimbusds.jwt.JWTClaimsSet.Builder().issuer("https://fixture.invalid").subject("diagnostic").issueTime(java.util.Date.from(clock.instant()))
                .expirationTime(java.util.Date.from(clock.instant().plusSeconds(60))).claim("userId",10L).claim("activeScopeType","TENANT").claim("activeTenantId",21L).claim("privateClaim","not-returned").build());
        signed.sign(new com.nimbusds.jose.crypto.RSASSASigner(pair.getPrivate()));String token=signed.serialize();
        var controller=new com.tiny.platform.application.controller.audit.PlatformTokenDebugController(tokenInspection(decoder,decisions::add));
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler(),new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();
        var mapper=new tools.jackson.databind.ObjectMapper();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/sys/platform/token-debug/decode").contentType("application/json").content(mapper.writeValueAsString(Map.of("token",token))))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.claims.privateClaim").doesNotExist());
        int at=token.lastIndexOf('.')+1;String altered=token.substring(0,at)+(token.charAt(at)=='A'?'B':'A')+token.substring(at+1);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/sys/platform/token-debug/decode").contentType("application/json").content(mapper.writeValueAsString(Map.of("token",altered))))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        writer.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=70");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/sys/platform/token-debug/decode").contentType("application/json").content(mapper.writeValueAsString(Map.of("token",token))))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
    }

    private void enableIdempotentConsole() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS sys_idempotent_token (id VARCHAR(512) PRIMARY KEY,state VARCHAR(20),expire_time DATETIME,created_time DATETIME DEFAULT CURRENT_TIMESTAMP) ENGINE=InnoDB COLLATE=utf8mb4_0900_ai_ci");
        jdbc.execute("CREATE TABLE sys_idempotent_rule (id BIGINT PRIMARY KEY AUTO_INCREMENT,scope VARCHAR(256),scene VARCHAR(64),biz_code VARCHAR(64),enabled TINYINT,ttl_seconds INT,created_time DATETIME DEFAULT CURRENT_TIMESTAMP,updated_time DATETIME DEFAULT CURRENT_TIMESTAMP) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE sys_idempotent_blacklist (id BIGINT PRIMARY KEY AUTO_INCREMENT,key_pattern VARCHAR(512),reason VARCHAR(256),created_time DATETIME DEFAULT CURRENT_TIMESTAMP) ENGINE=InnoDB");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());int id=60;
        for(var operation:ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("idempotent-console.blacklist.create","idempotent-console.blacklist.delete","idempotent-console.blacklist.read","idempotent-console.record.read","idempotent-console.record.retry","idempotent-console.rule.create","idempotent-console.rule.delete","idempotent-console.rule.read","idempotent-console.rule.status","idempotent-console.rule.update")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()) {
            jdbc.update("INSERT INTO permission (id,permission_code,enabled,normalized_tenant_id) VALUES (?,?,TRUE,0)",id,operation.action());
            jdbc.update("INSERT INTO role_permission (role_id,permission_id,normalized_tenant_id) VALUES (1,?,0)",id++);
            rules.add(new PolicyModel.Policy("console-"+operation.action(),new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),operation.action(),operation.resourceType(),PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        }
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.application.idempotent.pbac.PbacIdempotentConsole consolePbac(java.util.function.Consumer<com.tiny.platform.application.idempotent.pbac.PbacIdempotentConsole.Mutation> mutation) {
        return new com.tiny.platform.application.idempotent.pbac.PbacIdempotentConsole(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),decisions::add,mutation);
    }
    private void denyConsole(String verb,PolicyModel.Condition condition) {
        var active=transactions.execute(tx->policies.readActiveForExecution());var constraints=new ArrayList<>(active.platformConstraints());
        constraints.add(new PolicyModel.PlatformConstraint("console-deny-"+verb,"platform:idempotent:rule:"+verb,"idempotent-rule",condition));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,active.policies(),constraints),"fixture-publisher");
    }
    @Test void consoleQueriesFilterBeforeCountsAndPagesAndRecheckRemoteRevocation() {
        enableIdempotentConsole();var console=consolePbac(record->{});
        var command=new com.tiny.platform.application.idempotent.pbac.IdempotentConsoleCommands.Rule("first",null,null,true,30);
        long first=console.createRule(command),second=console.createRule(command);
        denyConsole("read",new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),new PolicyModel.Text(Long.toString(first))));
        var result=console.list(com.tiny.platform.application.idempotent.pbac.IdempotentConsoleCommands.Kind.RULE,0,1);
        assertEquals(1,result.totalElements());assertEquals(second,((Number)result.content().getFirst().get("id")).longValue());
        assertTrue(console.list(com.tiny.platform.application.idempotent.pbac.IdempotentConsoleCommands.Kind.RULE,1,1).content().isEmpty());
        writer.update("UPDATE role_assignment SET status='REVOKED' WHERE id=1");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->console.list(com.tiny.platform.application.idempotent.pbac.IdempotentConsoleCommands.Kind.RULE,0,10));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->console.deleteRule(second));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM sys_idempotent_rule",Integer.class));
    }
    @Test void consoleProposedValuesAndBatchDenialAreAtomic() {
        enableIdempotentConsole();var console=consolePbac(record->{});
        long first=console.createRule(new com.tiny.platform.application.idempotent.pbac.IdempotentConsoleCommands.Rule("first",null,null,true,30));
        long second=console.createRule(new com.tiny.platform.application.idempotent.pbac.IdempotentConsoleCommands.Rule("second",null,null,true,30));
        denyConsole("update",new PolicyModel.Compare((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("proposedTtlSeconds"))),PolicyModel.Comparison.GT,new PolicyModel.IntegerValue(60)));
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->console.updateRule(first,new com.tiny.platform.application.idempotent.pbac.IdempotentConsoleCommands.Rule("changed",null,null,false,120)));
        assertEquals("first",jdbc.queryForObject("SELECT scope FROM sys_idempotent_rule WHERE id=?",String.class,first));
        denyConsole("status",new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),new PolicyModel.Text(Long.toString(second))));
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->console.status(new com.tiny.platform.application.idempotent.pbac.IdempotentConsoleCommands.Batch(List.of(first,second)),false));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM sys_idempotent_rule WHERE enabled=1",Integer.class));
        console.updateRule(first,new com.tiny.platform.application.idempotent.pbac.IdempotentConsoleCommands.Rule("changed",null,null,false,60));
        assertEquals(60,jdbc.queryForObject("SELECT ttl_seconds FROM sys_idempotent_rule WHERE id=?",Integer.class,first));
    }
    @Test void consoleMutationAuditFailureExpiryAndWrongScopeDoNotCommit() {
        enableIdempotentConsole();var command=new com.tiny.platform.application.idempotent.pbac.IdempotentConsoleCommands.Blacklist("fixture%","test");
        assertThrows(IllegalStateException.class,()->consolePbac(record->{throw new IllegalStateException("audit unavailable");}).createBlacklist(command));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM sys_idempotent_blacklist",Integer.class));
        writer.update("UPDATE role_assignment SET end_time=? WHERE id=1",java.sql.Timestamp.from(clock.instant().plusSeconds(1)));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->consolePbac(record->clock.advanceMillis(2000)).createBlacklist(command));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM sys_idempotent_blacklist",Integer.class));
        assertThrows(IllegalStateException.class,()->transactions.execute(tx->consolePbac(record->{}).createBlacklist(command)));
        TenantContext.setActiveScopeType("TENANT");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->consolePbac(record->{}).createBlacklist(command));
    }

    @Test void consoleActualHttpUsesStrictCommandsAndFinalPolicyWithoutOldGuard() throws Exception {
        enableIdempotentConsole();var mapper=new tools.jackson.databind.ObjectMapper();
        var controller=new com.tiny.platform.application.controller.idempotent.controller.IdempotentConsoleController(
            consolePbac(record->transactionalAudit.logIdempotentConsoleMutation(record.action(),mapper.writeValueAsString(record))));
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler(),new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();
        var create=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/console/rules")
            .contentType("application/json").content("{\"scope\":\"orders\",\"enabled\":true,\"ttlSeconds\":30}"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andReturn();
        long id=mapper.readTree(create.getResponse().getContentAsString()).get("id").asLong();
        for(String path:List.of("rules","records","blacklist"))mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/console/"+path))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        for(String body:List.of("{\"ids\":[1,2.5]}","{\"ids\":[\"1\"]}"))mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/console/rules/enable").contentType("application/json").content(body))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        for(String body:List.of("{\"scope\":\"orders\",\"enabled\":\"true\"}","{\"scope\":\"orders\",\"enabled\":true,\"ttlSeconds\":2.5}","{\"scope\":123,\"enabled\":true}"))
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/console/rules").contentType("application/json").content(body))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/console/records/retry").contentType("application/json").content("{\"id\":123}"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/console/rules/disable").contentType("application/json").content("{\"ids\":["+id+"]}"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNoContent());
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE event_type='PBAC_MUTATION' AND module='idempotent-console'",Integer.class));
        writer.update("UPDATE role_assignment SET status='REVOKED' WHERE id=1");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/console/rules"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/console/rules/"+id))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM sys_idempotent_rule",Integer.class));
        assertNull(controller.getClass().getAnnotation(org.springframework.security.access.prepost.PreAuthorize.class));
    }

    private void enableIdempotentMetrics() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS tenant (id BIGINT PRIMARY KEY,enabled BOOLEAN,lifecycle_status VARCHAR(16),expires_at DATETIME) ENGINE=InnoDB");
        jdbc.update("INSERT IGNORE INTO tenant (id,enabled,lifecycle_status) VALUES (21,TRUE,'ACTIVE'),(22,TRUE,'ACTIVE')");
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,normalized_tenant_id) VALUES (57,'platform:idempotent:metrics:read',TRUE,0)");
        jdbc.update("INSERT INTO role_permission (role_id,permission_id,normalized_tenant_id) VALUES (1,57,0)");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        rules.add(new PolicyModel.Policy("metrics-read",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),
            "platform:idempotent:metrics:read","idempotent-metrics-selection",PolicyModel.Effect.ALLOW,
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"ownerTenantId")),new PolicyModel.Text("21")),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.application.idempotent.pbac.PbacIdempotentMetricsQueries metricQueries(
            com.tiny.platform.infrastructure.idempotent.metrics.IdempotentMetricsService metrics,java.util.function.Consumer<PbacExecutionService.AuditRecord> audit) {
        return new com.tiny.platform.application.idempotent.pbac.PbacIdempotentMetricsQueries(source,manager,policies,registry,metrics,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),audit);
    }
    @Test void metricsFinalPolicySeparatesTargetTenantGlobalViewAndCurrentAuthority() {
        enableIdempotentMetrics();var raw=new com.tiny.platform.infrastructure.idempotent.metrics.IdempotentMetricsService(null);
        raw.recordPass(com.tiny.platform.infrastructure.idempotent.core.key.IdempotentKey.of("http","21|7|tenant-first","one"));
        raw.recordPass(com.tiny.platform.infrastructure.idempotent.core.key.IdempotentKey.of("http","22|7|tenant-second","two"));
        var queries=metricQueries(raw,decisions::add);
        assertEquals(1,queries.summary(21L).passCount());assertEquals(1,queries.mq(21L).passCount());
        assertEquals("tenant-first",queries.topScopes(21L,1).rows().getFirst().get("key"));
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->queries.summary(null));
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->queries.summary(22L));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.summary(999L));
        writer.update("UPDATE tenant SET lifecycle_status=NULL WHERE id=21");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.summary(21L));
        writer.update("UPDATE tenant SET lifecycle_status='UNKNOWN' WHERE id=21");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.summary(21L));
        writer.update("UPDATE tenant SET lifecycle_status='ACTIVE' WHERE id=21");
        assertThrows(IllegalArgumentException.class,()->queries.summary(0L));
        assertThrows(IllegalArgumentException.class,()->queries.topScopes(21L,101));
        var active=transactions.execute(tx->policies.readActiveForExecution());var constraints=new ArrayList<>(active.platformConstraints());
        constraints.add(new PolicyModel.PlatformConstraint("deny-hot-scopes","platform:idempotent:metrics:read","idempotent-metrics-selection",
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"view")),new PolicyModel.Text("top-scopes"))));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,active.policies(),constraints),"fixture-publisher");
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->queries.topScopes(21L,1));assertEquals(1,queries.summary(21L).passCount());
        writer.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=57");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.summary(21L));
    }
    @Test void metricsAuditExpiryScopeAndOuterTransactionFailBeforeReturningData() {
        enableIdempotentMetrics();var raw=mock(com.tiny.platform.infrastructure.idempotent.metrics.IdempotentMetricsService.class);
        assertThrows(IllegalStateException.class,()->metricQueries(raw,record->{throw new IllegalStateException("audit unavailable");}).summary(21L));
        verifyNoInteractions(raw);
        var active=transactions.execute(tx->policies.readActiveForExecution());var constraints=new ArrayList<>(active.platformConstraints());
        constraints.add(new PolicyModel.PlatformConstraint("metrics-mfa","platform:idempotent:metrics:read","idempotent-metrics-selection",
            new PolicyModel.Not(new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text("RECENT")))));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,active.policies(),constraints),"fixture-publisher");
        var queries=metricQueries(raw,decisions::add);
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->queries.summary(21L));verifyNoInteractions(raw);
        verifiedTotpAt(clock.instant().minusMillis(299500));
        when(raw.snapshot(21L)).thenAnswer(call->{clock.advanceMillis(500);return new com.tiny.platform.infrastructure.idempotent.metrics.IdempotentMetricsService(null).snapshot();});
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.summary(21L));
        assertThrows(IllegalStateException.class,()->transactions.execute(tx->queries.summary(21L)));
        TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveTenantId(21L);TenantContext.setActiveScopeId(21L);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.summary(21L));
    }
    @Test void metricsActualHttpControllerRechecksAuthorityWithoutAnnotation() throws Exception {
        enableIdempotentMetrics();var controller=new com.tiny.platform.application.controller.idempotent.controller.IdempotentMetricsController(
            metricQueries(new com.tiny.platform.infrastructure.idempotent.metrics.IdempotentMetricsService(null),decisions::add));
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler(),new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();
        for(String suffix:List.of("","/top-keys","/mq"))mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/metrics/idempotent"+suffix).param("activeTenantId","21"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        writer.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=57");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/metrics/idempotent").param("activeTenantId","21"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        assertNull(controller.getClass().getAnnotation(org.springframework.security.access.prepost.PreAuthorize.class));
    }
    @Test void constraintHierarchyWriteCannotAcceptCycleBeyondTraversalBudget() {
        enableConstraintChanges(true);
        for(long id=90001;id<=90202;id++) {
            jdbc.update("INSERT INTO role (id,tenant_id,role_level,code,name,enabled,builtin,risk_level,approval_mode,created_at) VALUES (?,21,'TENANT',?,?,TRUE,FALSE,'NORMAL','NONE',CURRENT_TIMESTAMP)",id,"CYCLE_"+id,"Constraint cycle fixture "+id);
            if(id>90001)jdbc.update("INSERT INTO role_hierarchy (id,tenant_id,child_role_id,parent_role_id,created_at,updated_at) VALUES (?,21,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",id,id,id==90202?90001:id+1);
        }
        var repositories=new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(factory.getObject()));
        var admin=new com.tiny.platform.infrastructure.auth.role.service.RoleConstraintRuleAdminService(
            repositories.getRepository(com.tiny.platform.infrastructure.auth.role.repository.RoleHierarchyRepository.class),
            repositories.getRepository(com.tiny.platform.infrastructure.auth.role.repository.RoleMutexRepository.class),
            repositories.getRepository(com.tiny.platform.infrastructure.auth.role.repository.RoleCardinalityRepository.class),
            repositories.getRepository(com.tiny.platform.infrastructure.auth.role.repository.RolePrerequisiteRepository.class),
            repositories.getRepository(com.tiny.platform.infrastructure.auth.role.repository.RoleRepository.class),
            new com.tiny.platform.infrastructure.auth.role.service.RoleConstraintMutationPolicy(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),decisions::add,record->{}));
        assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,()->admin.upsertRoleHierarchyEdge(21L,90001L,90002L));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_hierarchy WHERE tenant_id=21 AND child_role_id=90001",Integer.class));
        assertEquals(201,jdbc.queryForObject("SELECT COUNT(*) FROM role_hierarchy WHERE tenant_id=21",Integer.class));
    }
    @Test void constraintHierarchyRejectsReachableCorruptCyclesButAcceptsSharedAncestorsAndRepair() {
        enableConstraintChanges(true);
        for(long id=91000;id<=91005;id++)jdbc.update(
            "INSERT INTO role (id,tenant_id,role_level,code,name,enabled,builtin,risk_level,approval_mode,created_at) VALUES (?,21,'TENANT',?,?,TRUE,FALSE,'NORMAL','NONE',CURRENT_TIMESTAMP)",
            id,"GRAPH_"+id,"Constraint graph fixture "+id);
        var admin=constraintChanges(record->{});
        admin.upsertRoleHierarchyEdge(21L,91001L,91002L);admin.upsertRoleHierarchyEdge(21L,91001L,91003L);
        admin.upsertRoleHierarchyEdge(21L,91002L,91004L);admin.upsertRoleHierarchyEdge(21L,91003L,91004L);
        admin.upsertRoleHierarchyEdge(21L,91000L,91001L);
        writer.update("INSERT INTO role_hierarchy (tenant_id,child_role_id,parent_role_id,created_at,updated_at) VALUES (21,91004,91001,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,()->admin.upsertRoleHierarchyEdge(21L,91005L,91001L));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_hierarchy WHERE tenant_id=21 AND child_role_id=91005",Integer.class));
        admin.deleteRoleHierarchyEdge(21L,91004L,91001L);
        admin.upsertRoleHierarchyEdge(21L,91005L,91001L);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_hierarchy WHERE tenant_id=21 AND child_role_id=91005",Integer.class));
    }
    @Test void mandatoryConstraintSnapshotHoldsRulesUntilMutationTransactionEnds() throws Exception {
        writer.update("INSERT INTO role_cardinality (id,role_id,scope_type,max_assignments,created_at,updated_at) VALUES (1,2,'PLATFORM',2,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        var reader=new com.tiny.platform.infrastructure.auth.role.service.JdbcRoleConstraintSnapshotReader(source);
        var locked=new CountDownLatch(1);var release=new CountDownLatch(1);var updating=new CountDownLatch(1);
        try(var executor=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var first=executor.submit(()->transactions.executeWithoutResult(tx->{
                assertEquals(2,reader.read(null,List.of(2L)).cardinality().getFirst().getMaxAssignments());locked.countDown();await(release);
            }));
            try {
                await(locked);
                var second=executor.submit(()->{updating.countDown();return writer.update("UPDATE role_cardinality SET max_assignments=1 WHERE id=1");});
                await(updating);
                assertThrows(java.util.concurrent.TimeoutException.class,()->second.get(200,java.util.concurrent.TimeUnit.MILLISECONDS));
                release.countDown();first.get(10,java.util.concurrent.TimeUnit.SECONDS);assertEquals(1,second.get(10,java.util.concurrent.TimeUnit.SECONDS));
            } finally {release.countDown();}
        }
        Integer committedLimit=transactions.execute(tx->reader.read(null,List.of(2L)).cardinality().getFirst().getMaxAssignments());
        assertEquals(Integer.valueOf(1),committedLimit);
    }
    @Test void mandatoryConstraintsIgnoreOldJpaEntitiesAndObserveCommittedRuleTightening() {
        writer.update("INSERT INTO role_cardinality (id,role_id,scope_type,max_assignments,created_at,updated_at) VALUES (1,2,'PLATFORM',2,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        writer.update("INSERT INTO role_assignment (id,principal_type,principal_id,role_id,scope_type,status,start_time,granted_at,updated_at) VALUES (3,'USER',7,2,'PLATFORM','ACTIVE','2000-01-01','2000-01-01','2000-01-01')");
        var repositories=new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(factory.getObject()));
        var cards=repositories.getRepository(com.tiny.platform.infrastructure.auth.role.repository.RoleCardinalityRepository.class);
        var transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,()->transaction.executeWithoutResult(status->{
            var cached=cards.findById(1L).orElseThrow();assertEquals(2,cached.getMaxAssignments());
            writer.update("UPDATE role_cardinality SET max_assignments=1 WHERE id=1");
            assertEquals(2,cards.findById(1L).orElseThrow().getMaxAssignments());
            realRoleConstraints().validateCurrentAssignments("USER",10L,null,"PLATFORM",null,List.of(2L),java.time.LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC));
        }));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE principal_id=10",Integer.class));
    }
    @Test void mandatoryCardinalityUsesCurrentRowsAfterRepeatableReadSnapshot() {
        writer.update("INSERT INTO role_cardinality (role_id,scope_type,max_assignments,created_at,updated_at) VALUES (2,'PLATFORM',1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        var transaction=new TransactionTemplate(manager);
        transaction.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,()->transaction.executeWithoutResult(status->{
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE role_id=2",Integer.class));
            writer.update("INSERT INTO role_assignment (id,principal_type,principal_id,role_id,scope_type,status,start_time,granted_at,updated_at) VALUES (3,'USER',7,2,'PLATFORM','ACTIVE','2000-01-01','2000-01-01','2000-01-01')");
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE role_id=2",Integer.class));
            realRoleConstraints().validateCurrentAssignments("USER",10L,null,"PLATFORM",null,List.of(2L),java.time.LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC));
        }));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE role_id=2",Integer.class));
    }
    @Test void platformRoleCardinalityRemainsMandatoryWithHistoricalSwitchesOff() {
        enableRoleChanges();
        writer.update("INSERT INTO role_cardinality (role_id,scope_type,max_assignments,created_at,updated_at) VALUES (2,'PLATFORM',1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        writer.update("INSERT INTO role_assignment (id,principal_type,principal_id,role_id,scope_type,status,start_time,granted_at,updated_at) VALUES (3,'USER',7,2,'PLATFORM','ACTIVE','2000-01-01','2000-01-01','2000-01-01')");
        var delta=new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta(List.of(2L),List.of());
        assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,()->roleChanges(record->fail("must not commit")).execute(10,delta,true,time->roleWrites.precheckUserPlatformRoleChanges(10L,delta,time)));
        assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,()->roleChanges(record->fail("must not commit")).execute(10,delta,false,time->roleWrites.applyUserPlatformRoleChanges(10L,delta,time)));
        assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,()->transactions.executeWithoutResult(status->roleWrites.applyUserPlatformRoleChange(10L,2L,"GRANT")));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE principal_id=10",Integer.class));
        writer.update("DELETE FROM role_assignment WHERE id=3");
        roleChanges(record->{}).execute(10,delta,false,time->roleWrites.applyUserPlatformRoleChanges(10L,delta,time));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE principal_id=10 AND role_id=2",Integer.class));
    }
    @Test void roleOnlyCommandsCannotActivateOrDeleteNonCurrentTargetSources() {
        enableRoleChanges();
        writer.update("INSERT INTO role_assignment (id,principal_type,principal_id,role_id,scope_type,status,start_time,end_time,granted_at,updated_at) VALUES (3,'USER',10,2,'PLATFORM','ACTIVE','2080-01-01','2090-01-01','2000-01-01','2000-01-01')");
        for (String state : List.of("future", "expired", "disabled")) {
            if (state.equals("expired")) writer.update("UPDATE role_assignment SET start_time='2000-01-01',end_time='2001-01-01' WHERE id=3");
            if (state.equals("disabled")) writer.update("UPDATE role_assignment SET status='DISABLED',end_time=NULL WHERE id=3");
            var before=jdbc.queryForMap("SELECT * FROM role_assignment WHERE id=3");
            for (boolean grant : List.of(true,false)) {
                var delta=new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta(grant?List.of(2L):List.of(),grant?List.of():List.of(2L));
                assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,()->roleChanges(record->fail("no mutation audit")).execute(10,delta,true,time->roleWrites.precheckUserPlatformRoleChanges(10L,delta,time)));
                assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,()->roleChanges(record->fail("no mutation audit")).execute(10,delta,false,time->roleWrites.applyUserPlatformRoleChanges(10L,delta,time)));
                assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,()->transactions.executeWithoutResult(status->roleWrites.applyUserPlatformRoleChange(10L,2L,grant?"GRANT":"REVOKE")));
                assertEquals(before,jdbc.queryForMap("SELECT * FROM role_assignment WHERE id=3"));
            }
        }
    }
    @Test void roleDeltaRejectsApprovalRolesMissingDelegationAndRevocationAfterPrecheck() {
        enableRoleChanges();var delta=new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta(List.of(2L),List.of());
        var executor=roleChanges(record->{});
        writer.update("UPDATE role SET approval_mode='ONE_STEP' WHERE id=2");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->executor.execute(10,delta,false,time->fail("must deny")));
        writer.update("UPDATE role SET approval_mode='NONE' WHERE id=2");
        executor.execute(10,delta,true,time->roleWrites.precheckUserPlatformRoleChanges(10L,delta,time));
        writer.update("DELETE FROM role_permission WHERE permission_id=4");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->executor.execute(10,delta,false,time->fail("revoked delegation")));
    }
    @Test void roleDeltaAuditFailureRollsBackAndPrecheckCannotMutate() {
        enableRoleChanges();var delta=new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta(List.of(2L),List.of());
        assertThrows(IllegalStateException.class,()->roleChanges(record->{throw new IllegalStateException("audit unavailable");}).execute(10,delta,false,time->roleWrites.applyUserPlatformRoleChanges(10L,delta,time)));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE principal_id=10",Integer.class));
        assertThrows(IllegalStateException.class,()->roleChanges(record->{}).execute(10,delta,true,time->roleWrites.applyUserPlatformRoleChanges(10L,delta,time)));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE principal_id=10",Integer.class));
    }
    private com.tiny.platform.infrastructure.auth.user.pbac.JdbcPlatformUserMutations profileMutations(java.util.function.Consumer<com.tiny.platform.infrastructure.auth.user.pbac.JdbcPlatformUserMutations.Mutation> mutation) {
        return new com.tiny.platform.infrastructure.auth.user.pbac.JdbcPlatformUserMutations(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),decisions::add,mutation);
    }
    private void enableProfileMutations() {
        nativeQueryProfiles();
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        var active=transactions.execute(status->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        for(var item:Map.of(12,"platform:user:profile:create",13,"platform:user:profile:status").entrySet()) {
            writer.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES (?,?,TRUE,0)",item.getKey(),item.getValue());writer.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (1,?,0)",item.getKey());
            rules.add(new PolicyModel.Policy("profile-write-"+item.getKey(),scope,item.getValue(),"platform-user",PolicyModel.Effect.ALLOW,
                new PolicyModel.All(List.of(new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")),new PolicyModel.Text("10")),
                    new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedStatus")),new PolicyModel.Text("DISABLED")))),Set.of()));
        }
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    @Test void profileLifecycleUsesProposedStateAndDoesNotGrantReadOrRoles() {
        enableProfileMutations();var executor=profileMutations(record->{});
        assertThrows(IllegalArgumentException.class,()->executor.create(10,"x".repeat(65),"DISABLED"));
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->executor.changeStatus(10,"ACTIVE"));
        executor.changeStatus(10,"DISABLED");assertEquals("DISABLED",jdbc.queryForObject("SELECT status FROM platform_user_profile WHERE user_id=10",String.class));
        assertEquals(0,targetGrants());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->userQueries(decisions::add).get(10L));
        writer.update("DELETE FROM platform_user_profile WHERE user_id=10");
        executor.create(10,"Exact profile","DISABLED");
        assertEquals("Exact profile",jdbc.queryForObject("SELECT display_name FROM platform_user_profile WHERE user_id=10",String.class));
    }
    @Test void profileMutationRejectsRevocationAndAuditFailureRollsBack() {
        enableProfileMutations();
        assertThrows(IllegalStateException.class,()->profileMutations(record->{throw new IllegalStateException("audit down");}).changeStatus(10,"DISABLED"));
        assertEquals("ACTIVE",jdbc.queryForObject("SELECT status FROM platform_user_profile WHERE user_id=10",String.class));
        writer.update("DELETE FROM role_permission WHERE permission_id=13");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->profileMutations(record->{}).changeStatus(10,"DISABLED"));
    }
    @Test void profileCreateAtomicallyInstallsNativeDisplayWithoutGrantingRolesAndIsImmediatelyReadable() {
        enableProfileMutations();enableUserReads();
        writer.update("DELETE FROM user_scope_profile WHERE user_id=10 AND scope_key='PLATFORM'");
        writer.update("DELETE FROM platform_user_profile WHERE user_id=10");
        int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);
        profileMutations(record->{}).create(10,"New native display","DISABLED");
        assertEquals("New native display",jdbc.queryForObject("SELECT display_name FROM user_scope_profile WHERE user_id=10 AND scope_key='PLATFORM'",String.class));
        assertEquals(1,jdbc.queryForObject("SELECT revision FROM user_scope_profile WHERE user_id=10 AND scope_key='PLATFORM'",Integer.class));
        // Do not use userQueries(): its legacy fixture helper backfills profiles and could mask this defect.
        var query=new com.tiny.platform.infrastructure.auth.user.pbac.JdbcPlatformUserQueries(source,manager,policies,registry,clock,ZoneOffset.UTC,decisions::add);
        assertTrue(query.get(10L).isPresent());
        assertEquals(0,targetGrants());assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
        assertEquals("DISABLED",jdbc.queryForObject("SELECT status FROM platform_user_profile WHERE user_id=10",String.class));
    }
    @Test void profileCreateRetainsExistingScopeDataAndRejectsDuplicateDisabledProfile() {
        enableProfileMutations();
        writer.update("UPDATE user_scope_profile SET display_name='Preserved',revision=9 WHERE user_id=10 AND scope_key='PLATFORM'");
        var before=jdbc.queryForMap("SELECT * FROM user_scope_profile WHERE user_id=10 AND scope_key='PLATFORM'");
        writer.update("DELETE FROM platform_user_profile WHERE user_id=10");
        var executor=profileMutations(record->{});executor.create(10,"New label","DISABLED");
        assertEquals(before,jdbc.queryForMap("SELECT * FROM user_scope_profile WHERE user_id=10 AND scope_key='PLATFORM'"));
        assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,()->executor.create(10,"Replacement","DISABLED"));
        assertEquals("DISABLED",jdbc.queryForObject("SELECT status FROM platform_user_profile WHERE user_id=10",String.class));
        assertEquals(before,jdbc.queryForMap("SELECT * FROM user_scope_profile WHERE user_id=10 AND scope_key='PLATFORM'"));
    }
    @Test void profileCreateAuditFailureRollsBackBothProfilesAndAllowsExplicitRetry() {
        enableProfileMutations();
        writer.update("DELETE FROM user_scope_profile WHERE user_id=10 AND scope_key='PLATFORM'");
        writer.update("DELETE FROM platform_user_profile WHERE user_id=10");
        assertThrows(IllegalStateException.class,()->profileMutations(record->{throw new IllegalStateException("audit down");}).create(10,"New label","DISABLED"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM platform_user_profile WHERE user_id=10",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM user_scope_profile WHERE user_id=10 AND scope_key='PLATFORM'",Integer.class));
        profileMutations(record->{}).create(10,"New label","DISABLED");
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM user_scope_profile WHERE user_id=10 AND scope_key='PLATFORM'",Integer.class));
    }
    @Test void profileStatusCanRequireRecentTotpAndCannotCommitAfterProofExpiry() {
        enableProfileMutations();
        var active=transactions.execute(status->policies.readActiveForExecution());var constraints=new ArrayList<>(active.platformConstraints());
        constraints.add(new PolicyModel.PlatformConstraint("profile-totp","platform:user:profile:status","platform-user",
            new PolicyModel.Not(new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text("RECENT")))));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,active.policies(),constraints),"fixture-publisher");
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->profileMutations(record->{}).changeStatus(10,"DISABLED"));
        verifiedTotpAt(clock.instant().minusMillis(299500));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->profileMutations(record->clock.advanceMillis(500)).changeStatus(10,"DISABLED"));
        assertEquals("ACTIVE",jdbc.queryForObject("SELECT status FROM platform_user_profile WHERE user_id=10",String.class));
    }
    private com.tiny.platform.infrastructure.auth.role.pbac.JdbcRoleQueries managedRoles(java.util.function.Consumer<PbacExecutionService.AuditRecord> audit) {
        return new com.tiny.platform.infrastructure.auth.role.pbac.JdbcRoleQueries(source,manager,policies,registry,clock,ZoneOffset.UTC,audit);
    }
    private void enableManagedRoleRead() {
        writer.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES (14,'access:role:read',TRUE,0)");writer.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (1,14,0)");
        var active=transactions.execute(status->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        rules.add(new PolicyModel.Policy("managed-role-2",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),"access:role:read","managed-role",PolicyModel.Effect.ALLOW,
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new PolicyModel.Text("2")),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    @Test void managedRoleReadFiltersBeforePageAndNeverReturnsPermissionBindings() {
        enableManagedRoleRead();var queries=managedRoles(decisions::add);
        var result=queries.list(new com.tiny.platform.identityaccess.application.dto.role.RoleRequestDto(),0,1);
        assertEquals(1,result.total());assertEquals(2L,result.records().getFirst().getId());assertNull(result.records().getFirst().getPermissionIds());
        assertTrue(queries.detail(1).isEmpty());assertEquals(2L,queries.detail(2).orElseThrow().getId());assertEquals(1,queries.options().size());
        var query=new com.tiny.platform.identityaccess.application.dto.role.RoleRequestDto();query.setName("%' OR 1=1");assertEquals(0,queries.list(query,0,10).total());
    }
    @Test void managedRoleReadRequiresCurrentSourcesScopeAndOwningTransaction() {
        enableManagedRoleRead();var queries=managedRoles(decisions::add);
        assertThrows(IllegalStateException.class,()->transactions.execute(tx->queries.detail(2)));
        assertThrows(IllegalStateException.class,()->managedRoles(record->clock.advance()).detail(2));
        writer.update("DELETE FROM role_permission WHERE permission_id=14");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.detail(2));
        TenantContext.setActiveScopeType("DEPT");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.options());
    }
    @Test void managedTenantRoleReadIsScopedAndRejectsRevokedMembership() {
        jdbc.execute("CREATE TABLE tenant (id BIGINT PRIMARY KEY,enabled BOOLEAN,lifecycle_status VARCHAR(16),expires_at DATETIME) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE tenant_user (id BIGINT PRIMARY KEY,user_id BIGINT,tenant_id BIGINT,status VARCHAR(16),joined_at DATETIME,left_at DATETIME,INDEX idx_tenant_user_tenant_status(tenant_id,status)) ENGINE=InnoDB");
        jdbc.update("INSERT INTO tenant VALUES (21,TRUE,'ACTIVE',NULL),(22,TRUE,'ACTIVE',NULL)");
        jdbc.update("INSERT INTO tenant_user VALUES (71,7,21,'ACTIVE','2000-01-01',NULL)");
        jdbc.update("INSERT INTO role (id,tenant_id,role_level,code,name,enabled,builtin,risk_level,approval_mode,created_at) VALUES (3,21,'TENANT','READER','Reader',TRUE,FALSE,'NORMAL','NONE',CURRENT_TIMESTAMP),(4,21,'TENANT','VISIBLE','Visible',TRUE,FALSE,'NORMAL','NONE',CURRENT_TIMESTAMP),(5,22,'TENANT','OTHER','Other',TRUE,FALSE,'NORMAL','NONE',CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES (14,'access:role:read',TRUE,21)");jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (3,14,21)");
        jdbc.update("INSERT INTO role_assignment (id,principal_type,principal_id,role_id,scope_type,scope_id,tenant_id,status,start_time,end_time,granted_at,updated_at) VALUES (2,'USER',7,3,'TENANT',21,21,'ACTIVE','2000-01-01','2099-01-01','2000-01-01','2000-01-01')");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        rules.add(new PolicyModel.Policy("tenant-managed-4",new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),"access:role:read","managed-role",PolicyModel.Effect.ALLOW,
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new PolicyModel.Text("4")),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
        var principal=new com.tiny.platform.core.oauth.model.SecurityUser(7L,21L,"reader","",List.of(),true,true,true,true);
        SecurityContextHolder.getContext().setAuthentication(org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(principal,null,List.of()));
        TenantContext.setActiveTenantId(21L);TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveScopeId(21L);fixtureLoginCredential();
        var queries=managedRoles(decisions::add);
        assertEquals(1,queries.list(new com.tiny.platform.identityaccess.application.dto.role.RoleRequestDto(),0,1).total());
        assertEquals(4L,queries.options().getFirst().getId());assertTrue(queries.detail(2).isEmpty());assertTrue(queries.detail(5).isEmpty());
        TenantContext.setActiveTenantId(22L);TenantContext.setActiveScopeId(22L);
        assertThrows(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected.class,()->queries.detail(5));
        TenantContext.setActiveTenantId(21L);TenantContext.setActiveScopeId(21L);
        writer.update("UPDATE tenant_user SET status='LEFT' WHERE id=71");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.options());
    }

    private void enablePermissionChanges() {
        jdbc.execute("ALTER TABLE role_permission ADD tenant_id BIGINT, ADD created_at DATETIME, ADD created_by VARCHAR(64), DROP COLUMN normalized_tenant_id, ADD normalized_tenant_id BIGINT GENERATED ALWAYS AS (IFNULL(tenant_id,0)) STORED");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        var actions=List.of("access:role:permissions:change","access:permission:grant","access:permission:revoke");
        for(int i=0;i<3;i++) {
            jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES (?,?,TRUE,0)",20+i,actions.get(i));
            jdbc.update("INSERT INTO role_permission (role_id,permission_id) VALUES (1,?)",20+i);
            rules.add(new PolicyModel.Policy("permission-delta-"+i,scope,actions.get(i),i==0?"managed-role":"permission",PolicyModel.Effect.ALLOW,
                new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new PolicyModel.Text("2")),Set.of()));
        }
        jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES (23,'example:document:read',TRUE,0),(24,'example:document:write',TRUE,0),(25,'example:document:delete',TRUE,0),(26,'other:document:read',TRUE,21)");
        jdbc.update("INSERT INTO role_permission (role_id,permission_id) VALUES (2,23),(2,25)");
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.infrastructure.auth.role.pbac.JdbcRolePermissionChanges permissionChanges(java.util.function.Consumer<com.tiny.platform.infrastructure.auth.role.pbac.JdbcRolePermissionChanges.Mutation> mutations) {
        return new com.tiny.platform.infrastructure.auth.role.pbac.JdbcRolePermissionChanges(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),decisions::add,mutations);
    }
    private List<Long> targetPermissions(){return jdbc.queryForList("SELECT permission_id FROM role_permission WHERE role_id=2 ORDER BY permission_id",Long.class);}
    @Test void permissionDeltaPreservesUnmentionedBindingsAndAuditsAtomicResult() {
        enablePermissionChanges();var changes=new ArrayList<com.tiny.platform.infrastructure.auth.role.pbac.JdbcRolePermissionChanges.Mutation>();
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->permissionChanges(changes::add).change(2,new com.tiny.platform.identityaccess.application.dto.role.RolePermissionDelta(List.of(24L),List.of())));
        assertTrue(changes.isEmpty());assertEquals(List.of(23L,25L),targetPermissions());
        permissionChanges(changes::add).change(2,new com.tiny.platform.identityaccess.application.dto.role.RolePermissionDelta(List.of(),List.of(23L)));
        assertEquals(List.of(25L),targetPermissions());assertEquals(List.of(23L,25L),changes.getFirst().before());assertEquals(List.of(25L),changes.getFirst().after());
    }
    @Test void permissionDeltaRequiresIndependentDelegationAndRejectsCrossScopeTargets() {
        enablePermissionChanges();var changes=permissionChanges(record->{});
        jdbc.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=21");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->changes.change(2,new com.tiny.platform.identityaccess.application.dto.role.RolePermissionDelta(List.of(24L),List.of(23L))));
        assertEquals(List.of(23L,25L),targetPermissions());
        jdbc.update("INSERT INTO role_permission (role_id,permission_id) VALUES (1,21)");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->changes.change(2,new com.tiny.platform.identityaccess.application.dto.role.RolePermissionDelta(List.of(26L),List.of())));
        assertEquals(List.of(23L,25L),targetPermissions());
    }
    @Test void permissionDeltaRollsBackAuditFailureAndExpiry() {
        enablePermissionChanges();var delta=new com.tiny.platform.identityaccess.application.dto.role.RolePermissionDelta(List.of(),List.of(23L));
        assertThrows(IllegalStateException.class,()->permissionChanges(record->{throw new IllegalStateException("audit unavailable");}).change(2,delta));
        assertEquals(List.of(23L,25L),targetPermissions());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->permissionChanges(record->clock.advance()).change(2,delta));
        assertEquals(List.of(23L,25L),targetPermissions());
    }
    @Test void permissionDeltaComposesInOwningTransactionWithoutIndependentCommit() {
        enablePermissionChanges();var owner=new TransactionTemplate(manager);owner.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        assertThrows(IllegalStateException.class,()->owner.executeWithoutResult(tx->{
            permissionChanges(record->{}).change(2,new com.tiny.platform.identityaccess.application.dto.role.RolePermissionDelta(List.of(),List.of(23L)));
            throw new IllegalStateException("outer workflow rejected");
        }));
        assertEquals(List.of(23L,25L),targetPermissions());
    }
    @Test void tenantPermissionDeltaRequiresCurrentMembershipAndSameTenantPermission() {
        enablePermissionChanges();
        jdbc.execute("CREATE TABLE tenant (id BIGINT PRIMARY KEY,enabled BOOLEAN,lifecycle_status VARCHAR(16),expires_at DATETIME) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE tenant_user (id BIGINT PRIMARY KEY,user_id BIGINT,tenant_id BIGINT,status VARCHAR(16),joined_at DATETIME,left_at DATETIME,INDEX idx_tenant_user_tenant_status(tenant_id,status)) ENGINE=InnoDB");
        jdbc.update("INSERT INTO tenant VALUES (21,TRUE,'ACTIVE',NULL)");jdbc.update("INSERT INTO tenant_user VALUES (71,7,21,'ACTIVE','2000-01-01',NULL)");
        jdbc.update("UPDATE role SET tenant_id=21,role_level='TENANT' WHERE id IN (1,2)");
        jdbc.update("UPDATE role_assignment SET tenant_id=21,scope_type='TENANT',scope_id=21 WHERE id=1");
        jdbc.update("UPDATE role_permission SET tenant_id=21");jdbc.update("UPDATE permission SET normalized_tenant_id=21 WHERE id BETWEEN 20 AND 25");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=active.policies().stream().map(rule->rule.id().startsWith("permission-delta-")?
            new PolicyModel.Policy(rule.id(),new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),rule.action(),rule.resourceType(),rule.effect(),rule.condition(),rule.obligations()):rule).toList();
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
        var principal=new SecurityUser(7L,21L,"reader","",List.of(),true,true,true,true);
        SecurityContextHolder.getContext().setAuthentication(org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(principal,null,List.of()));
        TenantContext.setActiveTenantId(21L);TenantContext.setActiveScopeId(21L);TenantContext.setActiveScopeType("TENANT");fixtureLoginCredential();
        enablePermissionReads(21L);assertEquals(List.of(23L),permissionQueries(decisions::add).visiblePermissionIds(2));
        var delta=new com.tiny.platform.identityaccess.application.dto.role.RolePermissionDelta(List.of(),List.of(23L));
        permissionChanges(record->{}).change(2,delta);assertEquals(List.of(25L),targetPermissions());
        jdbc.update("UPDATE tenant_user SET status='LEFT' WHERE id=71");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->permissionChanges(record->{}).change(2,delta));
    }
    @Test void permissionDeltaDurableAuditUsesRoleScopeAndRollsBackTogether() {
        enablePermissionChanges();var delta=new com.tiny.platform.identityaccess.application.dto.role.RolePermissionDelta(List.of(),List.of(23L));
        java.util.function.Consumer<com.tiny.platform.infrastructure.auth.role.pbac.JdbcRolePermissionChanges.Mutation> write=record->transactionalAudit.logRolePermissionMutation(record.tenantId(),record.roleId(),"access:role:permissions:change",new tools.jackson.databind.ObjectMapper().writeValueAsString(record),false);
        assertThrows(IllegalStateException.class,()->permissionChanges(record->{write.accept(record);throw new IllegalStateException("owning unit failed");}).change(2,delta));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE event_type='PBAC_MUTATION'",Integer.class));
        permissionChanges(write).change(2,delta);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE event_type='PBAC_MUTATION' AND role_id=2 AND target_user_id IS NULL AND tenant_id IS NULL AND scope_type='PLATFORM'",Integer.class));
    }
    @Test void permissionBindingHttpReadsAndDeltaRecheckCurrentAuthority() throws Exception {
        enablePermissionChanges();enablePermissionReads(null);
        var roleService=new com.tiny.platform.infrastructure.auth.role.service.RoleServiceImpl(mock(com.tiny.platform.identityaccess.application.service.RoleQueries.class),permissionChanges(record->{}),permissionQueries(decisions::add),roleDefinitions(record->{}));
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new com.tiny.platform.application.controller.role.RoleController(roleService))
            .setControllerAdvice(new com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler(),new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/sys/roles/2/permissions"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().json("[23]"));
        String body="{\"addPermissionIds\":[],\"removePermissionIds\":[23]}";
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/sys/roles/2/permissions").contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(body))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNoContent());
        assertEquals(List.of(25L),targetPermissions());
        writer.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=20");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/sys/roles/2/permissions").contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(body))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        assertEquals(List.of(25L),targetPermissions());
    }
    private void enablePermissionReads(Long tenantId) {
        jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES (27,'access:role:permissions:read',TRUE,?)",tenantId==null?0:tenantId);
        jdbc.update("INSERT INTO role_permission (tenant_id,role_id,permission_id) VALUES (?,1,27)",tenantId);
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        rules.add(new PolicyModel.Policy("binding-read-23",new PolicyModel.Scope(tenantId==null?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,tenantId==null?"platform":tenantId.toString()),
            "access:role:permissions:read","role-permission",PolicyModel.Effect.ALLOW,new PolicyModel.All(List.of(
                new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new PolicyModel.Text("2")),
                new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionId")),new PolicyModel.Text("23")))),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.infrastructure.auth.role.pbac.JdbcRolePermissionQueries permissionQueries(java.util.function.Consumer<PbacExecutionService.AuditRecord> audit) {
        return new com.tiny.platform.infrastructure.auth.role.pbac.JdbcRolePermissionQueries(source,manager,policies,registry,clock,ZoneOffset.UTC,audit);
    }
    @Test void bindingReadFiltersPermissionObjectsAndDeltaPreservesInvisibleBindings() {
        enablePermissionChanges();enablePermissionReads(null);var queries=permissionQueries(decisions::add);
        assertEquals(List.of(23L),queries.visiblePermissionIds(2));assertTrue(queries.visiblePermissionIds(1).isEmpty());
        permissionChanges(record->{}).change(2,new com.tiny.platform.identityaccess.application.dto.role.RolePermissionDelta(List.of(),queries.visiblePermissionIds(2)));
        assertEquals(List.of(25L),targetPermissions());assertTrue(queries.visiblePermissionIds(2).isEmpty());
    }
    @Test void bindingReadRejectsRevocationExpiryAndHasNoDelegationAuthority() {
        enablePermissionChanges();enablePermissionReads(null);var queries=permissionQueries(decisions::add);
        jdbc.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id IN (20,21,22)");
        assertEquals(List.of(23L),queries.visiblePermissionIds(2));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->permissionChanges(record->{}).change(2,new com.tiny.platform.identityaccess.application.dto.role.RolePermissionDelta(List.of(24L),List.of())));
        assertThrows(IllegalStateException.class,()->permissionQueries(record->clock.advance()).visiblePermissionIds(2));
        jdbc.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=27");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.visiblePermissionIds(2));
    }
    private void enableRoleDefinitions() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS menu(id BIGINT PRIMARY KEY,tenant_id BIGINT,resource_level VARCHAR(16),path VARCHAR(200),parent_id BIGINT,type INT,enabled BOOLEAN)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS role_navigation_grant(role_id BIGINT,carrier_type VARCHAR(16),carrier_id BIGINT,created_at DATETIME(6),created_by BIGINT,PRIMARY KEY(role_id,carrier_type,carrier_id))");
        jdbc.execute("CREATE TABLE IF NOT EXISTS role_navigation_revision(role_id BIGINT PRIMARY KEY,revision BIGINT)");
        jdbc.update("INSERT INTO menu(id,tenant_id,resource_level,path,parent_id,type,enabled) VALUES(90001,NULL,'PLATFORM','/',NULL,1,1),(90002,NULL,'PLATFORM','/profile',NULL,0,1),(90003,NULL,'PLATFORM','/profile/center',90002,1,1),(90004,NULL,'PLATFORM','/profile/setting',90002,1,1)");
        jdbc.execute("CREATE TABLE role_data_scope (role_id BIGINT) ENGINE=InnoDB");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        var actions=List.of("access:role:create","access:role:update","access:role:delete");
        for(int i=0;i<actions.size();i++) {
            jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES (?,?,TRUE,0)",30+i,actions.get(i));
            jdbc.update("INSERT INTO role_permission (role_id,permission_id,normalized_tenant_id) VALUES (1,?,0)",30+i);
            rules.add(new PolicyModel.Policy("role-definition-"+i,new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),actions.get(i),"managed-role",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        }
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.infrastructure.auth.role.pbac.JdbcRoleDefinitions roleDefinitions(java.util.function.Consumer<com.tiny.platform.infrastructure.auth.role.pbac.JdbcRoleDefinitions.Mutation> mutations) {
        return new com.tiny.platform.infrastructure.auth.role.pbac.JdbcRoleDefinitions(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),decisions::add,mutations);
    }
    private com.tiny.platform.identityaccess.application.dto.role.RoleCreateUpdateDto roleDefinition(String code,String name) {
        var dto=new com.tiny.platform.identityaccess.application.dto.role.RoleCreateUpdateDto();dto.setCode(code);dto.setName(name);dto.setEnabled(true);return dto;
    }
    @Test void roleDefinitionLifecycleInitializesNavigationWithoutBusinessBindingsAndPreservesIdentity() {
        enableRoleDefinitions();var events=new ArrayList<com.tiny.platform.infrastructure.auth.role.pbac.JdbcRoleDefinitions.Mutation>();var definitions=roleDefinitions(events::add);
        long id=definitions.create(roleDefinition("NEW_ROLE","New role"));
        assertEquals(4,jdbc.queryForObject("SELECT COUNT(*) FROM role_navigation_grant WHERE role_id=?",Integer.class,id));
        assertEquals(List.of("MENU:90001","MENU:90002","MENU:90003","MENU:90004"),events.getFirst().after().get("initialNavigationKeys"));
        jdbc.update("DELETE FROM role_navigation_grant WHERE role_id=? AND carrier_id=90004",id);
        var signals=new com.tiny.platform.core.oauth.security.PermissionVersionReadRepository(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(source));
        var snapshot=signals.findRoleDefinitionSnapshots(List.of(id),null).getFirst();assertTrue(snapshot.enabled());
        assertTrue(signals.findRoleDefinitionSnapshots(List.of(id),21L).isEmpty());
        var disable=roleDefinition("NEW_ROLE","New role");disable.setEnabled(false);definitions.update(id,disable);
        assertFalse(signals.findRoleDefinitionSnapshots(List.of(id),null).getFirst().enabled());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission WHERE role_id=?",Integer.class,id));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE role_id=?",Integer.class,id));
        definitions.update(id,roleDefinition("NEW_ROLE","Renamed"));
        assertEquals("Renamed",jdbc.queryForObject("SELECT name FROM role WHERE id=?",String.class,id));
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM role_navigation_grant WHERE role_id=?",Integer.class,id));
        assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,()->definitions.update(id,roleDefinition("OTHER_CODE","Renamed")));
        definitions.delete(id);assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role WHERE id=?",Integer.class,id));
        assertEquals(4,events.size());assertTrue(events.getFirst().before().isEmpty());assertTrue(events.getLast().after().isEmpty());
        assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,()->definitions.delete(2));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role WHERE id=2",Integer.class));
    }
    @Test void roleDefinitionPoliciesCompareLockedOriginalAndProposedAttributes() {
        enableRoleDefinitions();var active=transactions.execute(tx->policies.readActiveForExecution());var constraints=new ArrayList<>(active.platformConstraints());
        constraints.add(new PolicyModel.PlatformConstraint("deny-risk-escalation","access:role:update","managed-role",new PolicyModel.All(List.of(
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"riskLevel")),new PolicyModel.Text("NORMAL")),
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedRiskLevel")),new PolicyModel.Text("CRITICAL"))))));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,active.policies(),constraints),"fixture-publisher");
        var change=roleDefinition("TARGET","Changed");change.setRiskLevel("CRITICAL");
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->roleDefinitions(record->{}).update(2,change));
        assertEquals("NORMAL",jdbc.queryForObject("SELECT risk_level FROM role WHERE id=2",String.class));
        change.setRiskLevel("HIGH");roleDefinitions(record->{}).update(2,change);
        assertEquals("HIGH",jdbc.queryForObject("SELECT risk_level FROM role WHERE id=2",String.class));
    }
    @Test void roleDefinitionFailuresRollbackIncludingOwningWorkflowTransaction() {
        enableRoleDefinitions();var change=roleDefinition("TARGET","Changed");
        assertThrows(IllegalStateException.class,()->roleDefinitions(record->{throw new IllegalStateException("audit unavailable");}).update(2,change));
        assertEquals("Target",jdbc.queryForObject("SELECT name FROM role WHERE id=2",String.class));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->roleDefinitions(record->clock.advance()).update(2,change));
        assertEquals("Target",jdbc.queryForObject("SELECT name FROM role WHERE id=2",String.class));
        var owner=new TransactionTemplate(manager);owner.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        assertThrows(IllegalStateException.class,()->owner.executeWithoutResult(tx->{roleDefinitions(record->{}).update(2,change);throw new IllegalStateException("outer failure");}));
        assertEquals("Target",jdbc.queryForObject("SELECT name FROM role WHERE id=2",String.class));
        writer.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=31");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->roleDefinitions(record->{}).update(2,change));
    }
    @Test void roleDefinitionHttpUsesCurrentPolicyAndRejectsImplicitIdentifiers() throws Exception {
        enableRoleDefinitions();
        var roleService=new com.tiny.platform.infrastructure.auth.role.service.RoleServiceImpl(mock(com.tiny.platform.identityaccess.application.service.RoleQueries.class),permissionChanges(record->{}),permissionQueries(decisions::add),roleDefinitions(record->{}));
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new com.tiny.platform.application.controller.role.RoleController(roleService))
            .setControllerAdvice(new com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler(),new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();
        var mapper=new tools.jackson.databind.ObjectMapper();String body=mapper.writeValueAsString(roleDefinition("HTTP_CREATED","HTTP created"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/sys/roles").contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(body))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isCreated());
        for(String field:List.of("id","permissionIds","userIds")) {
            var bad=mapper.readValue(body,java.util.LinkedHashMap.class);bad.put(field,field.equals("id")?1:List.of(1));
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/sys/roles").contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(bad)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        }
        body=mapper.writeValueAsString(roleDefinition("TARGET","Changed"));
        String immutableCodeBody=mapper.writeValueAsString(roleDefinition("OTHER_CODE","Must not persist"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/sys/roles/2").contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(immutableCodeBody))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        assertEquals("TARGET",jdbc.queryForObject("SELECT code FROM role WHERE id=2",String.class));
        assertEquals("Target",jdbc.queryForObject("SELECT name FROM role WHERE id=2",String.class));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/sys/roles/2").contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(body))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNoContent());
        writer.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=31");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/sys/roles/2").contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(immutableCodeBody))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/sys/roles/2").contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(body))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
    }
    @Test void tenantRoleDefinitionRequiresMatchingIdentityAndCurrentMembership() {
        enableRoleDefinitions();
        jdbc.execute("CREATE TABLE tenant (id BIGINT PRIMARY KEY,enabled BOOLEAN,lifecycle_status VARCHAR(16),expires_at DATETIME) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE tenant_user (id BIGINT PRIMARY KEY,user_id BIGINT,tenant_id BIGINT,status VARCHAR(16),joined_at DATETIME,left_at DATETIME,INDEX idx_tenant_user_tenant_status(tenant_id,status)) ENGINE=InnoDB");
        jdbc.update("INSERT INTO tenant VALUES (21,TRUE,'ACTIVE',NULL)");jdbc.update("INSERT INTO tenant_user VALUES (71,7,21,'ACTIVE','2000-01-01',NULL)");
        jdbc.update("UPDATE role SET tenant_id=21,role_level='TENANT' WHERE id IN (1,2)");
        jdbc.update("UPDATE role_assignment SET tenant_id=21,scope_type='TENANT',scope_id=21 WHERE id=1");
        jdbc.update("UPDATE role_permission SET normalized_tenant_id=21");jdbc.update("UPDATE permission SET normalized_tenant_id=21 WHERE id BETWEEN 30 AND 32");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=active.policies().stream().map(rule->rule.id().startsWith("role-definition-")?
            new PolicyModel.Policy(rule.id(),new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),rule.action(),rule.resourceType(),rule.effect(),rule.condition(),rule.obligations()):rule).toList();
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
        var principal=new SecurityUser(7L,21L,"reader","",List.of(),true,true,true,true);
        SecurityContextHolder.getContext().setAuthentication(org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(principal,null,List.of()));
        TenantContext.setActiveTenantId(21L);TenantContext.setActiveScopeId(21L);TenantContext.setActiveScopeType("TENANT");fixtureLoginCredential();
        var definitions=roleDefinitions(record->{});definitions.update(2,roleDefinition("TARGET","Changed"));
        TenantContext.setActiveTenantId(22L);TenantContext.setActiveScopeId(22L);
        assertThrows(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected.class,()->definitions.create(roleDefinition("CROSS_SCOPE","Cross scope")));
        TenantContext.setActiveTenantId(21L);TenantContext.setActiveScopeId(21L);
        jdbc.update("UPDATE tenant_user SET status='LEFT' WHERE id=71");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->definitions.update(2,roleDefinition("TARGET","Denied")));
    }
    @Test void roleDefinitionRecentProofAndDurableAuditShareCommitBoundary() {
        enableRoleDefinitions();var active=transactions.execute(tx->policies.readActiveForExecution());var constraints=new ArrayList<>(active.platformConstraints());
        constraints.add(new PolicyModel.PlatformConstraint("definition-totp","access:role:update","managed-role",new PolicyModel.Not(new PolicyModel.Equal(
            (new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text("RECENT")))));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,active.policies(),constraints),"fixture-publisher");
        var change=roleDefinition("TARGET","Changed");
        java.util.function.Consumer<com.tiny.platform.infrastructure.auth.role.pbac.JdbcRoleDefinitions.Mutation> write=record->transactionalAudit.logRoleDefinitionMutation(record.tenantId(),record.roleId(),record.action(),new tools.jackson.databind.ObjectMapper().writeValueAsString(record));
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->roleDefinitions(write).update(2,change));
        verifiedTotpAt(clock.instant().minusMillis(299500));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->roleDefinitions(record->{write.accept(record);clock.advanceMillis(500);}).update(2,change));
        assertEquals("Target",jdbc.queryForObject("SELECT name FROM role WHERE id=2",String.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE module='managed-role' AND event_type='PBAC_MUTATION'",Integer.class));
        verifiedTotpAt(clock.instant());roleDefinitions(write).update(2,change);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE module='managed-role' AND event_type='PBAC_MUTATION' AND role_id=2 AND tenant_id IS NULL",Integer.class));
    }
    private void enablePermissionCatalog() {
        jdbc.execute("ALTER TABLE permission ADD tenant_id BIGINT, MODIFY permission_name VARCHAR(128) NULL, ADD module_code VARCHAR(64), ADD updated_at DATETIME, ADD built_in_flag BOOLEAN NOT NULL DEFAULT FALSE");
        jdbc.update("UPDATE permission SET tenant_id=NULLIF(normalized_tenant_id,0),permission_name=permission_code,module_code='example',updated_at='2026-09-30'");
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,normalized_tenant_id,permission_name,module_code,updated_at) VALUES (40,'access:permission:read',TRUE,0,'Read','access','2026-09-30'),(41,'access:permission:roles:read',TRUE,0,'Bindings','access','2026-09-30')");
        jdbc.update("INSERT INTO role_permission (role_id,permission_id) VALUES (1,40),(1,41),(1,23)");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        var id=new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionId")),new PolicyModel.Text("23"));
        rules.add(new PolicyModel.Policy("permission-definition-read",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),"access:permission:read","permission",PolicyModel.Effect.ALLOW,id,Set.of()));
        rules.add(new PolicyModel.Policy("permission-role-read",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),"access:permission:roles:read","permission-role",PolicyModel.Effect.ALLOW,
            new PolicyModel.All(List.of(id,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new PolicyModel.Text("2")))),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.infrastructure.auth.permission.pbac.JdbcPermissionQueries permissionCatalog(java.util.function.Consumer<PbacExecutionService.AuditRecord> audit) {
        return new com.tiny.platform.infrastructure.auth.permission.pbac.JdbcPermissionQueries(source,manager,policies,registry,clock,ZoneOffset.UTC,audit);
    }
    @Test void permissionCatalogFiltersBeforeLimitAndNeverIncludesRoleBindings() {
        enablePermissionChanges();enablePermissionCatalog();var queries=permissionCatalog(decisions::add);
        assertEquals(List.of(23L),queries.list(null,null,null).stream().map(row->row.id()).toList());
        assertEquals(23L,queries.options(null,1).getFirst().id());assertTrue(queries.detail(24).isEmpty());assertTrue(queries.detail(26).isEmpty());
        assertTrue(queries.list("%' OR 1=1",null,null).isEmpty());assertTrue(queries.list(null,"other",null).isEmpty());
        assertFalse(java.util.Arrays.stream(com.tiny.platform.accesscontrol.application.dto.PermissionManagementDtos.PermissionDetailDto.class.getRecordComponents()).anyMatch(c->c.getName().equals("boundRoles")));
        assertFalse(java.util.Arrays.stream(com.tiny.platform.accesscontrol.application.dto.PermissionManagementDtos.PermissionListItemDto.class.getRecordComponents()).anyMatch(c->c.getName().equals("boundRoleCount")));
        assertEquals(List.of(2L),queries.roles(23).stream().map(row->row.roleId()).toList());
    }
    @Test void permissionCatalogAndReverseBindingsHaveIndependentCurrentAuthority() {
        enablePermissionChanges();enablePermissionCatalog();var queries=permissionCatalog(decisions::add);
        jdbc.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id IN (21,22,41)");
        assertTrue(queries.detail(23).isPresent());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.roles(23));
        jdbc.update("INSERT INTO role_permission (role_id,permission_id) VALUES (1,41)");jdbc.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=40");
        assertEquals(1,queries.roles(23).size());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.options(null,10));
    }
    @Test void permissionCatalogRejectsExpiredFactsAndCallerSnapshotTransactions() {
        enablePermissionChanges();enablePermissionCatalog();
        assertThrows(IllegalStateException.class,()->transactions.execute(tx->permissionCatalog(decisions::add).list(null,null,null)));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->permissionCatalog(record->clock.advance()).detail(23));
        assertThrows(IllegalArgumentException.class,()->permissionCatalog(decisions::add).options(null,101));
        writer.update("UPDATE role_assignment SET status='REVOKED' WHERE id=1");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->permissionCatalog(decisions::add).roles(23));
    }
    @Test void tenantPermissionCatalogRejectsCrossScopeIdentityAndRevokedMembership() {
        enablePermissionChanges();enablePermissionCatalog();enablePermissionStatus();
        jdbc.execute("CREATE TABLE tenant (id BIGINT PRIMARY KEY,enabled BOOLEAN,lifecycle_status VARCHAR(16),expires_at DATETIME) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE tenant_user (id BIGINT PRIMARY KEY,user_id BIGINT,tenant_id BIGINT,status VARCHAR(16),joined_at DATETIME,left_at DATETIME,INDEX idx_tenant_user_tenant_status(tenant_id,status)) ENGINE=InnoDB");
        jdbc.update("INSERT INTO tenant VALUES (21,TRUE,'ACTIVE',NULL)");jdbc.update("INSERT INTO tenant_user VALUES (71,7,21,'ACTIVE','2000-01-01',NULL)");
        jdbc.update("UPDATE role SET tenant_id=21,role_level='TENANT' WHERE id IN (1,2)");
        jdbc.update("UPDATE role_assignment SET tenant_id=21,scope_type='TENANT',scope_id=21 WHERE id=1");
        jdbc.update("UPDATE role_permission SET tenant_id=21");jdbc.update("UPDATE permission SET tenant_id=21,normalized_tenant_id=21 WHERE id IN (23,40,41,42)");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=active.policies().stream().map(rule->Set.of("permission-definition-read","permission-role-read","permission-status").contains(rule.id())?
            new PolicyModel.Policy(rule.id(),new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),rule.action(),rule.resourceType(),rule.effect(),rule.condition(),rule.obligations()):rule).toList();
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
        var principal=new SecurityUser(7L,21L,"reader","",List.of(),true,true,true,true);
        SecurityContextHolder.getContext().setAuthentication(org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(principal,null,List.of()));
        TenantContext.setActiveTenantId(21L);TenantContext.setActiveScopeId(21L);TenantContext.setActiveScopeType("TENANT");fixtureLoginCredential();
        var queries=permissionCatalog(decisions::add);assertEquals(23L,queries.options(null,10).getFirst().id());assertEquals(2L,queries.roles(23).getFirst().roleId());
        assertTrue(queries.detail(25).isEmpty());
        permissionStatus(record->{}).update(23,false);
        assertFalse(jdbc.queryForObject("SELECT enabled FROM permission WHERE id=23",Boolean.class));
        TenantContext.setActiveTenantId(22L);TenantContext.setActiveScopeId(22L);
        assertThrows(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected.class,()->queries.detail(23));
        TenantContext.setActiveTenantId(21L);TenantContext.setActiveScopeId(21L);jdbc.update("UPDATE tenant_user SET status='LEFT' WHERE id=71");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.options(null,10));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->permissionStatus(record->{}).update(23,true));
    }
    @Test void permissionHttpQueriesUseCurrentFinalPolicyForDefinitionsAndBindings() throws Exception {
        enablePermissionChanges();enablePermissionCatalog();var queries=permissionCatalog(decisions::add);
        var management=new com.tiny.platform.accesscontrol.infrastructure.spring.permission.PermissionManagementServiceImpl(queries,mock(com.tiny.platform.accesscontrol.application.service.PermissionStatusChanges.class));
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(
            new com.tiny.platform.accesscontrol.adapter.web.permission.PermissionManagementController(management),
            new com.tiny.platform.accesscontrol.adapter.web.permission.PermissionLookupController(new com.tiny.platform.accesscontrol.infrastructure.spring.permission.PermissionLookupServiceImpl(queries)))
            .setControllerAdvice(new com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler(),new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();
        for(String path:List.of("/sys/permissions","/sys/permissions/options","/sys/permissions/23","/sys/permissions/23/roles"))
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path)).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        writer.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=41");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/sys/permissions/23/roles")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/sys/permissions/23")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        writer.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=40");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/sys/permissions/options")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
    }

    @Test void tenantLifecycleBatchDeletionIsAtomicAndRejectsAmbiguousTargets(){
        enableTenantLifecycle();var service=tenantLifecycle(record->{});assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.deleteBatch(List.of(21L,22L)));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM tenant WHERE deleted_at IS NOT NULL",Integer.class));
        assertThrows(IllegalArgumentException.class,()->service.deleteBatch(List.of(21L,21L)));assertThrows(IllegalArgumentException.class,()->service.deleteBatch(List.of()));
        assertThrows(IllegalStateException.class,()->tenantLifecycle(record->{throw new IllegalStateException("audit failed");}).deleteBatch(List.of(21L)));assertNull(jdbc.queryForObject("SELECT deleted_at FROM tenant WHERE id=21",java.sql.Timestamp.class));service.deleteBatch(List.of(21L));assertNotNull(jdbc.queryForObject("SELECT deleted_at FROM tenant WHERE id=21",java.sql.Timestamp.class));
    }
    @Test void tenantLifecycleBatchAuditFailureRollsBackEarlierWrites(){
        enableTenantLifecycle();var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());rules.add(new PolicyModel.Policy("allow-second-delete",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),"platform:tenant:delete","tenant-lifecycle",PolicyModel.Effect.ALLOW,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tenantId")),new PolicyModel.Text("22")),Set.of()));policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
        var mutations=new java.util.concurrent.atomic.AtomicInteger();assertThrows(IllegalStateException.class,()->tenantLifecycle(record->{if(mutations.incrementAndGet()==2)throw new IllegalStateException("second audit failed");}).deleteBatch(List.of(22L,21L)));assertEquals(2,mutations.get());assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM tenant WHERE deleted_at IS NOT NULL",Integer.class));
        tenantLifecycle(record->{}).deleteBatch(List.of(22L,21L));assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM tenant WHERE deleted_at IS NOT NULL",Integer.class));
    }
    @Test void tenantLifecycleDurableMutationAuditRemainsPlatformOwnedAndAtomic(){
        enableTenantLifecycle();var mapper=new tools.jackson.databind.ObjectMapper();tenantLifecycle(record->transactionalAudit.logTenantLifecycleMutation(record.action(),mapper.writeValueAsString(record))).execute(21L,"freeze");
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE event_type='PBAC_MUTATION' AND module='tenant-lifecycle' AND tenant_id IS NULL AND scope_type='PLATFORM' AND scope_id IS NULL AND target_user_id IS NULL AND actor_user_id=7",Integer.class));assertEquals(21L,mapper.readTree(jdbc.queryForObject("SELECT event_detail FROM authorization_audit_log WHERE module='tenant-lifecycle'",String.class)).get("targetTenantId").asLong());
        assertThrows(IllegalStateException.class,()->tenantLifecycle(record->{transactionalAudit.logTenantLifecycleMutation(record.action(),mapper.writeValueAsString(record));throw new IllegalStateException("after mutation audit");}).execute(21L,"unfreeze"));assertEquals("FROZEN",jdbc.queryForObject("SELECT lifecycle_status FROM tenant WHERE id=21",String.class));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE module='tenant-lifecycle'",Integer.class));
        assertThrows(org.springframework.transaction.IllegalTransactionStateException.class,()->transactionalAudit.logTenantLifecycleMutation("platform:tenant:freeze","{}"));
    }
    @Test void tenantLifecycleFreshMigration()throws Exception{tenantLifecycleMigration(false);}
    @Test void tenantLifecycleUpgradeMigration()throws Exception{tenantLifecycleMigration(true);}
    private void tenantLifecycleMigration(boolean existing)throws Exception{
        menuCarrierMigration(false);
        jdbc.execute("CREATE TABLE ui_action(id BIGINT PRIMARY KEY,tenant_id BIGINT,permission VARCHAR(128),required_permission_id BIGINT,updated_at DATETIME)");jdbc.execute("CREATE TABLE ui_action_permission_requirement(tenant_id BIGINT,ui_action_id BIGINT,permission_id BIGINT,updated_at DATETIME)");
        if(existing){jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(NULL,'PLATFORM','/sys/tenants/{id}/freeze','POST',1),(21,'TENANT','/sys/tenants/{id}/freeze','POST',1)");jdbc.update("INSERT INTO api_endpoint_permission_requirement(api_endpoint_id,requirement_group,permission_id) SELECT id,0,1 FROM api_endpoint WHERE uri='/sys/tenants/{id}/freeze'");jdbc.update("INSERT INTO permission(permission_code,enabled,tenant_id) VALUES('system:tenant:freeze',TRUE,NULL)");long old=jdbc.queryForObject("SELECT id FROM permission WHERE permission_code='system:tenant:freeze'",Long.class);jdbc.update("INSERT INTO ui_action VALUES(900,NULL,'system:tenant:freeze',?,NOW())",old);jdbc.update("INSERT INTO ui_action_permission_requirement VALUES(NULL,900,?,NOW())",old);}
        int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);
        for(int attempt=0;attempt<2;attempt++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/351-pbac-tenant-lifecycle.yaml");migration.afterPropertiesSet();}
        assertEquals(5,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id JOIN permission p ON p.id=r.permission_id WHERE e.tenant_id IS NULL AND p.permission_code IN('platform:tenant:freeze','platform:tenant:unfreeze','platform:tenant:decommission','platform:tenant:delete')",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id IS NOT NULL AND uri='/sys/tenants/{id}/freeze'",Integer.class));assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
        if(existing)assertEquals("platform:tenant:freeze",jdbc.queryForObject("SELECT p.permission_code FROM ui_action_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE r.ui_action_id=900",String.class));
    }
    @Test void tenantProfileFreshMigration()throws Exception{tenantProfileMigration(false);}
    @Test void tenantProfileUpgradeMigration()throws Exception{tenantProfileMigration(true);}
    private void tenantProfileMigration(boolean existing)throws Exception{
        menuCarrierMigration(false);
        jdbc.execute("CREATE TABLE ui_action(id BIGINT PRIMARY KEY,tenant_id BIGINT,permission VARCHAR(128),required_permission_id BIGINT,updated_at DATETIME)");jdbc.execute("CREATE TABLE ui_action_permission_requirement(tenant_id BIGINT,ui_action_id BIGINT,permission_id BIGINT,updated_at DATETIME)");
        if(existing){jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(NULL,'PLATFORM','/sys/tenants/{id}','PUT',1),(21,'TENANT','/sys/tenants/{id}','PUT',1)");jdbc.update("INSERT INTO api_endpoint_permission_requirement(api_endpoint_id,requirement_group,permission_id) SELECT id,0,1 FROM api_endpoint WHERE uri='/sys/tenants/{id}'");jdbc.update("INSERT INTO permission(permission_code,enabled,tenant_id) VALUES('system:tenant:edit',TRUE,NULL)");long old=jdbc.queryForObject("SELECT id FROM permission WHERE permission_code='system:tenant:edit'",Long.class);jdbc.update("INSERT INTO ui_action VALUES(900,NULL,'system:tenant:edit',?,NOW())",old);jdbc.update("INSERT INTO ui_action_permission_requirement VALUES(NULL,900,?,NOW())",old);}
        int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);
        for(int attempt=0;attempt<2;attempt++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/352-pbac-tenant-profile.yaml");migration.afterPropertiesSet();}
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id JOIN permission p ON p.id=r.permission_id WHERE e.tenant_id IS NULL AND p.permission_code='platform:tenant:profile:update'",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id IS NOT NULL AND uri='/sys/tenants/{id}'",Integer.class));assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
        assertEquals(0L,jdbc.queryForObject("SELECT profile_revision FROM tenant WHERE id=21",Long.class));
        if(existing)assertEquals("platform:tenant:profile:update",jdbc.queryForObject("SELECT p.permission_code FROM ui_action_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE r.ui_action_id=900",String.class));
    }
    @Test void tenantProfileConcurrentEditCannotOverwriteCommittedRevision()throws Exception{
        enableTenantProfile();var inside=new CountDownLatch(1);var release=new CountDownLatch(1);var attempting=new CountDownLatch(1);
        try(var threads=Executors.newFixedThreadPool(2)){
            var first=threads.submit(()->{login();verifiedTotpAt(clock.instant());try{tenantProfile(record->{inside.countDown();await(release);}).update(21L,profileDelta(Map.of("name","First")));}finally{SecurityContextHolder.clearContext();com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();TenantContext.clear();}});
            try{await(inside);var second=threads.submit(()->{login();verifiedTotpAt(clock.instant());try{attempting.countDown();tenantProfile(record->{}).update(21L,profileDelta(Map.of("name","Second")));}finally{SecurityContextHolder.clearContext();com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();TenantContext.clear();}});await(attempting);assertThrows(TimeoutException.class,()->second.get(200,TimeUnit.MILLISECONDS));release.countDown();first.get(10,TimeUnit.SECONDS);var rejected=assertThrows(java.util.concurrent.ExecutionException.class,()->second.get(10,TimeUnit.SECONDS));assertInstanceOf(IllegalArgumentException.class,rejected.getCause());}finally{release.countDown();}
        }
        assertEquals("First",jdbc.queryForObject("SELECT name FROM tenant WHERE id=21",String.class));assertEquals(1L,jdbc.queryForObject("SELECT profile_revision FROM tenant WHERE id=21",Long.class));
    }
    @Test void tenantProfileStaleRevisionCannotOverwriteCommittedUpdate(){
        enableTenantProfile();var service=tenantProfile(record->{});service.update(21L,profileDelta(Map.of("name","Current")));assertEquals(1L,jdbc.queryForObject("SELECT profile_revision FROM tenant WHERE id=21",Long.class));assertThrows(IllegalArgumentException.class,()->service.update(21L,profileDelta(Map.of("name","Stale"))));assertEquals("Current",jdbc.queryForObject("SELECT name FROM tenant WHERE id=21",String.class));service.update(21L,new com.tiny.platform.tenantmanagement.application.TenantProfileCommands.Update("1",Map.of("name","Fresh")));assertEquals(2L,jdbc.queryForObject("SELECT profile_revision FROM tenant WHERE id=21",Long.class));
    }
    @Test void tenantProfileDurableAuditIsPlatformOwnedAndAtomic(){
        enableTenantProfile();var mapper=new tools.jackson.databind.ObjectMapper();tenantProfile(record->transactionalAudit.logTenantProfileMutation("platform:tenant:profile:update",mapper.writeValueAsString(record))).update(21L,profileDelta(Map.of("name","Updated")));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE module='tenant-profile' AND tenant_id IS NULL AND scope_type='PLATFORM' AND actor_user_id=7",Integer.class));assertThrows(IllegalStateException.class,()->tenantProfile(record->{transactionalAudit.logTenantProfileMutation("platform:tenant:profile:update",mapper.writeValueAsString(record));throw new IllegalStateException("after audit");}).update(21L,new com.tiny.platform.tenantmanagement.application.TenantProfileCommands.Update("1",Map.of("name","Rolled back"))));assertEquals("Updated",jdbc.queryForObject("SELECT name FROM tenant WHERE id=21",String.class));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE module='tenant-profile'",Integer.class));assertThrows(org.springframework.transaction.IllegalTransactionStateException.class,()->transactionalAudit.logTenantProfileMutation("platform:tenant:profile:update","{}"));
    }
    @Test void tenantProfilePreservesCommittedFreezeAndRejectsCommittedDecommission(){
        enableTenantProfile();var service=tenantProfile(record->{});writer.update("UPDATE tenant SET lifecycle_status='FROZEN' WHERE id=21");service.update(21L,profileDelta(Map.of("name","Edited frozen tenant")));assertEquals("FROZEN",jdbc.queryForObject("SELECT lifecycle_status FROM tenant WHERE id=21",String.class));writer.update("UPDATE tenant SET lifecycle_status='DECOMMISSIONED',enabled=FALSE WHERE id=21");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.update(21L,profileDelta(Map.of("enabled",true))));assertFalse(jdbc.queryForObject("SELECT enabled FROM tenant WHERE id=21",Boolean.class));
    }
    private void enableTenantProfile(){enableTenantProfile(false);}
    private void enableTenantProfile(boolean shared){
        if(!shared)enableTenantDirectory(false);verifiedTotpAt(clock.instant());
        try{ensureOwnedDurableSourceSchema();}catch(Exception failure){throw new IllegalStateException(failure);}
        if(!shared)jdbc.update("INSERT INTO tenant_user(id,tenant_id,user_id,status) VALUES(70007,21,7,'ACTIVE')");
        nativeQueryProfiles();
        ensureOwnedRetainedStorageSchema();
        if(!shared){
            jdbc.update("INSERT INTO user_scope_avatar(user_id,scope_type,tenant_id,revision,present,content_type,content_sha256,content_bytes,size_bytes) VALUES(7,'TENANT',21,1,1,'image/png',LOWER(SHA2(REPEAT('a',100),256)),REPEAT('a',100),100)");
            for(int index=1;index<=2;index++){
                String id="00000000-0000-0000-0000-00000000000"+index;long tenant=index==1?21:22;int bytes=index==1?200:99999;
                jdbc.update("INSERT INTO pbac_export_job(id,command_id,subject_id,scope_type,scope_id,storage_reservation_bytes,request_document,request_hash,execution_document,input_hash,status,expires_at) VALUES(?,?,7,'TENANT',?,?,'{}',REPEAT('a',64),'{}',REPEAT('b',64),'FAILED','2099-01-01')",id,id,tenant,bytes);
                jdbc.update("INSERT INTO pbac_export_artifact(id,job_id,lease_token,state,expected_sha256,expected_size,chunk_count,stored_bytes,expires_at) VALUES(?,?,1,'STAGING',REPEAT('c',64),?,1,?,'2099-01-01')",id,id,bytes,bytes);
                jdbc.update("INSERT INTO pbac_export_artifact_chunk(artifact_id,sequence_no,sha256,payload) VALUES(?,0,LOWER(SHA2(REPEAT('e',?),256)),REPEAT('e',?))",id,bytes,bytes);
            }
        }
        jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(261,'platform:tenant:profile:update',TRUE,0)");if(shared)jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(1,261,NULL)");else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(1,261,0)");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());rules.add(new PolicyModel.Policy("tenant-profile",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),"platform:tenant:profile:update","tenant-profile",PolicyModel.Effect.ALLOW,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tenantId")),new PolicyModel.Text("21")),Set.of()));policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private void ensureOwnedRetainedStorageSchema(){
        // Focused fixtures use actual native table definitions; fullmaster SpringLiquibase startup is independently required.
        for(var table:Map.of("user_scope_avatar","416-pbac-scoped-avatar.yaml","pbac_export_job","407-pbac-native-export.yaml","pbac_export_artifact","407-pbac-native-export.yaml","pbac_export_artifact_chunk","407-pbac-native-export.yaml").entrySet().stream().sorted(java.util.Comparator.comparingInt(entry->List.of("user_scope_avatar","pbac_export_job","pbac_export_artifact","pbac_export_artifact_chunk").indexOf(entry.getKey()))).toList()){
            if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name=?",Integer.class,table.getKey())!=0)continue;
            try{
                String yaml=java.nio.file.Files.readString(java.nio.file.Path.of("src/main/resources/db/changelog/"+table.getValue()));
                var ddl=java.util.regex.Pattern.compile("CREATE TABLE "+table.getKey()+" \\([\\s\\S]*?\\)"+(table.getKey().startsWith("pbac_export_")?" ENGINE=InnoDB":"")+";").matcher(yaml);
                if(!ddl.find())throw new IllegalStateException("Native retained storage table definition missing: "+table.getKey());jdbc.execute(ddl.group());
            }catch(java.io.IOException failure){throw new IllegalStateException(failure);}
        }
    }
    private com.tiny.platform.tenantmanagement.infrastructure.spring.pbac.JdbcTenantProfileCommands tenantProfile(java.util.function.Consumer<com.tiny.platform.tenantmanagement.infrastructure.spring.pbac.JdbcTenantProfileCommands.Mutation> mutation){return new com.tiny.platform.tenantmanagement.infrastructure.spring.pbac.JdbcTenantProfileCommands(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),decisions::add,mutation,new com.tiny.platform.tenantmanagement.infrastructure.spring.service.TenantRetainedStorageUsage(java.util.List.of(new com.tiny.platform.infrastructure.auth.user.pbac.NativeAvatarStorageUsageContributor(source),new com.tiny.platform.infrastructure.export.pbac.NativeExportStorageUsageContributor(source,8))));}
    private com.tiny.platform.tenantmanagement.application.TenantProfileCommands.Update profileDelta(Map<String,Object> fields){return new com.tiny.platform.tenantmanagement.application.TenantProfileCommands.Update("0",fields);}
    @Test void tenantProfileExplicitDeltaPreservesAbsentAndClearsNullableFields(){
        enableTenantProfile();jdbc.update("UPDATE tenant SET domain='example.test',plan_code='basic' WHERE id=21");var records=new ArrayList<com.tiny.platform.tenantmanagement.infrastructure.spring.pbac.JdbcTenantProfileCommands.Mutation>();var fields=new java.util.HashMap<String,Object>();fields.put("name","Renamed");fields.put("domain",null);fields.put("maxUsers",1);fields.put("maxStorageGb",1);tenantProfile(records::add).update(21L,profileDelta(fields));assertEquals("Renamed",jdbc.queryForObject("SELECT name FROM tenant WHERE id=21",String.class));assertNull(jdbc.queryForObject("SELECT domain FROM tenant WHERE id=21",String.class));assertEquals("basic",jdbc.queryForObject("SELECT plan_code FROM tenant WHERE id=21",String.class));assertEquals("example.test",records.getFirst().before().get("domain"));assertNull(records.getFirst().after().get("domain"));
    }
    @Test void tenantProfileRejectsTargetRevocationAndTerminalState(){
        enableTenantProfile();var service=tenantProfile(record->{});var delta=profileDelta(Map.of("name","Changed"));assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.update(22L,delta));jdbc.update("UPDATE tenant SET lifecycle_status='DECOMMISSIONED' WHERE id=21");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.update(21L,delta));jdbc.update("UPDATE tenant SET lifecycle_status='ACTIVE' WHERE id=21");jdbc.update("DELETE FROM role_permission WHERE permission_id=261");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.update(21L,delta));assertEquals("Tenant 21",jdbc.queryForObject("SELECT name FROM tenant WHERE id=21",String.class));
    }
    @Test void tenantProfileRejectsUnknownFieldsCoercionAndQuotaUnderCurrentUsage(){
        enableTenantProfile();var service=tenantProfile(record->{});for(var fields:List.<Map<String,Object>>of(Map.of("roleIds",List.of(1)),Map.of("lifecycleStatus","ACTIVE"),Map.of("enabled","true"),Map.of("maxUsers",1.0),Map.of("maxUsers",0),Map.of("maxStorageGb",0),Map.of("name","")))assertThrows(IllegalArgumentException.class,()->service.update(21L,profileDelta(fields)));assertEquals("Tenant 21",jdbc.queryForObject("SELECT name FROM tenant WHERE id=21",String.class));
    }
    @Test void tenantProfileAuditAndExpiryRollbackEntireDelta(){
        enableTenantProfile();var delta=profileDelta(Map.of("name","Changed","enabled",false));assertThrows(IllegalStateException.class,()->tenantProfile(record->{throw new IllegalStateException("audit unavailable");}).update(21L,delta));assertThrows(RuntimeException.class,()->tenantProfile(record->clock.advance()).update(21L,delta));assertEquals("Tenant 21",jdbc.queryForObject("SELECT name FROM tenant WHERE id=21",String.class));assertTrue(jdbc.queryForObject("SELECT enabled FROM tenant WHERE id=21",Boolean.class));
    }
    @Test void tenantProfileRequiresExactScopeRecentAuthenticationAndOwnTransaction(){
        enableTenantProfile();var service=tenantProfile(record->{});var delta=profileDelta(Map.of("name","Changed"));assertThrows(IllegalStateException.class,()->transactions.execute(tx->{service.update(21L,delta);return null;}));TenantContext.setActiveTenantId(21L);assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.update(21L,delta));TenantContext.setActiveTenantId(null);verifiedTotpAt(clock.instant().minusSeconds(301));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.update(21L,delta));
    }
    @Test void tenantProfilePolicyConstrainsProposedFieldChanges(){
        enableTenantProfile();var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());rules.add(new PolicyModel.Policy("deny-enabled-change",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),"platform:tenant:profile:update","tenant-profile",PolicyModel.Effect.DENY,new PolicyModel.Equal(((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(("changed")+Character.toUpperCase(("enabled").charAt(0))+("enabled").substring(1))))),new PolicyModel.Flag(true)),Set.of()));policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");var service=tenantProfile(record->{});assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.update(21L,profileDelta(Map.of("enabled",false,"name","Denied"))));service.update(21L,profileDelta(Map.of("enabled",true,"name","Allowed")));assertEquals("Allowed",jdbc.queryForObject("SELECT name FROM tenant WHERE id=21",String.class));assertTrue(jdbc.queryForObject("SELECT enabled FROM tenant WHERE id=21",Boolean.class));
    }
    private void enableTenantLifecycle(){enableTenantLifecycle(false);}
    private void enableTenantLifecycle(boolean shared){
        if(!shared)enableTenantDirectory(false);verifiedTotpAt(clock.instant());var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());int id=257;
        for(String verb:List.of("freeze","unfreeze","decommission","delete")){
            String action=((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((verb))){case "decommission" -> Set.of("platform-tenant.lifecycle.decommission"); case "delete" -> Set.of("platform-tenant.lifecycle.delete"); case "freeze" -> Set.of("platform-tenant.lifecycle.freeze"); case "unfreeze" -> Set.of("platform-tenant.lifecycle.unfreeze"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());
            jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(?,?,TRUE,0)",id,action);if(shared)jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(1,?,NULL)",id++);else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(1,?,0)",id++);
            rules.add(new PolicyModel.Policy("tenant-life-"+verb,new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),action,"tenant-lifecycle",PolicyModel.Effect.ALLOW,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tenantId")),new PolicyModel.Text("21")),Set.of()));
        }
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.tenantmanagement.infrastructure.spring.pbac.JdbcTenantLifecycleCommands tenantLifecycle(java.util.function.Consumer<com.tiny.platform.tenantmanagement.infrastructure.spring.pbac.JdbcTenantLifecycleCommands.Mutation> mutations){return new com.tiny.platform.tenantmanagement.infrastructure.spring.pbac.JdbcTenantLifecycleCommands(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),decisions::add,mutations);}
    @Test void tenantLifecycleTransitionsAndTerminalStateAreAuthoritative(){
        enableTenantLifecycle();var changed=new ArrayList<com.tiny.platform.tenantmanagement.infrastructure.spring.pbac.JdbcTenantLifecycleCommands.Mutation>();var service=tenantLifecycle(changed::add);
        service.execute(21L,"freeze");assertEquals("FROZEN",jdbc.queryForObject("SELECT lifecycle_status FROM tenant WHERE id=21",String.class));service.execute(21L,"unfreeze");assertEquals("ACTIVE",jdbc.queryForObject("SELECT lifecycle_status FROM tenant WHERE id=21",String.class));service.execute(21L,"decommission");assertFalse(jdbc.queryForObject("SELECT enabled FROM tenant WHERE id=21",Boolean.class));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(21L,"unfreeze"));service.execute(21L,"delete");assertNotNull(jdbc.queryForObject("SELECT deleted_at FROM tenant WHERE id=21",java.sql.Timestamp.class));assertEquals(4,changed.size());
    }
    @Test void tenantLifecycleTargetAndCommittedRevocationCannotBeBypassed(){
        enableTenantLifecycle();var service=tenantLifecycle(record->{});assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.execute(22L,"freeze"));jdbc.update("DELETE FROM role_permission WHERE permission_id=257");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(21L,"freeze"));assertEquals("ACTIVE",jdbc.queryForObject("SELECT lifecycle_status FROM tenant WHERE id=21",String.class));
    }
    @Test void tenantLifecycleAuditAndDeadlineFailureRollbackMutation(){
        enableTenantLifecycle();assertThrows(IllegalStateException.class,()->tenantLifecycle(record->{throw new IllegalStateException("audit unavailable");}).execute(21L,"freeze"));assertEquals("ACTIVE",jdbc.queryForObject("SELECT lifecycle_status FROM tenant WHERE id=21",String.class));assertThrows(RuntimeException.class,()->tenantLifecycle(record->clock.advance()).execute(21L,"freeze"));assertEquals("ACTIVE",jdbc.queryForObject("SELECT lifecycle_status FROM tenant WHERE id=21",String.class));
    }
    @Test void tenantLifecycleRequiresExactScopeRecentEvidenceAndOwnTransaction(){
        enableTenantLifecycle();var service=tenantLifecycle(record->{});assertThrows(IllegalStateException.class,()->transactions.execute(tx->{service.execute(21L,"freeze");return null;}));TenantContext.setActiveTenantId(21L);assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(21L,"freeze"));TenantContext.setActiveTenantId(null);verifiedTotpAt(clock.instant().minusSeconds(301));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(21L,"freeze"));
    }
    private void enableTenantSummary(boolean shared){
        if(!shared){enableTenantDirectory(false);for(String table:List.of("menu","ui_action","api_endpoint")){jdbc.execute("CREATE TABLE "+table+"(id BIGINT PRIMARY KEY,tenant_id BIGINT,resource_level VARCHAR(16),required_permission_id BIGINT)");jdbc.execute("CREATE TABLE "+table+"_permission_requirement(tenant_id BIGINT,"+table+"_id BIGINT,permission_id BIGINT)");jdbc.update("INSERT INTO "+table+" VALUES(80001,21,'TENANT',NULL),(80002,22,'TENANT',NULL)");}}
        jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(256,'platform:tenant:authorization:summary',TRUE,0)");if(shared)jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(1,256,NULL)");else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(1,256,0)");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());rules.add(new PolicyModel.Policy("tenant-summary",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),"platform:tenant:authorization:summary","tenant-authorization-summary",PolicyModel.Effect.ALLOW,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tenantId")),new PolicyModel.Text("21")),Set.of()));policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.tenantmanagement.infrastructure.spring.pbac.JdbcTenantAuthorizationSummary tenantSummary(java.util.function.Consumer<PbacExecutionService.AuditRecord> audit){return new com.tiny.platform.tenantmanagement.infrastructure.spring.pbac.JdbcTenantAuthorizationSummary(source,manager,policies,registry,clock,ZoneOffset.UTC,audit);}
    @Test void tenantSummaryUsesCompleteRequirementsAndDoesNotMergeCarrierIds(){
        enableTenantSummary(false);jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(90001,'fixture:tenant:read',TRUE,21),(90002,'fixture:foreign:read',TRUE,22)");
        jdbc.update("INSERT INTO role(id,tenant_id,role_level,code,name,enabled,builtin,risk_level,approval_mode,created_at) VALUES(91001,21,'TENANT','SUMMARY','Summary',TRUE,FALSE,'NORMAL','NONE','2000-01-01'),(91002,22,'TENANT','FOREIGN','Foreign',TRUE,FALSE,'NORMAL','NONE','2000-01-01')");jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(91001,90001,21),(91001,90002,21),(91002,90001,21)");
        jdbc.update("INSERT INTO menu_permission_requirement VALUES(21,80001,90001),(21,80001,90001)");jdbc.update("INSERT INTO ui_action_permission_requirement VALUES(21,80001,90002)");
        var result=tenantSummary(decisions::add).read(21L);assertEquals(3,result.totalCarriers());assertEquals(1,result.boundCarriers());assertEquals(1,result.totalPermissions());assertEquals(1,result.assignedPermissions());assertEquals(1,result.totalRoles());assertEquals(1,result.enabledRoles());assertEquals(1,result.menuCarriers());assertEquals(1,result.uiActionCarriers());assertEquals(1,result.apiEndpointCarriers());
    }
    @Test void tenantSummaryRejectsDifferentTargetLifecycleAndRevokedSource(){
        enableTenantSummary(false);var service=tenantSummary(decisions::add);assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.read(22L));jdbc.update("UPDATE tenant SET lifecycle_status='FROZEN' WHERE id=21");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.read(21L));jdbc.update("UPDATE tenant SET lifecycle_status='ACTIVE' WHERE id=21");jdbc.update("DELETE FROM role_permission WHERE permission_id=256");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.read(21L));
    }
    @Test void tenantSummaryRejectsOuterTransactionAuditFailureExpiryAndAmbiguousScope(){
        enableTenantSummary(false);var service=tenantSummary(decisions::add);assertThrows(IllegalStateException.class,()->transactions.execute(tx->service.read(21L)));assertThrows(IllegalStateException.class,()->tenantSummary(record->{throw new IllegalStateException("audit unavailable");}).read(21L));TenantContext.setActiveScopeId(21L);assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.read(21L));TenantContext.setActiveScopeId(null);assertEquals("AUTHORIZATION_SNAPSHOT_STALE",assertThrows(PbacExecutionService.AuthorizationRejected.class,()->tenantSummary(record->clock.advance()).read(21L)).getMessage());
    }
    @Test void tenantSummaryFreshMigration()throws Exception{tenantSummaryMigration(false);}
    @Test void tenantSummaryUpgradeMigration()throws Exception{tenantSummaryMigration(true);}
    private void tenantSummaryMigration(boolean existing)throws Exception{
        menuCarrierMigration(false);if(existing){jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(NULL,'PLATFORM','/sys/tenants/{id}/permission-summary','GET',1),(21,'TENANT','/sys/tenants/{id}/permission-summary','GET',1)");jdbc.update("INSERT INTO api_endpoint_permission_requirement(api_endpoint_id,requirement_group,permission_id) SELECT id,0,1 FROM api_endpoint WHERE uri='/sys/tenants/{id}/permission-summary'");}int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);
        for(int attempt=0;attempt<2;attempt++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/350-pbac-tenant-authorization-summary.yaml");migration.afterPropertiesSet();}assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id JOIN permission p ON p.id=r.permission_id WHERE e.tenant_id IS NULL AND e.method='GET' AND e.uri='/sys/tenants/{id}/permission-summary' AND p.permission_code='platform:tenant:authorization:summary'",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id IS NOT NULL AND method='GET' AND uri='/sys/tenants/{id}/permission-summary'",Integer.class));assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }

    private void enableTenantDirectory(boolean shared){
        if(!shared){jdbc.execute("CREATE TABLE tenant(id BIGINT PRIMARY KEY,enabled BOOLEAN,lifecycle_status VARCHAR(16),expires_at DATETIME)");jdbc.update("INSERT INTO tenant VALUES(21,TRUE,'ACTIVE',NULL),(22,TRUE,'ACTIVE',NULL)");}
        var columns=new java.util.LinkedHashMap<String,String>();for(String key:List.of("code","name","domain","plan_code","contact_name","contact_email","contact_phone","remark"))columns.put(key,"VARCHAR(255)");for(String key:List.of("created_at","updated_at","deleted_at"))columns.put(key,"DATETIME");columns.put("profile_revision","BIGINT NOT NULL DEFAULT 0");columns.put("max_users","INT");columns.put("max_storage_gb","INT");
        columns.forEach((name,type)->{if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='tenant' AND column_name=?",Integer.class,name)==0)jdbc.execute("ALTER TABLE tenant ADD COLUMN "+name+" "+type);});jdbc.update("UPDATE tenant SET code=CONCAT('tenant-',id),name=CONCAT('Tenant ',id),created_at='2000-01-01',updated_at='2000-01-01'");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());var actions=List.of("platform:tenant:list","platform:tenant:view");
        for(int index=0;index<2;index++){jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(?,?,TRUE,0)",254+index,actions.get(index));if(shared)jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(1,?,NULL)",254+index);else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(1,?,0)",254+index);rules.add(new PolicyModel.Policy("tenant-directory-"+index,new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),actions.get(index),"platform-tenant",PolicyModel.Effect.ALLOW,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),new PolicyModel.Text("21")),Set.of()));}
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.tenantmanagement.infrastructure.spring.pbac.JdbcTenantDirectory tenantDirectory(java.util.function.Consumer<PbacExecutionService.AuditRecord> audit){return new com.tiny.platform.tenantmanagement.infrastructure.spring.pbac.JdbcTenantDirectory(source,manager,policies,registry,clock,ZoneOffset.UTC,new tools.jackson.databind.ObjectMapper(),audit);}
    private com.tiny.platform.tenantmanagement.application.TenantQueryUseCase.PageQuery tenantPage(){return new com.tiny.platform.tenantmanagement.application.TenantQueryUseCase.PageQuery(0,10,"id",true);}
    @Test void tenantDirectoryFiltersCountAndSeparatesDetail(){
        enableTenantDirectory(false);var service=tenantDirectory(decisions::add);var result=service.query(new com.tiny.platform.tenantmanagement.application.dto.TenantRequestDto(),tenantPage());assertEquals(1,result.totalElements());assertEquals(21L,result.content().getFirst().getId());assertTrue(service.findViewById(22L).isEmpty());assertTrue(service.findViewById(21L).isPresent());jdbc.update("DELETE FROM role_permission WHERE permission_id=255");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.findViewById(21L));assertEquals(1,service.query(new com.tiny.platform.tenantmanagement.application.dto.TenantRequestDto(),tenantPage()).totalElements());
    }
    @Test void tenantDirectoryKeepsBasicLifecycleGovernanceAndExplicitDeletedFilter(){
        enableTenantDirectory(false);var service=tenantDirectory(decisions::add);for(String state:List.of("FROZEN","DECOMMISSIONED")){jdbc.update("UPDATE tenant SET lifecycle_status=? WHERE id=21",state);assertEquals(state,service.findViewById(21L).orElseThrow().getLifecycleStatus());}
        jdbc.update("UPDATE tenant SET deleted_at='2000-01-01' WHERE id=21");var query=new com.tiny.platform.tenantmanagement.application.dto.TenantRequestDto();assertEquals(0,service.query(query,tenantPage()).totalElements());query.setIncludeDeleted(true);assertEquals(1,service.query(query,tenantPage()).totalElements());assertTrue(service.findViewById(21L).isEmpty());
    }
    @Test void tenantDirectoryBoundsQueriesAndRejectsWrongScopeAuditAndExpiry(){
        enableTenantDirectory(false);var service=tenantDirectory(decisions::add);var query=new com.tiny.platform.tenantmanagement.application.dto.TenantRequestDto();query.setCode("%_");assertEquals(0,service.query(query,tenantPage()).totalElements());assertThrows(IllegalArgumentException.class,()->new com.tiny.platform.tenantmanagement.application.TenantQueryUseCase.PageQuery(-1,10,"id",true));assertThrows(IllegalArgumentException.class,()->service.query(query,new com.tiny.platform.tenantmanagement.application.TenantQueryUseCase.PageQuery(0,10,"contactPhone",true)));assertThrows(IllegalStateException.class,()->transactions.execute(tx->service.findViewById(21L)));assertThrows(IllegalStateException.class,()->tenantDirectory(record->{throw new IllegalStateException("audit unavailable");}).findViewById(21L));TenantContext.setActiveTenantId(21L);assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.findViewById(21L));TenantContext.setActiveTenantId(null);assertThrows(PbacExecutionService.AuthorizationRejected.class,()->tenantDirectory(record->clock.advance()).findViewById(21L));
    }
    @Test void tenantDirectoryFreshCarrierMigration()throws Exception{tenantDirectoryCarrier(false);}
    @Test void tenantDirectoryUpgradeCarrierMigration()throws Exception{tenantDirectoryCarrier(true);}
    private void tenantDirectoryCarrier(boolean existing)throws Exception{
        menuCarrierMigration(false);if(existing){jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(NULL,'PLATFORM','/sys/tenants','GET',1),(21,'TENANT','/sys/tenants','GET',1)");jdbc.update("INSERT INTO api_endpoint_permission_requirement(api_endpoint_id,requirement_group,permission_id) SELECT id,0,1 FROM api_endpoint WHERE uri='/sys/tenants'");}int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);
        for(int attempt=0;attempt<2;attempt++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/349-pbac-tenant-directory.yaml");migration.afterPropertiesSet();}assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id JOIN permission p ON p.id=r.permission_id WHERE e.tenant_id IS NULL AND e.method='GET' AND e.uri IN ('/sys/tenants','/sys/tenants/{id}') AND p.permission_code IN ('platform:tenant:list','platform:tenant:view')",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id IS NOT NULL AND method='GET' AND uri IN ('/sys/tenants','/sys/tenants/{id}')",Integer.class));assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }

    @Test void platformTenantUserFreshCarrierMigration()throws Exception{platformTenantUserCarrier(false);}
    @Test void platformTenantUserUpgradeReplacesRequirementsWithoutGrants()throws Exception{platformTenantUserCarrier(true);}
    private void platformTenantUserCarrier(boolean existing)throws Exception{
        menuCarrierMigration(false);
        if(existing){jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(NULL,'PLATFORM','/platform/tenants/{tenantId}/users','GET',1),(21,'TENANT','/platform/tenants/{tenantId}/users','GET',1)");jdbc.update("INSERT INTO api_endpoint_permission_requirement(api_endpoint_id,requirement_group,permission_id) SELECT id,0,1 FROM api_endpoint WHERE uri='/platform/tenants/{tenantId}/users'");}
        int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);
        for(int attempt=0;attempt<2;attempt++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/348-pbac-platform-tenant-user-read.yaml");migration.afterPropertiesSet();}
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id JOIN permission p ON p.id=r.permission_id WHERE e.tenant_id IS NULL AND e.method='GET' AND e.uri LIKE '/platform/tenants/{tenantId}/users%' AND p.permission_code IN ('platform:tenant:user:list','platform:tenant:user:view')",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id IS NOT NULL AND uri LIKE '/platform/tenants/{tenantId}/users%'",Integer.class));assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }

    private void enablePlatformTenantUsers(){enablePlatformTenantUsers(false);}
    private void enablePlatformTenantUsers(boolean shared){
        var authentication=SecurityContextHolder.getContext().getAuthentication();if(!shared)enableRoleMembers(false);
        SecurityContextHolder.getContext().setAuthentication(authentication);TenantContext.clear();TenantContext.setActiveScopeType("PLATFORM");restoreOriginalFixtureCredential();
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        var actions=List.of("platform:tenant:user:list","platform:tenant:user:view");
        for(int index=0;index<2;index++){jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(?,?,TRUE,0)",252+index,actions.get(index));if(shared)jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(1,?,NULL)",252+index);else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(1,?,0)",252+index);rules.add(new PolicyModel.Policy("steward-user-"+index,new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),actions.get(index),"platform-tenant-user",PolicyModel.Effect.ALLOW,new PolicyModel.All(List.of(new PolicyModel.Equal(((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(("id"))))),new PolicyModel.Text("70010")),new PolicyModel.Equal(((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(("ownerTenantId"))))),new PolicyModel.Text("21")))),Set.of()));}
        if(!shared)for(int index=0;index<2;index++) {
            String directoryAction=index==0?"platform:tenant:list":"platform:tenant:view";
            jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(?,?,TRUE,0)",254+index,directoryAction);
            jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(1,?,0)",254+index);
            rules.add(new PolicyModel.Policy("steward-directory-"+index,new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),directoryAction,"platform-tenant",PolicyModel.Effect.ALLOW,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),new PolicyModel.Text("21")),Set.of()));
        }
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.infrastructure.auth.user.pbac.JdbcPlatformTenantUserQueries platformTenantUsers(java.util.function.Consumer<PbacExecutionService.AuditRecord> audit){
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='tenant' AND column_name='deleted_at'",Integer.class)==0)jdbc.execute("ALTER TABLE tenant ADD COLUMN deleted_at DATETIME");
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='tenant_user' AND column_name='revision'",Integer.class)==0)jdbc.execute("ALTER TABLE tenant_user ADD COLUMN revision BIGINT NOT NULL DEFAULT 0");
        nativeQueryProfiles();return new com.tiny.platform.infrastructure.auth.user.pbac.JdbcPlatformTenantUserQueries(source,manager,policies,registry,clock,ZoneOffset.UTC,new tools.jackson.databind.ObjectMapper(),audit);}
    @Test void platformTenantUsersFilterBeforeCountAndSeparateDetailAuthority(){
        enablePlatformTenantUsers();var service=platformTenantUsers(decisions::add);var page=service.list(21L,userQuery(),org.springframework.data.domain.PageRequest.of(0,1));assertEquals(1,page.getTotalElements());assertEquals("70010",page.getContent().getFirst().id());assertTrue(service.get(21L,70007L).isEmpty());assertTrue(service.get(21L,70010L).isPresent());assertTrue(decisions.stream().anyMatch(record->record.invocation().resourceId().equals("21:70010")));
        jdbc.update("DELETE FROM role_permission WHERE permission_id=253");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.get(21L,70010L));assertEquals(1,service.list(21L,userQuery(),org.springframework.data.domain.PageRequest.of(0,10)).getTotalElements());
    }
    @Test void platformTenantUsersCannotExpandObjectPolicyAcrossSharedIdentity(){
        enablePlatformTenantUsers();jdbc.update("INSERT INTO tenant VALUES(22,TRUE,'ACTIVE',NULL)");jdbc.update("INSERT INTO tenant_user VALUES(80010,70010,22,'ACTIVE','2000-01-01',NULL)");
        var service=platformTenantUsers(decisions::add);assertTrue(service.get(21L,70010L).isPresent());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.get(22L,70010L));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.list(22L,userQuery(),org.springframework.data.domain.PageRequest.of(0,10)));
    }
    @Test void platformTenantUsersRejectFrozenMissingAndTenantScope(){
        enablePlatformTenantUsers();var service=platformTenantUsers(decisions::add);assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.get(22L,70010L));
        for(String state:List.of("FROZEN","DECOMMISSIONED","UNKNOWN")){jdbc.update("UPDATE tenant SET lifecycle_status=? WHERE id=21",state);assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.get(21L,70010L));}
        jdbc.update("UPDATE tenant SET lifecycle_status='ACTIVE' WHERE id=21");memberContext();assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.get(21L,70010L));
    }
    @Test void platformTenantUsersRecheckMembershipRevocationAuditAndExpiry(){
        enablePlatformTenantUsers();var service=platformTenantUsers(decisions::add);jdbc.update("UPDATE tenant_user SET status='DISABLED' WHERE user_id=70010");assertTrue(service.get(21L,70010L).isEmpty());jdbc.update("UPDATE tenant_user SET status='ACTIVE' WHERE user_id=70010");
        assertThrows(IllegalStateException.class,()->platformTenantUsers(record->{throw new IllegalStateException("audit unavailable");}).get(21L,70010L));assertThrows(IllegalStateException.class,()->transactions.execute(tx->service.get(21L,70010L)));
        jdbc.update("DELETE FROM role_permission WHERE permission_id=252");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.list(21L,userQuery(),org.springframework.data.domain.PageRequest.of(0,10)));
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->platformTenantUsers(record->{if(record.invocation().resourceId().contains(":"))clock.advance();}).get(21L,70010L));
    }

    @Test void platformTenantUsersRequireCurrentTenantDirectoryAlternativeAndMemberSource() {
        enablePlatformTenantUsers();var service=platformTenantUsers(decisions::add);
        jdbc.update("DELETE FROM role_permission WHERE permission_id=254");assertTrue(service.get(21L,70010L).isPresent());
        jdbc.update("DELETE FROM role_permission WHERE permission_id=255");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.get(21L,70010L));
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(1,254,0)");assertTrue(service.get(21L,70010L).isPresent());
        jdbc.update("UPDATE tenant SET enabled=FALSE WHERE id=21");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.get(21L,70010L));
        jdbc.update("UPDATE tenant SET enabled=TRUE,deleted_at='2000-01-01' WHERE id=21");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.get(21L,70010L));
        jdbc.update("UPDATE tenant SET deleted_at=NULL WHERE id=21");
        var active=transactions.execute(tx->policies.readActiveForExecution());var constraints=new ArrayList<>(active.platformConstraints());
        constraints.add(new PolicyModel.PlatformConstraint("deleted-target",((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("platform-tenant.list")).action()),"platform-tenant",new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),new PolicyModel.Text("21"))));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,active.policies(),constraints),"fixture-publisher");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.get(21L,70010L));
    }

    @Test void platformTenantUsersCountAndRowsUseCurrentProfileAfterEarlierReadView() {
        enablePlatformTenantUsers();var initial=platformTenantUsers(decisions::add);
        jdbc.update("UPDATE user_scope_profile SET display_name='Old profile' WHERE user_id=70010 AND tenant_id=21 AND scope_type='TENANT'");
        var changed=new java.util.concurrent.atomic.AtomicBoolean();
        var service=platformTenantUsers(record->{
            decisions.add(record);
            if(record.invocation().executionPoint().equals(("platform-tenant.list"))&&changed.compareAndSet(false,true)) {
                assertEquals("Old profile",jdbc.queryForObject("SELECT display_name FROM user_scope_profile WHERE user_id=70010 AND tenant_id=21 AND scope_type='TENANT'",String.class));
                try(var connection=source.getConnection();var statement=connection.prepareStatement("UPDATE user_scope_profile SET display_name='New profile' WHERE user_id=70010 AND tenant_id=21 AND scope_type='TENANT'")) {
                    assertTrue(connection.getAutoCommit());assertEquals(1,statement.executeUpdate());
                }catch(java.sql.SQLException failure){throw new IllegalStateException(failure);}
            }
        });
        var result=service.list(21L,new com.tiny.platform.infrastructure.auth.user.dto.ScopedUserQuery(null,"New profile"),org.springframework.data.domain.PageRequest.of(0,10));
        assertTrue(changed.get());assertEquals(1,result.getTotalElements());assertEquals("New profile",result.getContent().getFirst().displayName());
    }

    @Test void tenantUserListFreshMigrationCreatesOnlyTenantBindings()throws Exception{userListMigration(false);}
    @Test void tenantUserListUpgradeRetiresPlatformCarrierWithoutImplicitGrants()throws Exception{userListMigration(true);}
    private void userListMigration(boolean existing)throws Exception{
        menuCarrierMigration(false);
        if(existing){jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(NULL,'PLATFORM','/sys/users','GET',1),(21,'TENANT','/sys/users','GET',1)");jdbc.update("INSERT INTO api_endpoint_permission_requirement(api_endpoint_id,requirement_group,permission_id) SELECT id,0,1 FROM api_endpoint WHERE uri='/sys/users'");}
        int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);
        for(int attempt=0;attempt<2;attempt++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/347-pbac-tenant-user-list.yaml");migration.afterPropertiesSet();}
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id IS NULL AND method='GET' AND uri='/sys/users'",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id JOIN permission p ON p.id=r.permission_id AND p.tenant_id=e.tenant_id WHERE e.uri='/sys/users' AND e.method='GET' AND e.tenant_id=21 AND p.permission_code='access:user:list'",Integer.class));assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }
    private void enableUserList(boolean shared){
        if(!shared)enableRoleMembers(false);
        jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(251,'access:user:list',TRUE,21)");
        if(shared)jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(70001,251,21)");else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(70001,251,21)");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());rules.add(new PolicyModel.Policy("tenant-user-query",new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),"access:user:list","tenant-user",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantUserQueries userList(java.util.function.Consumer<PbacExecutionService.AuditRecord> audit){
        nativeQueryProfiles();return new com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantUserQueries(source,manager,policies,registry,clock,ZoneOffset.UTC,new tools.jackson.databind.ObjectMapper(),audit);}
    private com.tiny.platform.infrastructure.auth.user.dto.ScopedUserQuery userQuery(){return new com.tiny.platform.infrastructure.auth.user.dto.ScopedUserQuery(null,null);}
    @Test void tenantUserListFiltersBeforeCountAndPaginationWithoutSelfFallback(){
        enableUserList(false);var active=transactions.execute(tx->policies.readActiveForExecution());var rules=active.policies().stream().map(rule->rule.action().equals("access:user:list")?new PolicyModel.Policy(rule.id(),rule.scope(),rule.action(),rule.resourceType(),rule.effect(),new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),new PolicyModel.Text("70010")),Set.of()):rule).toList();policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
        var service=userList(decisions::add);var result=service.read(userQuery(),org.springframework.data.domain.PageRequest.of(0,1));assertEquals(1,result.getTotalElements());assertEquals("70010",result.getContent().getFirst().id());assertTrue(service.read(userQuery(),org.springframework.data.domain.PageRequest.of(1,1)).isEmpty());
    }
    @Test void tenantUserListRechecksSourcesScopeAndMembership(){
        enableUserList(false);var service=userList(decisions::add);assertEquals(4,service.read(userQuery(),org.springframework.data.domain.PageRequest.of(0,20)).getTotalElements());jdbc.update("UPDATE tenant_user SET status='DISABLED' WHERE user_id=70010");assertEquals(3,service.read(userQuery(),org.springframework.data.domain.PageRequest.of(0,20)).getTotalElements());
        TenantContext.setActiveScopeId(22L);assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.read(userQuery(),org.springframework.data.domain.PageRequest.of(0,20)));memberContext();jdbc.update("DELETE FROM role_permission WHERE permission_id=251");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.read(userQuery(),org.springframework.data.domain.PageRequest.of(0,20)));
    }
    @Test void tenantUserListRejectsOuterTransactionsAuditFailureAndExpiry(){
        enableUserList(false);var service=userList(decisions::add);assertThrows(IllegalStateException.class,()->transactions.execute(tx->service.read(userQuery(),org.springframework.data.domain.PageRequest.of(0,20))));
        assertThrows(IllegalStateException.class,()->userList(record->{throw new IllegalStateException("audit unavailable");}).read(userQuery(),org.springframework.data.domain.PageRequest.of(0,20)));
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->userList(record->clock.advance()).read(userQuery(),org.springframework.data.domain.PageRequest.of(0,20)));
    }
    @Test void tenantUserListBoundsSortingAndEscapesLiteralFilters(){
        enableUserList(false);var service=userList(decisions::add);assertThrows(IllegalArgumentException.class,()->service.read(userQuery(),org.springframework.data.domain.PageRequest.of(0,101)));assertThrows(IllegalArgumentException.class,()->service.read(userQuery(),org.springframework.data.domain.PageRequest.of(0,10,org.springframework.data.domain.Sort.by("password"))));var query=new com.tiny.platform.infrastructure.auth.user.dto.ScopedUserQuery("%_",null);assertEquals(0,service.read(query,org.springframework.data.domain.PageRequest.of(0,10)).getTotalElements());
    }
    @Test void tenantUserListReturnsSecurityDisplayWithoutCredentials(){
        enableUserList(false);jdbc.update("UPDATE `user` SET failed_login_count=100,last_failed_login_at=?,account_non_locked=FALSE WHERE id=70010",java.time.LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC));var query=new com.tiny.platform.infrastructure.auth.user.dto.ScopedUserQuery("member_70010",null);var row=userList(decisions::add).read(query,org.springframework.data.domain.PageRequest.of(0,10)).getContent().getFirst();assertFalse(row.effectiveActive());assertEquals("member_70010",row.userCode());assertEquals(7,java.util.Arrays.stream(row.getClass().getRecordComponents()).count());assertTrue(java.util.Arrays.stream(row.getClass().getRecordComponents()).noneMatch(field->Set.of("email","phone","accountNonLocked","failedLoginCount").contains(field.getName())));
    }

    @Test void tenantMembershipLifecycleHttpUsesStrictRevisionAndFinalAuthority()throws Exception{
        enableMembershipLifecycle();var service=membershipLifecycle(mock(RoleConstraintService.class),record->{});
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new com.tiny.platform.application.controller.user.TenantMembershipController(service,membershipQueries(decisions::add))).build();
        for(String body:List.of("{}","{\"expectedRevision\":0}","{\"expectedRevision\":\"00\"}","{\"expectedRevision\":\"0\",\"userId\":70010}"))mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/sys/tenant-memberships/70010/suspend").contentType("application/json").content(body)).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/sys/tenant-memberships/70010/suspend").contentType("application/json").content("{\"expectedRevision\":\"0\"}")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Cache-Control","no-store")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.revision").value("1"));
        for(String path:List.of("/sys/tenant-memberships/0","/sys/tenant-memberships/01","/sys/tenant-memberships/9223372036854775808","/sys/tenant-memberships/1/unknown"))assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("TenantMembership").resolve(new org.springframework.mock.web.MockHttpServletRequest("GET",path)).isEmpty());
        jdbc.update("DELETE FROM role_permission WHERE permission_id=287");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.change(70010,"resume","1"));
    }
    @Test void tenantMembershipLifecycleMigrationRejectsOrphansBeforeAnyDdl()throws Exception{
        enableRoleMembers(false);jdbc.update("DELETE FROM `user` WHERE id=70010");
        var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/361-tenant-membership-revision.yaml");
        assertThrows(liquibase.exception.LiquibaseException.class,migration::afterPropertiesSet);
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='tenant_user' AND column_name='revision'",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM tenant_user WHERE user_id=70010",Integer.class));
    }
    @Test void tenantMembershipLifecycleFreshCarrierMigration()throws Exception{membershipCarrierMigration(false);}
    @Test void tenantMembershipLifecycleUpgradeCarrierMigration()throws Exception{membershipCarrierMigration(true);}
    private void membershipCarrierMigration(boolean existing)throws Exception{
        menuCarrierMigration(false);if(existing)jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(NULL,'PLATFORM','/sys/tenant-memberships/{id}','GET',1),(21,'TENANT','/sys/tenant-memberships/{id}','GET',1)");
        int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);
        for(int i=0;i<2;i++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/362-pbac-tenant-membership.yaml");migration.afterPropertiesSet();}
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id IS NULL AND uri LIKE '/sys/tenant-memberships/%'",Integer.class));
        assertEquals(5,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id JOIN permission p ON p.id=r.permission_id AND p.tenant_id=e.tenant_id WHERE e.tenant_id=21 AND e.uri LIKE '/sys/tenant-memberships%' AND p.permission_code LIKE 'identity:membership:%'",Integer.class));
        assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }
    private com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantMembershipQueries membershipQueries(java.util.function.Consumer<PbacExecutionService.AuditRecord> audit){return new com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantMembershipQueries(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,manager,policies,registry,clock,ZoneOffset.UTC,audit);}
    @Test void tenantMembershipLifecycleListFiltersBeforeTotalsIncludingSuspended()throws Exception{
        enableMembershipLifecycle();membershipLifecycle(mock(RoleConstraintService.class),record->{}).change(70010,"suspend","0");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=active.policies().stream().map(rule->rule.action().equals("identity:membership:list")?new PolicyModel.Policy(rule.id(),rule.scope(),rule.action(),rule.resourceType(),rule.effect(),new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("userId"))),new PolicyModel.Text("70010")),Set.of()):rule).toList();policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
        var result=membershipQueries(decisions::add).list(0,1);assertEquals(1,result.total());assertEquals("SUSPENDED",result.items().getFirst().status());assertTrue(membershipQueries(decisions::add).list(1,1).items().isEmpty());
        assertThrows(IllegalStateException.class,()->transactions.execute(tx->membershipQueries(decisions::add).list(0,20)));
        assertThrows(IllegalStateException.class,()->membershipQueries(record->{throw new IllegalStateException("audit down");}).list(0,20));
        jdbc.update("DELETE FROM role_permission WHERE permission_id=289");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->membershipQueries(decisions::add).list(0,20));
    }
    @Test void roleSynchronizationCannotResurrectMembershipOrReuseManagedSnapshot() throws Exception {
        enableMembershipLifecycle();
        jdbc.execute("ALTER TABLE tenant_user ADD COLUMN last_activated_at DATETIME NULL, ADD COLUMN created_at DATETIME NULL");
        var memberFactory = new LocalContainerEntityManagerFactoryBean();
        memberFactory.setDataSource(source);
        memberFactory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        memberFactory.setManagedTypes(PersistenceManagedTypes.of(User.class.getName(), Role.class.getName(),
            RoleAssignment.class.getName(), com.tiny.platform.infrastructure.auth.user.domain.TenantUser.class.getName()));
        memberFactory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "none"));
        memberFactory.afterPropertiesSet();
        try {
            var emf = memberFactory.getObject();
            var entityManager = SharedEntityManagerCreator.createSharedEntityManager(emf);
            var repositories = new JpaRepositoryFactory(entityManager);
            var members = repositories.getRepository(TenantUserRepository.class);
            var constraints = mock(RoleConstraintService.class);
            var sync = new RoleAssignmentSyncService(members,
                repositories.getRepository(RoleAssignmentRepository.class),
                constraints,
                mock(AuthorizationAuditService.class),
                repositories.getRepository(UserRepository.class));
            var current = new org.springframework.transaction.support.TransactionTemplate(new JpaTransactionManager(emf));
            current.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
            int before = jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment", Integer.class);
            current.execute(tx -> {
                var cached = entityManager.find(com.tiny.platform.infrastructure.auth.user.domain.TenantUser.class, 70010L);
                assertEquals("ACTIVE", cached.getStatus());
                writer.update("UPDATE tenant_user SET status='LEFT',revision=7,left_at='2026-10-01' WHERE id=70010");
                assertEquals("ACTIVE", cached.getStatus());
                assertThrows(org.springframework.security.access.AccessDeniedException.class,
                    () -> sync.ensureTenantMembership(70010L, 21L, true));
                return null;
            });
            assertEquals("LEFT", jdbc.queryForObject("SELECT status FROM tenant_user WHERE id=70010", String.class));
            assertEquals(7L, jdbc.queryForObject("SELECT revision FROM tenant_user WHERE id=70010", Long.class));
            for (String status : List.of("SUSPENDED", "UNKNOWN", "active")) {
                writer.update("UPDATE tenant_user SET status=?,left_at=NULL WHERE id=70010", status);
                current.execute(tx -> {
                    assertThrows(org.springframework.security.access.AccessDeniedException.class,
                        () -> sync.ensureTenantMembership(70010L, 21L, false));
                    return null;
                });
                assertEquals(status, jdbc.queryForObject("SELECT status FROM tenant_user WHERE id=70010", String.class));
            }
            writer.update("UPDATE tenant_user SET status='ACTIVE',left_at=NULL,is_default=FALSE,last_activated_at='2026-10-01' WHERE id=70010");
            current.execute(tx -> {sync.ensureTenantMembership(70010L,21L,true);return null;});
            assertEquals(7L,jdbc.queryForObject("SELECT revision FROM tenant_user WHERE id=70010",Long.class));
            assertEquals(false,jdbc.queryForObject("SELECT is_default FROM tenant_user WHERE id=70010",Boolean.class));
            assertEquals(java.time.LocalDateTime.of(2026,10,1,0,0),jdbc.queryForObject("SELECT last_activated_at FROM tenant_user WHERE id=70010",java.time.LocalDateTime.class));
            jdbc.update("DELETE FROM tenant_user WHERE id=70012");
            current.execute(tx -> {
                return null;
            });
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM tenant_user WHERE user_id=70012", Integer.class));
            assertEquals(before, jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment", Integer.class));
            org.mockito.Mockito.verifyNoInteractions(constraints);
        } finally {
            memberFactory.destroy();
        }
    }

    private void enableMembershipLifecycle() throws Exception {enableMembershipLifecycle(false);}
    private void enableMembershipLifecycle(boolean shared) throws Exception {
        if(!shared)enableRoleMembers(false);
        jdbc.execute("ALTER TABLE tenant ADD COLUMN max_users BIGINT NULL");
        jdbc.update("UPDATE tenant SET max_users=100");
        jdbc.execute("ALTER TABLE tenant_user ADD COLUMN is_default BOOLEAN NOT NULL DEFAULT FALSE, ADD COLUMN updated_at DATETIME NULL");
        var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/361-tenant-membership-revision.yaml");migration.afterPropertiesSet();migration.afterPropertiesSet();
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());int permission=285;
        for(String verb:List.of("read","suspend","resume","remove","list")){
            String action=((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((verb))){case "resume" -> Set.of("tenant-membership.resume"); case "list" -> Set.of("tenant-membership.list"); case "remove" -> Set.of("tenant-membership.remove"); case "suspend" -> Set.of("tenant-membership.suspend"); case "read" -> Set.of("tenant-membership.read"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());
            jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(?,?,TRUE,21)",permission,action);
            if(shared){jdbc.update("UPDATE permission SET tenant_id=21 WHERE id=?",permission);jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(70001,?,21)",permission++);}else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(70001,?,21)",permission++);
            rules.add(new PolicyModel.Policy("membership-"+verb,new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),action,"tenant-membership",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        }
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantMembershipOperations membershipLifecycle(RoleConstraintService constraints,java.util.function.Consumer<com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantMembershipOperations.Mutation> mutations){
        return new com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantMembershipOperations(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),constraints,decisions::add,mutations);
    }
    @Test void membershipCapacitySerializesResumesWithoutLockingInactiveMembers()throws Exception{
        enableMembershipLifecycle();var setup=membershipLifecycle(mock(RoleConstraintService.class),record->{});
        setup.change(70010,"suspend","0");setup.change(70012,"suspend","0");
        jdbc.update("UPDATE tenant SET max_users=3 WHERE id=21");
        var held=new java.util.concurrent.CountDownLatch(1);var release=new java.util.concurrent.CountDownLatch(1);
        var first=membershipLifecycle(mock(RoleConstraintService.class),record->{held.countDown();await(release);});
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(3)){
            var one=pool.submit(()->{memberContext();try{return first.change(70010,"resume","1");}finally{TenantContext.clear();SecurityContextHolder.clearContext();}});
            assertTrue(held.await(5,java.util.concurrent.TimeUnit.SECONDS));
            // A raw fixture-only no-op checks the actual row lock, not business authorization.
            pool.submit(()->writer.update("UPDATE tenant_user SET revision=revision WHERE id=70012")).get(2,java.util.concurrent.TimeUnit.SECONDS);
            var two=pool.submit(()->{memberContext();try{return membershipLifecycle(mock(RoleConstraintService.class),record->{}).change(70012,"resume","1");}finally{TenantContext.clear();SecurityContextHolder.clearContext();}});
            assertThrows(java.util.concurrent.TimeoutException.class,()->two.get(200,java.util.concurrent.TimeUnit.MILLISECONDS));
            release.countDown();assertEquals("ACTIVE",one.get(5,java.util.concurrent.TimeUnit.SECONDS).status());
            var rejection=assertThrows(java.util.concurrent.ExecutionException.class,()->two.get(5,java.util.concurrent.TimeUnit.SECONDS));
            assertInstanceOf(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,rejection.getCause());
            assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM tenant_user WHERE tenant_id=21 AND status='ACTIVE'",Integer.class));
            assertEquals("SUSPENDED",jdbc.queryForObject("SELECT status FROM tenant_user WHERE id=70012",String.class));
        }finally{release.countDown();}
    }
    @Test void historicalMembershipVolumeDoesNotRejectCurrentCapacityOrFilteredPage()throws Exception{
        enableMembershipLifecycle();var service=membershipLifecycle(mock(RoleConstraintService.class),record->{});
        service.change(70010,"suspend","0");
        var batch=new ArrayList<Object[]>();for(long id=200000;id<210005;id++)batch.add(new Object[]{id,"historical_"+id});
        jdbc.batchUpdate("INSERT INTO `user`(id,username,enabled,account_non_expired,account_non_locked,credentials_non_expired) VALUES(?,?,TRUE,TRUE,TRUE,TRUE)",batch);
        jdbc.update("INSERT INTO tenant_user(id,user_id,tenant_id,status,joined_at,left_at) SELECT id,id,21,'LEFT','2000-01-01','2020-01-01' FROM `user` WHERE id>=200000 AND id<210005");
        jdbc.update("UPDATE tenant SET max_users=4 WHERE id=21");
        assertEquals("ACTIVE",service.change(70010,"resume","1").status());
        var page=membershipQueries(decisions::add).list(0,1);assertEquals(10009,page.total());assertEquals(1,page.items().size());
    }
    @Test void tenantMembershipLifecycleDurableAuditSharesTransactionAndStableActor()throws Exception{
        enableMembershipLifecycle();var mapper=new tools.jackson.databind.ObjectMapper();
        var service=membershipLifecycle(mock(RoleConstraintService.class),record->transactionalAudit.logTenantMembershipMutation(record.tenantId(),record.actorId(),record.action(),mapper.writeValueAsString(record)));
        service.change(70010,"suspend","0");assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE module='tenant-membership' AND actor_user_id=70007 AND tenant_id=21 AND scope_type='TENANT'",Integer.class));
        var failing=membershipLifecycle(mock(RoleConstraintService.class),record->{transactionalAudit.logTenantMembershipMutation(record.tenantId(),record.actorId(),record.action(),mapper.writeValueAsString(record));throw new IllegalStateException("after durable audit");});
        assertThrows(IllegalStateException.class,()->failing.change(70010,"resume","1"));assertEquals("SUSPENDED",service.read(70010).status());assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE module='tenant-membership'",Integer.class));
    }
    @Test void tenantMembershipLifecycleObjectPolicyAndIndependentReadAreMandatory()throws Exception{
        enableMembershipLifecycle();var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        rules.add(new PolicyModel.Policy("deny-target-suspension",new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),"identity:membership:suspend","tenant-membership",PolicyModel.Effect.DENY,new PolicyModel.All(List.of(new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("userId"))),new PolicyModel.Text("70010")),new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("afterStatus"))),new PolicyModel.Text("SUSPENDED")))),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");var service=membershipLifecycle(mock(RoleConstraintService.class),record->{});
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.change(70010,"suspend","0"));assertEquals("ACTIVE",service.read(70010).status());
        jdbc.update("DELETE FROM role_permission WHERE permission_id=285");assertEquals(4,membershipQueries(decisions::add).list(0,20).total());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.read(70010));
    }
    private void enableSchedulingAudit(boolean platform,boolean shared)throws Exception {
        if(!platform&&!shared)enableRoleMembers(false);
        jdbc.execute("CREATE TABLE IF NOT EXISTS scheduling_audit(id BIGINT PRIMARY KEY,tenant_id BIGINT,object_type VARCHAR(64) NOT NULL,object_id VARCHAR(128),action VARCHAR(64) NOT NULL,performed_by VARCHAR(128),detail JSON,created_at DATETIME NOT NULL,INDEX owner_id(tenant_id,id))");
        jdbc.update("INSERT IGNORE INTO scheduling_audit VALUES(1401,21,'chain','11','TRIGGER','legacy-user','{\"reason\":\"fixture\"}','2026-01-01'),(1402,21,'chain','12','DELETE','70007','{}','2026-01-02'),(1403,22,'chain','13','TRIGGER','70007','{}','2026-01-03'),(1404,NULL,'chain','14','TRIGGER','7','{}','2026-01-04')");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());int permission=platform?304:302;var scope=new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":"21");
        for(String verb:List.of("list","read")){String action=((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((verb))){case "false|list" -> Set.of("tenant.scheduling.audit.list"); case "false|read" -> Set.of("tenant.scheduling.audit.read"); case "true|list" -> Set.of("platform.scheduling.audit.list"); case "true|read" -> Set.of("platform.scheduling.audit.read"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(?,?,TRUE,?)",permission,action,platform?0:21);if(shared){jdbc.update("UPDATE permission SET tenant_id=? WHERE id=?",platform?null:21L,permission);jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(?,?,?)",platform?1:70001,permission++,platform?null:21L);}else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(?,?,?)",platform?1:70001,permission++,platform?0:21);rules.add(new PolicyModel.Policy((platform?"platform-":"tenant-")+"scheduling-audit-"+verb,scope,action,"scheduling-audit",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));}
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");if(platform)login();
    }
    private com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingAuditQueries schedulingAudit(java.util.function.Consumer<List<PbacExecutionService.AuditRecord>> audit){return new com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingAuditQueries(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,manager,policies,registry,clock,ZoneOffset.UTC,audit);}
    @Test void schedulingAuditFiltersBeforeCountAndPagination()throws Exception{
        enableSchedulingAudit(false,false);var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        for(String verb:List.of("list","read"))rules.add(new PolicyModel.Policy("audit-deny-delete-"+verb,new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),"scheduling:audit:"+verb,"scheduling-audit",PolicyModel.Effect.DENY,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("action"))),new PolicyModel.Text("DELETE")),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");var query=schedulingAudit(decisions::addAll);var page=query.list(false,null,null,0,1);assertEquals("1",page.totalElements());assertEquals(List.of("1401"),page.content().stream().map(row->row.id()).toList());assertEquals("1",query.list(false,null,null,1,1).totalElements());assertTrue(query.list(false,null,null,1,1).content().isEmpty());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.read(false,"1402"));assertEquals("0",query.list(false,"CHAIN",null,0,10).totalElements());
    }
    @Test void schedulingAuditListNeverIncludesDetailAndReadHasIndependentSource()throws Exception{
        enableSchedulingAudit(false,false);var query=schedulingAudit(decisions::addAll);assertEquals("2",query.list(false,null,null,0,10).totalElements());String json=new tools.jackson.databind.ObjectMapper().writeValueAsString(query.list(false,null,null,0,10));assertFalse(json.contains("detail"));assertFalse(json.contains("fixture"));assertTrue(query.read(false,"1401").detail().contains("fixture"));
        jdbc.update("DELETE FROM role_permission WHERE permission_id=303");assertEquals("2",query.list(false,null,null,0,10).totalElements());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.read(false,"1401"));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.read(false,"1403"));
    }
    @Test void schedulingAuditPlatformScopeIsNativeOnlyAndRevocationIsCurrent()throws Exception{
        enableSchedulingAudit(true,false);var query=schedulingAudit(decisions::addAll);assertEquals(List.of("1404"),query.list(true,null,null,0,10).content().stream().map(row->row.id()).toList());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.read(true,"1401"));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.list(false,null,null,0,10));jdbc.update("DELETE FROM role_permission WHERE permission_id IN(304,305)");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.list(true,null,null,0,10));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.read(true,"1404"));
    }
    @Test void schedulingAuditRejectsOuterSnapshotAuditFailureExpiryAndOversizedDetail()throws Exception{
        enableSchedulingAudit(false,false);var query=schedulingAudit(decisions::addAll);assertThrows(IllegalStateException.class,()->transactions.execute(tx->query.list(false,null,null,0,10)));assertThrows(IllegalArgumentException.class,()->query.list(false,null,null,-1,10));assertThrows(IllegalArgumentException.class,()->query.read(false,"9223372036854775808"));assertThrows(IllegalStateException.class,()->schedulingAudit(records->{throw new IllegalStateException("audit unavailable");}).list(false,null,null,0,10));
        jdbc.update("UPDATE scheduling_audit SET detail=JSON_OBJECT('large',REPEAT('x',65537)) WHERE id=1401");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.read(false,"1401"));assertThrows(RuntimeException.class,()->schedulingAudit(records->clock.advance()).list(false,null,null,0,10));
    }
    @Test void schedulingAuditHttpUsesStringIdsAndRetiresOldRoute()throws Exception{
        enableSchedulingAudit(false,false);jdbc.update("INSERT INTO scheduling_audit VALUES(9007199254740993,21,'chain','15','TRIGGER','record-name','{}','2026-01-05')");var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new com.tiny.platform.infrastructure.scheduling.controller.SchedulingAuditController(schedulingAudit(decisions::addAll))).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/sys/scheduling/audits/9007199254740993")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Cache-Control","no-store")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.record.id").value("9007199254740993"));mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/scheduling/audit/list")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());
    }
    @Test void schedulingAuditFreshMigrationRegistersWithoutGrants()throws Exception{schedulingAuditMigration(false);}
    @Test void schedulingAuditUpgradeRetiresOldCarrierWithoutGrants()throws Exception{schedulingAuditMigration(true);}
    private void schedulingAuditMigration(boolean old)throws Exception{
        menuCarrierMigration(false);if(old){jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(21,'TENANT','/scheduling/audit/list','GET',1)");jdbc.update("INSERT INTO api_endpoint_permission_requirement(api_endpoint_id,requirement_group,permission_id) SELECT id,0,1 FROM api_endpoint");}
        int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);for(int i=0;i<2;i++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/368-pbac-scheduling-audit-query.yaml");migration.afterPropertiesSet();}
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri='/scheduling/audit/list'",Integer.class));assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id JOIN permission p ON p.id=r.permission_id AND p.tenant_id=e.tenant_id WHERE e.tenant_id=21 AND e.uri LIKE '/sys/scheduling/audits%'",Integer.class));assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id JOIN permission p ON p.id=r.permission_id WHERE e.tenant_id IS NULL AND p.tenant_id IS NULL AND e.uri LIKE '/platform/scheduling/audits%'",Integer.class));assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }

    private void enableExecutorQuery(boolean tenantScope) { enableExecutorQuery(tenantScope,false); }
    private void enableExecutorQuery(boolean tenantScope,boolean shared) {
        if(tenantScope)enableRoleMembers(shared);
        String action=((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((!tenantScope))){case "false" -> Set.of("tenant.scheduling.executor.list"); case "true" -> Set.of("platform.scheduling.executor.list"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());
        jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(491,?,TRUE,?)",action,tenantScope?21:0);
        if(shared)jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(1,491,NULL)");
        else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(?,491,?)",tenantScope?70001:1,tenantScope?21:0);
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        rules.add(new PolicyModel.Policy("executor-allow",new PolicyModel.Scope(tenantScope?PolicyModel.ScopeKind.TENANT:PolicyModel.ScopeKind.PLATFORM,tenantScope?"21":"platform"),action,"scheduling-executor",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private static Map<String,Object> executorDescriptor(String id,String mode){return Map.of("id",id,"mode",mode,"resultMode","SYNC","queryable",false,"cancellable",false);}
    private com.tiny.platform.infrastructure.scheduling.service.PbacSchedulingExecutorQueries executorQuery(java.util.function.Consumer<PbacExecutionService.AuditRecord> audit,java.util.function.Function<Long,List<Map<String,Object>>> catalogue){
        return new com.tiny.platform.infrastructure.scheduling.service.PbacSchedulingExecutorQueries(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,manager,policies,registry,clock,ZoneOffset.UTC,audit,catalogue);
    }
    @Test void executorCatalogueFiltersEachObjectAndRejectsRevokedSourceBeforeDiscovery() {
        enableExecutorQuery(false);var calls=new java.util.concurrent.atomic.AtomicInteger();
        var query=executorQuery(decisions::add,tenant->{assertNull(tenant);calls.incrementAndGet();return List.of(executorDescriptor("safe","BEAN"),executorDescriptor("sensitive","SHELL"));});
        menuDeny("no-shell","platform:scheduling:executor:list","scheduling-executor",new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"mode")),new PolicyModel.Text("SHELL")));
        assertEquals(List.of("safe"),query.list(true).stream().map(row->row.get("id")).toList());
        jdbc.update("DELETE FROM role_permission WHERE permission_id=491");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.list(true));assertEquals(1,calls.get());
    }
    @Test void executorCatalogueUsesExactTenantAndRejectsPlatformOrOuterTransaction() {
        enableExecutorQuery(true);var query=executorQuery(decisions::add,tenant->{assertEquals(21L,tenant);return List.of(executorDescriptor("own","BEAN"));});
        assertEquals(1,query.list(false).size());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.list(true));
        assertThrows(IllegalStateException.class,()->transactions.execute(tx->query.list(false)));
        jdbc.update("UPDATE tenant_user SET status='SUSPENDED' WHERE user_id=70007");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.list(false));
    }
    @Test void executorCatalogueAuditFailureAndExpiryCannotReturnDescriptors() {
        enableExecutorQuery(false);assertThrows(IllegalStateException.class,()->executorQuery(record->{throw new IllegalStateException("audit unavailable");},tenant->List.of(executorDescriptor("safe","BEAN"))).list(true));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->executorQuery(decisions::add,tenant->{clock.advance();return List.of(executorDescriptor("expired","BEAN"));}).list(true));
    }
    @Test void executorCatalogueRejectsAmbiguousOrOversizedDescriptors() {
        enableExecutorQuery(false);var row=executorDescriptor("duplicate","BEAN");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->executorQuery(decisions::add,tenant->List.of(row,row)).list(true));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->executorQuery(decisions::add,tenant->java.util.Collections.nCopies(129,row)).list(true));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->executorQuery(decisions::add,tenant->List.of(Map.of("id","incomplete"))).list(true));
    }
    @Test void executorCatalogueHttpIsNoStoreAndLegacyPathIsAbsent()throws Exception {
        enableExecutorQuery(false);var query=executorQuery(decisions::add,tenant->List.of(executorDescriptor("visible","BEAN")));
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new com.tiny.platform.infrastructure.scheduling.controller.SchedulingExecutorController(query)).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/platform/scheduling/executors")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Cache-Control","no-store")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$[0].id").value("visible"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/scheduling/executors")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());
    }
    @Test void executorCatalogueMigrationRetiresOldCarrierWithoutGrantingAuthority()throws Exception {
        menuCarrierMigration(false);jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(21,'TENANT','/scheduling/executors','GET',1)");
        int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);
        for(int i=0;i<2;i++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/372-pbac-scheduling-executor-query.yaml");migration.afterPropertiesSet();}
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri='/scheduling/executors'",Integer.class));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id JOIN permission p ON p.id=r.permission_id AND p.tenant_id <=> e.tenant_id WHERE e.uri IN('/sys/scheduling/executors','/platform/scheduling/executors')",Integer.class));
        assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }

    private void enableClusterQuery() { enableClusterQuery(false); }
    private void enableClusterQuery(boolean shared) {
        jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(490,'platform:scheduling:cluster:read',TRUE,0)");
        if(shared)jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(1,490,NULL)");else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(1,490,0)");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        rules.add(new PolicyModel.Policy("cluster-allow",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),"platform:scheduling:cluster:read","scheduling-cluster",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.infrastructure.scheduling.service.PbacSchedulingClusterQueries clusterQuery(java.util.function.Consumer<PbacExecutionService.AuditRecord> audit,java.util.function.Supplier<Map<String,Object>> sample) {
        return new com.tiny.platform.infrastructure.scheduling.service.PbacSchedulingClusterQueries(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,manager,policies,registry,clock,ZoneOffset.UTC,audit,sample);
    }
    @Test void clusterQueryChecksCurrentSourceBeforeSamplingAndDoesNotUseOldAuthority() {
        enableClusterQuery();var calls=new java.util.concurrent.atomic.AtomicInteger();var query=clusterQuery(decisions::add,()->{calls.incrementAndGet();return Map.of("observedAt","fixture");});
        assertEquals("fixture",query.read().get("observedAt"));assertEquals(1,calls.get());
        jdbc.update("DELETE FROM role_permission WHERE permission_id=490");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,query::read);assertEquals(1,calls.get());
    }
    @Test void clusterQueryRejectsTenantAndOuterTransactionBeforeSampling() {
        enableClusterQuery();var query=clusterQuery(decisions::add,()->{throw new AssertionError("must not sample");});
        assertThrows(IllegalStateException.class,()->transactions.execute(tx->query.read()));
        TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveTenantId(21L);TenantContext.setActiveScopeId(21L);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,query::read);
    }
    @Test void clusterQueryHonorsDenyAndAuditFailure() {
        enableClusterQuery();assertThrows(IllegalStateException.class,()->clusterQuery(record->{throw new IllegalStateException("audit unavailable");},()->Map.of()).read());
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());rules.add(new PolicyModel.Policy("cluster-deny",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),"platform:scheduling:cluster:read","scheduling-cluster",PolicyModel.Effect.DENY,new PolicyModel.Constant(true),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->clusterQuery(decisions::add,()->{throw new AssertionError("denied sample");}).read());
    }
    @Test void clusterQueryRejectsAuthorizationExpiringDuringSample() {
        enableClusterQuery();assertThrows(RuntimeException.class,()->clusterQuery(decisions::add,()->{clock.advance();return Map.of("observedAt","expired");}).read());
    }

    @Test void clusterProductionCollectorKeepsBusinessAlertsPlatformNative() {
        enableClusterQuery();
        var productionClock=java.time.Clock.systemUTC();var original=OwnedGlobalAuthenticationFixture.originalIssuer(jdbc,7,null,productionClock,Set.of("FACTOR_PASSWORD"),productionClock.instant().plusSeconds(1800));
        com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.bind(original);
        var auth=SecurityContextHolder.getContext().getAuthentication();var proof=original.originalFactors().getFirst();
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(auth.getPrincipal(),null,List.of(org.springframework.security.core.authority.FactorGrantedAuthority.withAuthority(proof.factorAuthority()).issuedAt(proof.verifiedAt()).build(),new com.tiny.platform.core.oauth.security.RealmVerifiedFactorAuthority(proof))));
        jdbc.execute("CREATE TABLE QRTZ_SCHEDULER_STATE(SCHED_NAME VARCHAR(100),INSTANCE_NAME VARCHAR(100),LAST_CHECKIN_TIME BIGINT,CHECKIN_INTERVAL BIGINT)");
        jdbc.execute("CREATE TABLE scheduling_worker_node(worker_id VARCHAR(100),node_name VARCHAR(100),heartbeat_at DATETIME(6))");
        jdbc.execute("CREATE TABLE scheduling_runtime_node(application_id VARCHAR(100),worker_id VARCHAR(100),snapshot JSON,heartbeat_at DATETIME(6))");
        jdbc.execute("CREATE TABLE scheduling_task_instance(id BIGINT,task_id BIGINT,chain_run_id BIGINT,tenant_id BIGINT,status VARCHAR(30),updated_at DATETIME(6),execution_active BOOLEAN,lock_time DATETIME(6),locked_by VARCHAR(100))");
        jdbc.execute("CREATE TABLE scheduling_task(id BIGINT,tenant_id BIGINT,enabled BOOLEAN,auto_schedule_enabled BOOLEAN,next_trigger_at DATETIME(6),concurrency_policy VARCHAR(30))");
        jdbc.update("INSERT INTO scheduling_task_instance VALUES(1,NULL,NULL,NULL,'FAILED',NOW(),FALSE,NULL,NULL),(2,NULL,NULL,21,'FAILED',NOW(),FALSE,NULL,NULL)");
        jdbc.update("INSERT INTO scheduling_task VALUES(1,NULL,TRUE,TRUE,TIMESTAMPADD(MINUTE,-1,NOW()),'SINGLETON'),(2,21,TRUE,TRUE,TIMESTAMPADD(MINUTE,-1,NOW()),'SINGLETON')");
        var quartz=mock(com.tiny.platform.infrastructure.scheduling.service.QuartzSchedulerService.class);
        when(quartz.getClusterStatus()).thenReturn(new com.tiny.platform.infrastructure.scheduling.service.QuartzSchedulerService.ClusterStatusInfo("fixture","node-1",true,12,123456L,true,false));
        var query=new com.tiny.platform.infrastructure.scheduling.service.SchedulingClusterConfiguration().schedulingClusterQueries(source,manager,policies,registry,mock(com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService.class),new tools.jackson.databind.ObjectMapper(),quartz,new com.tiny.platform.infrastructure.scheduling.service.SchedulingClusterMonitor(jdbc,20),"UTC",com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults());
        var result=query.read();assertEquals("fixture",result.get("schedulerName"));
        assertEquals(1,((List<?>)result.get("failureAlerts")).size());
        assertEquals(1L,((Number)((Map<?,?>)result.get("platformBacklog")).get("dueSchedules")).longValue());
    }

    @Test void clusterQueryRetiresOldHttpAndKeepsResponseUncached() throws Exception {
        enableClusterQuery();var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new com.tiny.platform.infrastructure.scheduling.controller.SchedulingClusterController(clusterQuery(decisions::add,()->Map.of("observedAt","fixture")))).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/platform/scheduling/cluster")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Cache-Control","no-store"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/scheduling/quartz/cluster-status")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());
    }
    @Test void clusterMigrationAddsOnlyPlatformCarrierAndNoRoleGrants() throws Exception {
        menuCarrierMigration(false);int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);
        jdbc.update("INSERT INTO api_endpoint(tenant_id,uri,method) VALUES(21,'/scheduling/quartz/cluster-status','GET')");
        jdbc.update("INSERT INTO permission(id,tenant_id,permission_code,enabled) VALUES(902,NULL,'scheduling:cluster:view',TRUE),(903,21,'scheduling:cluster:view',TRUE)");
        jdbc.update("INSERT INTO menu(id,tenant_id,required_permission_id,permission) VALUES(101,NULL,902,'scheduling:cluster:view'),(102,21,903,'scheduling:cluster:view')");
        jdbc.update("INSERT INTO menu_permission_requirement(tenant_id,menu_id,requirement_group,sort_order,permission_id,negated) VALUES(NULL,101,4,1,902,FALSE),(NULL,101,7,2,902,TRUE),(21,102,3,1,903,FALSE)");
        for(int attempt=0;attempt<2;attempt++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/371-pbac-scheduling-cluster.yaml");migration.afterPropertiesSet();}
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri='/scheduling/quartz/cluster-status'",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id JOIN permission p ON p.id=r.permission_id WHERE e.uri='/platform/scheduling/cluster' AND e.tenant_id IS NULL AND p.tenant_id IS NULL AND p.permission_code='platform:scheduling:cluster:read'",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM permission WHERE permission_code='platform:scheduling:cluster:read' AND tenant_id IS NOT NULL",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM menu_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE r.menu_id=101 AND r.requirement_group=7 AND r.sort_order=2 AND r.negated=TRUE AND p.permission_code='platform:scheduling:cluster:read' AND p.tenant_id IS NULL",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM menu_permission_requirement WHERE menu_id=102 AND requirement_group=3 AND permission_id=903 AND negated=FALSE",Integer.class));
        assertEquals("platform:scheduling:cluster:read",jdbc.queryForObject("SELECT permission FROM menu WHERE id=101",String.class));
        assertEquals("scheduling:cluster:view",jdbc.queryForObject("SELECT permission FROM menu WHERE id=102",String.class));
        assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }

    @Test void historyDuplicateMigrationQuarantinesOnlyEmptyUnreferencedSameScopeCarriers() throws Exception {
        menuCarrierMigration(false);
        jdbc.execute("ALTER TABLE menu ADD name VARCHAR(100),ADD component VARCHAR(200),ADD enabled BOOLEAN DEFAULT TRUE");
        jdbc.execute("CREATE TABLE ui_action(id BIGINT PRIMARY KEY,parent_menu_id BIGINT)");
        jdbc.update("INSERT INTO permission(id,permission_code,enabled,tenant_id) VALUES(901,'scheduling:console:view',TRUE,21)");
        for(long id:List.of(100L,101L,102L,103L,104L,105L,106L)) jdbc.update("INSERT INTO menu(id,tenant_id,parent_id,name,path,component,permission,enabled) VALUES(?,21,0,'schedulingDagHistory','/scheduling/chain/history','/views/scheduling/ChainHistory.vue','scheduling:console:view',TRUE)",id);
        jdbc.update("UPDATE menu SET tenant_id=22 WHERE id=105");
        jdbc.update("UPDATE menu SET parent_id=99 WHERE id=106");
        jdbc.update("INSERT INTO menu(id,parent_id) VALUES(200,103)");
        jdbc.update("INSERT INTO ui_action VALUES(1,104)");
        jdbc.update("INSERT INTO menu_permission_requirement(tenant_id,menu_id,requirement_group,sort_order,permission_id,negated) VALUES(21,100,0,1,901,FALSE),(21,102,7,2,901,TRUE)");
        int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);
        int requirements=jdbc.queryForObject("SELECT COUNT(*) FROM menu_permission_requirement",Integer.class);
        int rows=jdbc.queryForObject("SELECT COUNT(*) FROM menu",Integer.class);
        for(int attempt=0;attempt<2;attempt++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/370-quarantine-empty-scheduling-history-duplicates.yaml");migration.afterPropertiesSet();}
        assertFalse(jdbc.queryForObject("SELECT enabled FROM menu WHERE id=101",Boolean.class));
        for(long id:List.of(100L,102L,103L,104L,105L,106L)) assertTrue(jdbc.queryForObject("SELECT enabled FROM menu WHERE id=?",Boolean.class,id));
        assertEquals(rows,jdbc.queryForObject("SELECT COUNT(*) FROM menu",Integer.class));
        assertEquals(requirements,jdbc.queryForObject("SELECT COUNT(*) FROM menu_permission_requirement",Integer.class));
        assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }

    @Test void schedulingAuditMenuMigrationPreservesGroupsNegationScopeAndGrants() throws Exception {
        schedulingAuditMigration(false);
        jdbc.update("INSERT INTO permission(permission_code,enabled,tenant_id) VALUES('scheduling:audit:view',TRUE,21),('scheduling:audit:view',TRUE,NULL)");
        long tenantOld=jdbc.queryForObject("SELECT id FROM permission WHERE permission_code='scheduling:audit:view' AND tenant_id=21",Long.class);
        long platformOld=jdbc.queryForObject("SELECT id FROM permission WHERE permission_code='scheduling:audit:view' AND tenant_id IS NULL",Long.class);
        jdbc.update("INSERT INTO menu(id,tenant_id,path,permission,required_permission_id) VALUES(91,21,'/scheduling/audit','scheduling:audit:view',?),(92,NULL,'/platform/scheduling','scheduling:audit:view',?)",tenantOld,platformOld);
        jdbc.update("INSERT INTO menu_permission_requirement(tenant_id,menu_id,requirement_group,sort_order,permission_id,negated) VALUES(21,91,3,1,?,FALSE),(21,91,7,2,?,TRUE),(21,91,7,3,1,FALSE),(NULL,92,4,1,?,FALSE)",tenantOld,tenantOld,platformOld);
        int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);
        long version=jdbc.queryForObject("SELECT version_seq FROM runtime_version_signal WHERE version_domain='MENU_CONFIG' AND tenant_id=21",Long.class);
        for(int attempt=0;attempt<2;attempt++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/369-pbac-scheduling-audit-menu.yaml");migration.afterPropertiesSet();}
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM menu_permission_requirement WHERE menu_id=91",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM menu_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE r.menu_id=91 AND r.requirement_group=7 AND r.sort_order=2 AND r.negated=TRUE AND p.permission_code='scheduling:audit:list' AND p.tenant_id=21",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM menu_permission_requirement WHERE menu_id=91 AND requirement_group=7 AND sort_order=3 AND permission_id=1 AND negated=FALSE",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM menu_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE r.menu_id=92 AND r.requirement_group=4 AND p.permission_code='platform:scheduling:audit:list' AND p.tenant_id IS NULL",Integer.class));
        assertEquals("scheduling:audit:list",jdbc.queryForObject("SELECT permission FROM menu WHERE id=91",String.class));
        assertEquals("platform:scheduling:audit:list",jdbc.queryForObject("SELECT permission FROM menu WHERE id=92",String.class));
        assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
        assertEquals(version+1,jdbc.queryForObject("SELECT version_seq FROM runtime_version_signal WHERE version_domain='MENU_CONFIG' AND tenant_id=21",Long.class));
    }

    private void enableExportQueries(boolean platform, boolean shared) throws Exception {
        if(!platform&&!shared)enableRoleMembers(false);
        jdbc.execute("CREATE TABLE IF NOT EXISTS export_task(id BIGINT PRIMARY KEY,task_id VARCHAR(64) NOT NULL UNIQUE,tenant_id BIGINT,user_id VARCHAR(64) NOT NULL,status VARCHAR(20) NOT NULL,progress INT,total_rows BIGINT,processed_rows BIGINT,sheet_count INT,expire_at DATETIME,created_at DATETIME,updated_at DATETIME,file_path VARCHAR(512),file_size_bytes BIGINT DEFAULT 0,query_params JSON,error_msg TEXT,worker_id VARCHAR(64))");
        jdbc.update("INSERT IGNORE INTO export_task(id,task_id,tenant_id,user_id,status,progress,total_rows,processed_rows,sheet_count,created_at,file_path,query_params,error_msg,worker_id) VALUES(1301,'00000000-0000-0000-0000-000000001301',21,'70007','SUCCESS',100,9007199254740993,9007199254740993,1,'2026-01-01','/private/export.xlsx','{}','internal failure','worker-secret'),(1302,'00000000-0000-0000-0000-000000001302',21,'7','PENDING',0,NULL,0,1,'2026-01-02',NULL,'{}',NULL,NULL),(1303,'00000000-0000-0000-0000-000000001303',22,'70007','SUCCESS',100,1,1,1,'2026-01-03',NULL,'{}',NULL,NULL),(1304,'00000000-0000-0000-0000-000000001304',NULL,'7','SUCCESS',100,1,1,1,'2026-01-04',NULL,'{}',NULL,NULL)");
        jdbc.update("INSERT IGNORE INTO export_task(id,task_id,tenant_id,user_id,status,created_at) VALUES(1305,'00000000-0000-0000-0000-000000001305',21,'same-as-username','SUCCESS','2026-01-05')");
        for(String[] table:new String[][]{{"386-pbac-durable-delegation-source-proof.yaml","pbac_delegation"},{"407-pbac-native-export.yaml","pbac_export_job"}}){
            if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name=?",Integer.class,table[1])!=0)continue;
            try(var input=getClass().getClassLoader().getResourceAsStream("db/changelog/"+table[0])){if(input==null)throw new IllegalStateException("Actual native export query schema missing");String document=new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);var exact=java.util.regex.Pattern.compile("CREATE TABLE "+table[1]+" \\([\\s\\S]*?\\)(?: ENGINE=InnoDB)?;").matcher(document);if(!exact.find())throw new IllegalStateException("Exact native table definition required");jdbc.execute(exact.group().replaceAll("(?m)^ {14}",""));}
        }
        for(Object[] row:new Object[][]{{"00000000-0000-0000-0000-000000001301",70007L,"TENANT",21L,"PUBLISHED"},{"00000000-0000-0000-0000-000000001302",7L,"TENANT",21L,"PENDING"},{"00000000-0000-0000-0000-000000001303",70007L,"TENANT",22L,"PUBLISHED"},{"00000000-0000-0000-0000-000000001304",7L,"PLATFORM",null,"PUBLISHED"}})jdbc.update("INSERT IGNORE INTO pbac_export_job(id,command_id,subject_id,scope_type,scope_id,storage_reservation_bytes,request_document,request_hash,execution_document,input_hash,status,expires_at) VALUES(?,?,?,?,?,0,'{}',?,'{}',?,?,?)",row[0],row[0],row[1],row[2],row[3],"a".repeat(64),"b".repeat(64),row[4],java.time.LocalDateTime.of(2027,1,1,0,0));
        jdbc.update("UPDATE pbac_export_job SET row_count=9007199254740993 WHERE id='00000000-0000-0000-0000-000000001301'");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());int permission=platform?300:298;var scope=new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":"21");
        for(String verb:List.of("list","read")){String action=((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((verb))){case "false|list" -> Set.of("tenant.export.task.list"); case "false|read" -> Set.of("tenant.export.task.read"); case "true|list" -> Set.of("platform.export.task.list"); case "true|read" -> Set.of("platform.export.task.read"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(?,?,TRUE,?)",permission,action,platform?0:21);if(shared){jdbc.update("UPDATE permission SET tenant_id=? WHERE id=?",platform?null:21L,permission);jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(?,?,?)",platform?1:70001,permission++,platform?null:21L);}else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(?,?,?)",platform?1:70001,permission++,platform?0:21);rules.add(new PolicyModel.Policy((platform?"platform-":"tenant-")+"export-"+verb,scope,action,"export-task",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));}
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");if(platform)login();
    }
    private com.tiny.platform.infrastructure.export.pbac.JdbcExportTaskQueries exportQueries(java.util.function.Consumer<List<PbacExecutionService.AuditRecord>> audit){return new com.tiny.platform.infrastructure.export.pbac.JdbcExportTaskQueries(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,manager,policies,registry,clock,ZoneOffset.UTC,audit);}
    @Test void exportTaskQueriesProjectSafeStateAndKeepTenantBoundary() throws Exception {
        enableExportQueries(false,false);var service=exportQueries(decisions::addAll);assertEquals(2,service.list(false).size());var row=service.read(false,"00000000-0000-0000-0000-000000001301");assertEquals("9007199254740993",row.totalRows());assertEquals("70007",row.recordedRequester());
        String json=new tools.jackson.databind.ObjectMapper().writeValueAsString(row);for(String hidden:List.of("filePath","file_path","queryParams","errorMsg","workerId","/private/export.xlsx","worker-secret"))assertFalse(json.contains(hidden));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.read(false,"00000000-0000-0000-0000-000000001303"));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.list(true));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.read(false,"00000000-0000-0000-0000-000000001304"));
    }
    @Test void exportTaskQueryPoliciesFilterBeforeProjectionAndDoNotInferLegacyOwnership() throws Exception {
        enableExportQueries(false,false);var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        for(String verb:List.of("list","read"))rules.add(new PolicyModel.Policy("export-deny-pending-"+verb,new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),"export:task:"+verb,"export-task",PolicyModel.Effect.DENY,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, ("status"))),new PolicyModel.Text("PENDING")),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");var service=exportQueries(decisions::addAll);assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.read(false,"00000000-0000-0000-0000-000000001305"));assertEquals(List.of("00000000-0000-0000-0000-000000001301"),service.list(false).stream().map(row->row.taskId()).toList());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.read(false,"00000000-0000-0000-0000-000000001302"));
        jdbc.update("DELETE FROM role_permission WHERE permission_id=299");assertEquals(1,service.list(false).size());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.read(false,"00000000-0000-0000-0000-000000001301"));
    }
    @Test void exportTaskQueriesRejectAuditExpiryOuterTransactionsAndInvalidReferences() throws Exception {
        enableExportQueries(false,false);var service=exportQueries(decisions::addAll);assertThrows(IllegalStateException.class,()->transactions.execute(tx->service.list(false)));assertThrows(IllegalArgumentException.class,()->service.read(false,"../00000000-0000-0000-0000-000000001303"));
        assertThrows(IllegalStateException.class,()->exportQueries(records->{throw new IllegalStateException("audit unavailable");}).list(false));assertThrows(IllegalStateException.class,()->exportQueries(records->clock.advance()).list(false));
    }
    @Test void exportTaskQueryMigrationReplacesOldReadCarriersWithoutGranting() throws Exception {
        menuCarrierMigration(false);
        for(String path:List.of("/export/task","/export/task/{taskId}"))jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(21,'TENANT',?,'GET',1)",path);
        jdbc.update("INSERT INTO api_endpoint_permission_requirement(api_endpoint_id,requirement_group,permission_id) SELECT id,0,1 FROM api_endpoint");
        int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);
        for(int i=0;i<2;i++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/367-pbac-export-task-query.yaml");migration.afterPropertiesSet();}
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri IN('/export/task','/export/task/{taskId}') AND method='GET'",Integer.class));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id JOIN permission p ON p.id=r.permission_id AND p.tenant_id=e.tenant_id WHERE e.tenant_id=21 AND e.uri LIKE '/sys/export/tasks%' AND p.permission_code LIKE 'export:task:%'",Integer.class));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id JOIN permission p ON p.id=r.permission_id WHERE e.tenant_id IS NULL AND p.tenant_id IS NULL AND e.uri LIKE '/platform/export/tasks%' AND p.permission_code LIKE 'platform:export:task:%'",Integer.class));assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }
    @Test void exportTaskQueryHttpProjectsStringsWithoutInternalEntityFields() throws Exception {
        enableExportQueries(false,false);
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new com.tiny.platform.infrastructure.export.web.ExportTaskQueryController(exportQueries(decisions::addAll))).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/sys/export/tasks/00000000-0000-0000-0000-000000001301")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Cache-Control","no-store")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.totalRows").value("9007199254740993")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.filePath").doesNotExist()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.queryParams").doesNotExist()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.workerId").doesNotExist());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/export/task/00000000-0000-0000-0000-000000001301")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());
    }

    @Test void exportTaskPlatformQueriesAreNativeScopeOnlyAndRecheckRevocation() throws Exception {
        enableExportQueries(true,false);var service=exportQueries(decisions::addAll);assertEquals(List.of("00000000-0000-0000-0000-000000001304"),service.list(true).stream().map(row->row.taskId()).toList());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.read(true,"00000000-0000-0000-0000-000000001301"));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.list(false));
        jdbc.update("DELETE FROM role_permission WHERE permission_id=300");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.list(true));assertEquals("00000000-0000-0000-0000-000000001304",service.read(true,"00000000-0000-0000-0000-000000001304").taskId());
    }

    @Test void organizationQueryProductionClockAndDurableAuditProbe() throws Exception {
        enableOrganizationQuery(false);
        // This probe intentionally uses the production clock: issue its one original fixture proof against that same clock.
        var productionClock=java.time.Clock.systemUTC();var original=OwnedGlobalAuthenticationFixture.originalIssuer(jdbc,70007,21L,productionClock,Set.of("FACTOR_PASSWORD"),productionClock.instant().plusSeconds(1800));
        com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.bind(original);
        var auth=SecurityContextHolder.getContext().getAuthentication();var proof=original.originalFactors().getFirst();
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(auth.getPrincipal(),null,List.of(org.springframework.security.core.authority.FactorGrantedAuthority.withAuthority(proof.factorAuthority()).issuedAt(proof.verifiedAt()).build(),new com.tiny.platform.core.oauth.security.RealmVerifiedFactorAuthority(proof))));
        var mapper=new tools.jackson.databind.ObjectMapper();
        var real=new com.tiny.platform.workforce.application.pbac.OrganizationQueryConfiguration()
            .organizationQueries(source,manager,policies,registry,transactionalAudit,mapper,"UTC",com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults());
        for(int size:List.of(100,1000)) {
            jdbc.update("DELETE FROM organization_unit");
            var values=new ArrayList<Object[]>();
            for(int i=0;i<size;i++)values.add(new Object[]{10000L+i,21L,"ORG","capacity_"+i,"Organization "+i,i,"ACTIVE"});
            jdbc.batchUpdate("INSERT INTO organization_unit(id,tenant_id,unit_type,code,name,sort_order,status) VALUES(?,?,?,?,?,?,?)",values);
            var elapsed=new ArrayList<Long>();
            for(int attempt=0;attempt<5;attempt++) {
                long start=System.nanoTime();assertEquals(size,real.list().size());elapsed.add((System.nanoTime()-start)/1_000_000);
            }
            elapsed.sort(Long::compareTo);
            System.out.println("ORGANIZATION REAL CLOCK rows="+size+" samples=5 minMs="+elapsed.getFirst()+" medianMs="+elapsed.get(2)+" maxMs="+elapsed.getLast()+" durableAudit=true");
        }
        assertEquals(10,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE module='organization-query' AND actor_user_id=70007 AND tenant_id=21",Integer.class));
        jdbc.update("DELETE FROM role_permission WHERE permission_id=296");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->real.list());
    }

    private void enableOrganizationQuery(boolean shared)throws Exception {
        if(!shared)enableRoleMembers(false);
        jdbc.execute("CREATE TABLE organization_unit(id BIGINT PRIMARY KEY,tenant_id BIGINT NOT NULL,parent_id BIGINT,unit_type VARCHAR(16) NOT NULL,code VARCHAR(64) NOT NULL,name VARCHAR(128) NOT NULL,sort_order INT NOT NULL,status VARCHAR(16) NOT NULL,created_at DATETIME,created_by BIGINT,updated_at DATETIME)");
        jdbc.update("INSERT INTO organization_unit VALUES(1201,21,NULL,'ORG','ROOT','Hidden ancestor',0,'ACTIVE',NULL,NULL,NULL),(1202,21,1201,'DEPT','VISIBLE','Visible child',1,'ACTIVE',NULL,NULL,NULL),(1203,21,1201,'DEPT','OTHER','Other child',2,'ACTIVE',NULL,NULL,NULL),(1204,22,NULL,'ORG','FOREIGN','Foreign tenant',0,'ACTIVE',NULL,NULL,NULL)");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());int permission=296;
        for(String verb:List.of("list","read")){String action=((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((verb))){case "list" -> Set.of("workforce.organization.list"); case "read" -> Set.of("workforce.organization.read"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(?,?,TRUE,21)",permission,action);if(shared){jdbc.update("UPDATE permission SET tenant_id=21 WHERE id=?",permission);jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(70001,?,21)",permission++);}else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(70001,?,21)",permission++);rules.add(new PolicyModel.Policy("organization-"+verb,new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),action,"organization-unit",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));}
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.workforce.application.pbac.JdbcOrganizationQueries organizationQueries(java.util.function.Consumer<List<PbacExecutionService.AuditRecord>> audit){return new com.tiny.platform.workforce.application.pbac.JdbcOrganizationQueries(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,manager,policies,registry,clock,ZoneOffset.UTC,audit);}
    @Test void organizationQueryFiltersBeforeTreeWithoutDisclosingDeniedAncestors()throws Exception {
        enableOrganizationQuery(false);var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        for(String verb:List.of("list","read"))rules.add(new PolicyModel.Policy("hide-organization-parent-"+verb,new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),"workforce:organization:"+verb,"organization-unit",PolicyModel.Effect.DENY,new PolicyModel.Not(new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),new PolicyModel.Text("1202"))),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");var batches=new ArrayList<List<PbacExecutionService.AuditRecord>>();var query=organizationQueries(batches::add);
        assertEquals(List.of("1202"),query.list().stream().map(com.tiny.platform.workforce.application.pbac.OrganizationQueries.View::id).toList());var tree=query.tree();assertEquals(1,tree.size());assertEquals("Visible child",tree.getFirst().name());assertTrue(tree.getFirst().children().isEmpty());assertEquals("1202",query.read(1202).id());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.read(1201));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.read(1204));assertEquals(5,batches.size());
    }
    @Test void organizationQueryRequiresIndependentActionsAndRejectsOuterSnapshots()throws Exception {
        enableOrganizationQuery(false);var query=organizationQueries(decisions::addAll);assertEquals(3,query.list().size());assertEquals(1,query.tree().size());assertEquals(2,query.tree().getFirst().children().size());jdbc.update("DELETE FROM role_permission WHERE permission_id=297");assertEquals(3,query.list().size());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.read(1202));assertThrows(IllegalStateException.class,()->transactions.execute(tx->query.list()));login();assertThrows(org.springframework.security.access.AccessDeniedException.class,query::list);
    }
    @Test void organizationQueryAuditExpiryAndCyclesNeverReturnRows()throws Exception {
        enableOrganizationQuery(false);assertThrows(IllegalStateException.class,()->organizationQueries(records->{throw new IllegalStateException("audit unavailable");}).tree());assertThrows(IllegalStateException.class,()->organizationQueries(records->clock.advance()).list());jdbc.update("UPDATE organization_unit SET parent_id=1202 WHERE id=1201");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->organizationQueries(decisions::addAll).tree());
    }
    @Test void organizationQueryUsesStrictStringIdsAndCurrentRevocation()throws Exception {
        enableOrganizationQuery(false);jdbc.update("INSERT INTO organization_unit VALUES(9007199254740993,21,NULL,'ORG','LARGE','Large identity',3,'ACTIVE',NULL,NULL,NULL)");var query=organizationQueries(decisions::addAll);var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new com.tiny.platform.application.controller.org.OrganizationQueryController(query)).setControllerAdvice(new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/sys/org/9007199254740993")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.id").value("9007199254740993")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Cache-Control","no-store"));jdbc.update("DELETE FROM role_permission WHERE permission_id IN(296,297)");assertThrows(org.springframework.security.access.AccessDeniedException.class,query::list);assertThrows(org.springframework.security.access.AccessDeniedException.class,query::tree);assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.read(1202));
    }
    @Test void organizationQueryMigrationReplacesOnlyReadCarriersWithoutGrants()throws Exception {
        menuCarrierMigration(false);jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(NULL,'PLATFORM','/sys/org/tree','GET',1),(21,'TENANT','/sys/org/{id}','PUT',1)");int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);for(int i=0;i<2;i++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/366-pbac-organization-query.yaml");migration.afterPropertiesSet();}assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id JOIN permission p ON p.id=r.permission_id WHERE e.tenant_id=21 AND p.permission_code LIKE 'workforce:organization:%'",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id IS NULL AND uri='/sys/org/tree'",Integer.class));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE tenant_id=21 AND method='PUT' AND uri='/sys/org/{id}'",Integer.class));assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }

    private void enableRunControl()throws Exception {enableRunControl(false);}
    private void enableRunControl(boolean shared)throws Exception {
        if(!shared)enableRoleMembers(false);
        jdbc.execute("CREATE TABLE scheduling_chain_run(id BIGINT PRIMARY KEY,chain_id BIGINT NOT NULL,parent_instance_id BIGINT NULL,tenant_id BIGINT NULL,status VARCHAR(32) NOT NULL)");
        jdbc.execute("CREATE TABLE scheduling_task_instance(id BIGINT PRIMARY KEY,chain_run_id BIGINT,tenant_id BIGINT,execution_active BOOLEAN,node_type VARCHAR(32),status VARCHAR(32),attempt_no INT)");
        jdbc.execute("CREATE TABLE scheduling_handler_execution(instance_id BIGINT,tenant_id BIGINT,attempt_no INT,phase VARCHAR(32),local_exited BOOLEAN,consumed BOOLEAN,execution_epoch BIGINT)");
        jdbc.execute("CREATE TABLE scheduling_handler_control(instance_id BIGINT,tenant_id BIGINT,attempt_no INT,execution_epoch BIGINT,phase VARCHAR(32))");
        jdbc.execute("CREATE TABLE scheduling_run_control(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT NULL,scope_id BIGINT GENERATED ALWAYS AS(COALESCE(tenant_id,0)) STORED,chain_run_id BIGINT NOT NULL,command_id VARCHAR(36) NOT NULL,action VARCHAR(16) NOT NULL,phase VARCHAR(24) NOT NULL,reason VARCHAR(512) NOT NULL,actor VARCHAR(128) NOT NULL,create_time DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),update_time DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),UNIQUE(scope_id,command_id))");
        var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/364-run-control-authority.yaml");migration.afterPropertiesSet();migration.afterPropertiesSet();
        jdbc.update("INSERT INTO scheduling_chain_run VALUES(901,801,NULL,21,'RUNNING'),(902,802,NULL,22,'RUNNING')");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());int permission=290;
        for(String verb:List.of("read","pause","resume")){String action=((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((verb))){case "resume" -> Set.of("scheduling.run-control.resume"); case "read" -> Set.of("scheduling.run-control.read"); case "pause" -> Set.of("scheduling.run-control.pause"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(?,?,TRUE,21)",permission,action);if(shared){jdbc.update("UPDATE permission SET tenant_id=21 WHERE id=?",permission);jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(70001,?,21)",permission++);}else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(70001,?,21)",permission++);rules.add(new PolicyModel.Policy("run-control-"+verb,new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),action,"scheduling-run-control",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));}
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.infrastructure.scheduling.service.JdbcChainRunControlOperations runControl(java.util.function.Consumer<com.tiny.platform.infrastructure.scheduling.service.JdbcChainRunControlOperations.Mutation> mutations){return new com.tiny.platform.infrastructure.scheduling.service.JdbcChainRunControlOperations(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,manager,policies,registry,clock,ZoneOffset.UTC,decisions::add,mutations);}
    private com.tiny.platform.infrastructure.scheduling.service.JdbcChainRunControlOperations.Input controlInput(String revision){return new com.tiny.platform.infrastructure.scheduling.service.JdbcChainRunControlOperations.Input(UUID.randomUUID().toString(),revision,"planned maintenance");}
    @Test void runControlUsesStableReceiptAndIndependentActions()throws Exception {
        enableRunControl();var service=runControl(record->{});var input=controlInput("0");
        assertEquals("NONE",service.read(801,901).phase());var paused=service.command(801,901,"pause",input);assertEquals("PAUSED",paused.phase());assertEquals(paused,service.command(801,901,"pause",input));
        assertEquals(70007L,jdbc.queryForObject("SELECT actor_user_id FROM scheduling_run_control",Long.class));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_run_control",Integer.class));
        var changed=new com.tiny.platform.infrastructure.scheduling.service.JdbcChainRunControlOperations.Input(input.commandId(),"1",input.reason());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.command(801,901,"pause",changed));
        jdbc.update("DELETE FROM role_permission WHERE permission_id=292");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.command(801,901,"resume",controlInput(paused.version())));assertEquals("PAUSED",service.read(801,901).phase());
    }
    @Test void runControlRejectsForeignChainHistoricalReceiptAndOuterTransaction()throws Exception {
        enableRunControl();var service=runControl(record->{});
        assertThrows(RuntimeException.class,()->service.read(802,901));assertThrows(RuntimeException.class,()->service.read(802,902));assertThrows(IllegalStateException.class,()->transactions.execute(tx->service.read(801,901)));
        var input=controlInput("0");jdbc.update("INSERT INTO scheduling_run_control(tenant_id,chain_run_id,command_id,action,phase,reason,actor) VALUES(21,901,?,'PAUSE','PAUSED',?,'70007')",input.commandId(),input.reason());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.command(801,901,"pause",input));assertNull(jdbc.queryForObject("SELECT actor_user_id FROM scheduling_run_control",Long.class));
    }
    @Test void runControlAuditAndExpiryRollbackLedger()throws Exception {
        enableRunControl();var service=runControl(record->{throw new IllegalStateException("mutation audit unavailable");});assertThrows(IllegalStateException.class,()->service.command(801,901,"pause",controlInput("0")));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_run_control",Integer.class));
        var expired=runControl(record->clock.advance());assertThrows(IllegalStateException.class,()->expired.command(801,901,"pause",controlInput("0")));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_run_control",Integer.class));
    }
    @Test void runControlCannotResumeActiveOrInheritedWorkAndDoesNotClaimDrainCompletion()throws Exception {
        enableRunControl();jdbc.update("INSERT INTO scheduling_task_instance VALUES(951,901,21,TRUE,'TASK','RUNNING',1)");var service=runControl(record->{});var result=service.command(801,901,"pause",controlInput("0"));assertEquals("PAUSING",result.phase());assertEquals(1,result.activeExecutions());assertThrows(RuntimeException.class,()->service.command(801,901,"resume",controlInput(result.version())));
        jdbc.update("INSERT INTO scheduling_chain_run VALUES(903,803,951,21,'RUNNING')");var child=service.command(803,903,"pause",controlInput("0"));assertTrue(child.inheritedPause());assertThrows(RuntimeException.class,()->service.command(803,903,"resume",controlInput(child.version())));
    }
    @Test void runControlObjectDenyAndDurableAuditAreMandatory()throws Exception {
        enableRunControl();var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());rules.add(new PolicyModel.Policy("deny-run-pause",new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),"scheduling:run-control:pause","scheduling-run-control",PolicyModel.Effect.DENY,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("chainId"))),new PolicyModel.Text("801")),Set.of()));policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->runControl(record->{}).command(801,901,"pause",controlInput("0")));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_run_control",Integer.class));
        policies.bootstrapIsolatedValidation(active.epoch()+1,new PolicyRelease(active.epoch()+2,active.policies(),active.platformConstraints()),"fixture-publisher");var mapper=new tools.jackson.databind.ObjectMapper();
        var service=runControl(record->transactionalAudit.logChainRunControlMutation(record.tenantId(),record.actorId(),record.action(),mapper.writeValueAsString(record),record.replay()));service.command(801,901,"pause",controlInput("0"));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE module='scheduling-run-control' AND actor_user_id=70007 AND tenant_id=21",Integer.class));
    }
    @Test void runControlCarrierMigrationUsesIndependentActionsAndNoGrants()throws Exception {
        menuCarrierMigration(false);jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(NULL,'PLATFORM','/scheduling/chain/{chainId}/run/{runId}/control','POST',1)");int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);
        for(int i=0;i<2;i++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/365-pbac-run-control.yaml");migration.afterPropertiesSet();}
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri='/scheduling/chain/{chainId}/run/{runId}/control' AND method='POST'",Integer.class));
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id JOIN permission p ON p.id=r.permission_id WHERE e.tenant_id=21 AND p.permission_code LIKE 'scheduling:run-control:%'",Integer.class));assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }

    @Test void runControlPlatformAuthorityCannotCrossIntoTenantRuns()throws Exception {
        enableRunControl();jdbc.update("INSERT INTO scheduling_chain_run VALUES(904,804,NULL,NULL,'RUNNING')");var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());int permission=293;
        for(String verb:List.of("read","pause","resume")){String action=((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((true)) + "|" + String.valueOf((verb))){case "false|resume" -> Set.of("scheduling.run-control.resume"); case "false|read" -> Set.of("scheduling.run-control.read"); case "false|pause" -> Set.of("scheduling.run-control.pause"); case "true|resume" -> Set.of("platform.scheduling.run-control.resume"); case "true|read" -> Set.of("platform.scheduling.run-control.read"); case "true|pause" -> Set.of("platform.scheduling.run-control.pause"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(?,?,TRUE,0)",permission,action);jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(1,?,0)",permission++);rules.add(new PolicyModel.Policy("platform-run-control-"+verb,new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),action,"scheduling-run-control",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));}
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");login();var service=runControl(record->{});assertEquals("NONE",service.readPlatform(804,904).phase());var pause=service.commandPlatform(804,904,"pause",controlInput("0"));assertEquals("RESUMED",service.commandPlatform(804,904,"resume",controlInput(pause.version())).phase());assertThrows(RuntimeException.class,()->service.readPlatform(801,901));assertEquals(7L,jdbc.queryForObject("SELECT actor_user_id FROM scheduling_run_control ORDER BY id LIMIT 1",Long.class));
        assertThrows(RuntimeException.class,()->service.read(804,904));
        assertThrows(RuntimeException.class,()->service.commandPlatform(804,904,"pause",controlInput("0")));
        jdbc.update("DELETE FROM role_permission WHERE permission_id=294");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.commandPlatform(804,904,"pause",controlInput("2")));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_run_control",Integer.class));

    }

    @Test void runControlRechecksPolicyAndRevocationOnReplay()throws Exception {
        enableRunControl();var service=runControl(record->{});var input=controlInput("0");service.command(801,901,"pause",input);jdbc.update("DELETE FROM role_permission WHERE permission_id=291");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.command(801,901,"pause",input));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_run_control",Integer.class));
    }

    @Test void tenantMembershipBatchMigrationRetiresGlobalUserLifecycleWithoutGranting()throws Exception{
        menuCarrierMigration(false);
        for(String scope:List.of("PLATFORM","TENANT"))for(String path:List.of("/sys/users/{id}","/sys/users/batch/enable","/sys/users/batch/disable","/sys/users/batch/delete"))jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(?,?,?,?,1)",scope.equals("PLATFORM")?null:21L,scope,path,path.equals("/sys/users/{id}")?"DELETE":"POST");
        jdbc.update("INSERT INTO api_endpoint_permission_requirement(api_endpoint_id,requirement_group,permission_id) SELECT id,0,1 FROM api_endpoint WHERE uri LIKE '/sys/users/%'");
        int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);
        for(int i=0;i<2;i++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/363-pbac-membership-batch-retire-global-user-lifecycle.yaml");migration.afterPropertiesSet();}
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri LIKE '/sys/users/%'",Integer.class));
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id JOIN permission p ON p.id=r.permission_id AND p.tenant_id=e.tenant_id WHERE e.tenant_id=21 AND e.uri LIKE '/sys/tenant-memberships/batch/%' AND p.permission_code LIKE 'identity:membership:%'",Integer.class));assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }
    @Test void tenantMembershipBatchHttpRequiresExplicitStringSelections()throws Exception{
        enableMembershipLifecycle();var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new com.tiny.platform.application.controller.user.TenantMembershipController(membershipLifecycle(mock(RoleConstraintService.class),record->{}),membershipQueries(decisions::add))).build();
        for(String body:List.of("{}","{\"members\":[]}","{\"members\":[{\"membershipId\":70010,\"expectedRevision\":\"0\"}]}","{\"members\":[{\"membershipId\":\"70010\",\"expectedRevision\":\"0\",\"enabled\":true}]}"))mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/sys/tenant-memberships/batch/suspend").contentType("application/json").content(body)).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/sys/tenant-memberships/batch/suspend").contentType("application/json").content("{\"members\":[{\"membershipId\":\"70010\",\"expectedRevision\":\"0\"},{\"membershipId\":\"70012\",\"expectedRevision\":\"0\"}]}")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$[0].status").value("SUSPENDED")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$[1].revision").value("1"));
    }
    @Test void tenantMembershipBatchIsAtomicForStaleRevisionAuditFailureAndQuota()throws Exception{
        enableMembershipLifecycle();var service=membershipLifecycle(mock(RoleConstraintService.class),record->{});
        var selections=List.of(new com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantMembershipOperations.Selection("70010","0"),new com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantMembershipOperations.Selection("70012","1"));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.changeMany("suspend",selections));assertEquals("ACTIVE",service.read(70010).status());
        var valid=List.of(selections.getFirst(),new com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantMembershipOperations.Selection("70012","0"));
        var failing=membershipLifecycle(mock(RoleConstraintService.class),record->{if(record.after().userId().equals("70012"))throw new IllegalStateException("second audit unavailable");});
        assertThrows(IllegalStateException.class,()->failing.changeMany("suspend",valid));assertEquals("0",service.read(70010).revision());
        assertEquals(2,service.changeMany("suspend",valid).size());jdbc.update("UPDATE tenant SET max_users=3 WHERE id=21");
        var resume=valid.stream().map(value->new com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantMembershipOperations.Selection(value.membershipId(),"1")).toList();
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.changeMany("resume",resume));assertEquals("SUSPENDED",service.read(70010).status());assertEquals("SUSPENDED",service.read(70012).status());
        jdbc.update("UPDATE tenant SET max_users=4 WHERE id=21");assertEquals(2,service.changeMany("resume",resume).size());
    }
    @Test void tenantMembershipBatchRejectsDuplicateSelfAndOuterTransactions()throws Exception{
        enableMembershipLifecycle();var service=membershipLifecycle(mock(RoleConstraintService.class),record->{});
        var selected=new com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantMembershipOperations.Selection("70010","0");
        assertThrows(IllegalArgumentException.class,()->service.changeMany("suspend",List.of(selected,selected)));assertThrows(IllegalArgumentException.class,()->service.changeMany("suspend",List.of()));
        assertThrows(IllegalStateException.class,()->transactions.execute(tx->service.changeMany("suspend",List.of(selected))));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.changeMany("remove",List.of(selected,new com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantMembershipOperations.Selection("70007","0"))));
        assertEquals("ACTIVE",service.read(70010).status());
    }
    @Test void tenantMembershipLifecycleNeverChangesGlobalIdentityOrOtherTenant()throws Exception{
        enableMembershipLifecycle();jdbc.update("INSERT INTO tenant_user(id,user_id,tenant_id,status,joined_at) VALUES(80010,70010,22,'ACTIVE','2000-01-01')");
        var constraints=mock(RoleConstraintService.class);var service=membershipLifecycle(constraints,record->{});
        assertEquals("0",service.read(70010).revision());assertEquals("SUSPENDED",service.change(70010,"suspend","0").status());
        assertTrue(jdbc.queryForObject("SELECT enabled FROM `user` WHERE id=70010",Boolean.class));assertEquals("ACTIVE",jdbc.queryForObject("SELECT status FROM tenant_user WHERE id=80010",String.class));
        assertEquals("2",service.change(70010,"resume","1").revision());
        verify(constraints).validateCurrentAssignments(eq("USER"),eq(70010L),eq(21L),eq("TENANT"),eq(21L),eq(List.of(70002L)),any());
        assertEquals("LEFT",service.change(70010,"remove","2").status());assertNotNull(jdbc.queryForObject("SELECT left_at FROM tenant_user WHERE id=70010",java.sql.Timestamp.class));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.change(70010,"resume","3"));
    }
    @Test void tenantMembershipLifecycleRejectsStaleForeignSelfAndRevokedCommands()throws Exception{
        enableMembershipLifecycle();var service=membershipLifecycle(mock(RoleConstraintService.class),record->{});
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.change(70007,"suspend","0"));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.change(70010,"suspend","1"));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.read(999));
        TenantContext.setActiveScopeId(22L);assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.read(70010));memberContext();
        jdbc.update("DELETE FROM role_permission WHERE permission_id=286");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.change(70010,"suspend","0"));
        assertEquals("ACTIVE",service.read(70010).status());assertThrows(IllegalArgumentException.class,()->service.change(70010,"suspend","00"));
    }
    @Test void tenantMembershipLifecycleRollsBackAuditFailureAndRejectsOuterTransaction()throws Exception{
        enableMembershipLifecycle();var service=membershipLifecycle(mock(RoleConstraintService.class),record->{throw new IllegalStateException("audit unavailable");});
        assertThrows(IllegalStateException.class,()->service.change(70010,"suspend","0"));
        assertEquals("ACTIVE",service.read(70010).status());assertEquals("0",service.read(70010).revision());
        assertThrows(IllegalStateException.class,()->transactions.execute(tx->service.read(70010)));
    }
    @Test void tenantMembershipLifecycleResumeChecksQuotaIdentityAndRoleConstraints()throws Exception{
        enableMembershipLifecycle();var constraints=mock(RoleConstraintService.class);var service=membershipLifecycle(constraints,record->{});service.change(70010,"suspend","0");
        jdbc.update("UPDATE tenant SET max_users=NULL WHERE id=21");assertEquals("ACTIVE",service.change(70010,"resume","1").status());
        service.change(70010,"suspend","2");
        jdbc.update("UPDATE tenant SET max_users=-1 WHERE id=21");assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,()->service.change(70010,"resume","3"));
        jdbc.update("UPDATE tenant SET max_users=0 WHERE id=21");assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,()->service.change(70010,"resume","3"));
        assertEquals("SUSPENDED",service.read(70010).status());assertEquals("3",service.read(70010).revision());
        jdbc.update("UPDATE tenant SET max_users=3 WHERE id=21");assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,()->service.change(70010,"resume","3"));
        jdbc.update("UPDATE tenant SET max_users=4 WHERE id=21");jdbc.update("UPDATE `user` SET enabled=FALSE WHERE id=70010");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.change(70010,"resume","3"));
        jdbc.update("UPDATE `user` SET enabled=TRUE WHERE id=70010");doThrow(new IllegalStateException("role invariant")).when(constraints).validateCurrentAssignments(any(),any(),any(),any(),any(),any(),any());
        assertThrows(IllegalStateException.class,()->service.change(70010,"resume","3"));assertEquals("SUSPENDED",service.read(70010).status());assertEquals("3",service.read(70010).revision());
    }
    @Test void tenantMembershipLifecycleUsesRealRoleInvariantsOnResume()throws Exception{
        enableMembershipLifecycle();var service=membershipLifecycle(realRoleConstraints(),record->{});service.change(70010,"suspend","0");
        jdbc.update("INSERT INTO role_prerequisite(tenant_id,role_id,required_role_id,created_at,updated_at) VALUES(21,70002,70001,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,()->service.change(70010,"resume","1"));
        assertEquals("SUSPENDED",service.read(70010).status());assertEquals("1",service.read(70010).revision());
        jdbc.update("DELETE FROM role_prerequisite WHERE tenant_id=21");assertEquals("ACTIVE",service.change(70010,"resume","1").status());
    }
    @Test void tenantMembershipLifecycleExpiryAndFinalPolicyRejectBeforeCommit()throws Exception{
        enableMembershipLifecycle();var service=membershipLifecycle(mock(RoleConstraintService.class),record->clock.advance());
        assertThrows(IllegalStateException.class,()->service.change(70010,"suspend","0"));assertEquals("ACTIVE",jdbc.queryForObject("SELECT status FROM tenant_user WHERE id=70010",String.class));
        assertEquals(0L,jdbc.queryForObject("SELECT revision FROM tenant_user WHERE id=70010",Long.class));
    }

    private void enableRoleMembers(boolean shared) {
        if(!shared) {
            jdbc.execute("CREATE TABLE tenant (id BIGINT PRIMARY KEY,enabled BOOLEAN,lifecycle_status VARCHAR(16),expires_at DATETIME) ENGINE=InnoDB");
            jdbc.execute("CREATE TABLE tenant_user (id BIGINT PRIMARY KEY,user_id BIGINT,tenant_id BIGINT,status VARCHAR(16),joined_at DATETIME,left_at DATETIME,INDEX idx_tenant_user_tenant_status(tenant_id,status),UNIQUE KEY uk_tenant_user_tenant_user(tenant_id,user_id)) ENGINE=InnoDB");
            jdbc.update("INSERT INTO tenant VALUES (21,TRUE,'ACTIVE',NULL)");
        }
        for(long id:List.of(70007L,70008L,70010L,70012L)) {
            jdbc.update("INSERT INTO `user` (id,user_code,username,enabled,account_non_expired,account_non_locked,credentials_non_expired,failed_login_count,builtin) VALUES (?,?,?,TRUE,TRUE,TRUE,TRUE,0,FALSE)",id,"member_"+id,"member_"+id);
            jdbc.update("INSERT INTO tenant_user VALUES (?,?,21,'ACTIVE','2000-01-01',NULL)",id,id);
        }
        jdbc.update("INSERT INTO role (id,tenant_id,role_level,code,name,enabled,builtin,risk_level,approval_mode,created_at) VALUES (70001,21,'TENANT','MEMBER_MANAGER','Manager',TRUE,FALSE,'NORMAL','NONE','2000-01-01'),(70002,21,'TENANT','MEMBER_TARGET','Target',TRUE,FALSE,'NORMAL','NONE','2000-01-01')");
        jdbc.update("INSERT INTO role_assignment (id,principal_type,principal_id,role_id,tenant_id,scope_type,scope_id,status,start_time,end_time,granted_at,updated_at) VALUES (70001,'USER',70007,70001,21,'TENANT',21,'ACTIVE','2000-01-01','2099-01-01','2000-01-01','2000-01-01'),(71001,'USER',70010,70002,21,'TENANT',21,'ACTIVE','2000-01-01','2099-01-01','2000-01-01','2000-01-01'),(71002,'USER',70008,70002,21,'TENANT',21,'ACTIVE','2090-01-01','2099-01-01','2000-01-01','2000-01-01')");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        var actions=List.of("access:role:members:read","access:role:members:change","access:role:members:grant","access:role:members:revoke");
        for(int i=0;i<4;i++) {
            jdbc.update("INSERT INTO permission (id,permission_code,enabled,normalized_tenant_id) VALUES (?,?,TRUE,21)",48+i,actions.get(i));
            if(shared) {jdbc.update("UPDATE permission SET tenant_id=21 WHERE id=?",48+i);jdbc.update("INSERT INTO role_permission (role_id,permission_id,tenant_id) VALUES (70001,?,21)",48+i);}
            else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (70001,?,21)",48+i);
            PolicyModel.Condition condition=new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new PolicyModel.Text("70002"));
            if(i!=1)condition=new PolicyModel.All(List.of(condition,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")),new PolicyModel.Text(i==2?"70012":"70010"))));
            rules.add(new PolicyModel.Policy("members-"+i,new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),actions.get(i),i==1?"role-member-command":"role-member",PolicyModel.Effect.ALLOW,condition,Set.of()));
        }
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
        memberContext();
    }
    private void memberContext() {
        var principal=new SecurityUser(70007L,21L,"member_70007","",List.of(),true,true,true,true);
        SecurityContextHolder.getContext().setAuthentication(org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(principal,null,List.of()));
        TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveTenantId(21L);TenantContext.setActiveScopeId(21L);
        fixtureLoginCredential();
    }
    private com.tiny.platform.infrastructure.auth.role.pbac.JdbcRoleMemberQueries memberQueries() {
        return new com.tiny.platform.infrastructure.auth.role.pbac.JdbcRoleMemberQueries(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),decisions::add);
    }
    private com.tiny.platform.infrastructure.auth.role.pbac.JdbcRoleMemberChanges memberChanges(RoleConstraintService constraints,java.util.function.Consumer<com.tiny.platform.infrastructure.auth.role.pbac.JdbcRoleMemberChanges.Mutation> mutations) {
        return new com.tiny.platform.infrastructure.auth.role.pbac.JdbcRoleMemberChanges(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),constraints,decisions::add,mutations);
    }
    private RoleConstraintService realRoleConstraints() {
        var repositories=new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(factory.getObject()));
        return new com.tiny.platform.infrastructure.auth.role.service.RoleConstraintServiceImpl(
            repositories.getRepository(com.tiny.platform.infrastructure.auth.role.repository.RoleHierarchyRepository.class),
            repositories.getRepository(com.tiny.platform.infrastructure.auth.role.repository.RoleMutexRepository.class),
            mock(com.tiny.platform.infrastructure.auth.role.service.RoleConstraintViolationLogWriteService.class),
            repositories.getRepository(com.tiny.platform.infrastructure.auth.role.repository.RolePrerequisiteRepository.class),
            repositories.getRepository(com.tiny.platform.infrastructure.auth.role.repository.RoleCardinalityRepository.class),
            assignments,repositories.getRepository(RoleRepository.class),new com.tiny.platform.infrastructure.auth.role.service.JdbcRoleConstraintSnapshotReader(source));
    }
    private com.tiny.platform.identityaccess.application.dto.role.RoleMemberDelta memberDelta() {
        return new com.tiny.platform.identityaccess.application.dto.role.RoleMemberDelta(List.of(70012L),List.of(71001L));
    }
    @Test void roleMemberRealCardinalityRejectsOverfillAndAllowsAtomicReplacement() {
        enableRoleMembers(false);
        var repositories=new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(factory.getObject()));
        var constraints=new com.tiny.platform.infrastructure.auth.role.service.RoleConstraintServiceImpl(
            repositories.getRepository(com.tiny.platform.infrastructure.auth.role.repository.RoleHierarchyRepository.class),
            repositories.getRepository(com.tiny.platform.infrastructure.auth.role.repository.RoleMutexRepository.class),
            mock(com.tiny.platform.infrastructure.auth.role.service.RoleConstraintViolationLogWriteService.class),
            repositories.getRepository(com.tiny.platform.infrastructure.auth.role.repository.RolePrerequisiteRepository.class),
            repositories.getRepository(com.tiny.platform.infrastructure.auth.role.repository.RoleCardinalityRepository.class),
            assignments,repositories.getRepository(RoleRepository.class),new com.tiny.platform.infrastructure.auth.role.service.JdbcRoleConstraintSnapshotReader(source));
        jdbc.update("INSERT INTO role_cardinality (tenant_id,role_id,scope_type,max_assignments,created_at,updated_at) VALUES (21,70002,'TENANT',1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        var changes=memberChanges(constraints,record->{});
        assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,()->changes.change(70002,
            new com.tiny.platform.identityaccess.application.dto.role.RoleMemberDelta(List.of(70012L),List.of())));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE principal_id=70012",Integer.class));
        changes.change(70002,memberDelta());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE id=71001",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE principal_id=70012",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE id=71002",Integer.class));
    }
    @Test void roleMemberReadAndCandidatesFilterBeforeLimitWithIndependentAuthority() {
        enableRoleMembers(false);var queries=memberQueries();
        assertEquals(List.of(71001L),queries.visibleMembers(70002).stream().map(com.tiny.platform.identityaccess.application.service.RoleMemberQueries.Member::assignmentId).toList());
        assertEquals(List.of(70012L),queries.candidates(70002,null,1).stream().map(com.tiny.platform.identityaccess.application.service.RoleMemberQueries.Candidate::userId).toList());
        assertTrue(queries.candidates(70002,"unknown",100).isEmpty());
        writer.update("DELETE FROM role_permission WHERE role_id=70001 AND permission_id=48");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.visibleMembers(70002));
        assertEquals(1,queries.candidates(70002,null,100).size());
        writer.update("UPDATE tenant_user SET status='LEFT' WHERE user_id=70007");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.candidates(70002,null,100));
    }
    @Test void roleMemberDeltaPreservesHiddenFutureSourcesAndChecksMandatoryInvariants() {
        enableRoleMembers(false);var constraints=mock(RoleConstraintService.class);
        var hidden=jdbc.queryForMap("SELECT * FROM role_assignment WHERE id=71002");
        var mutations=new ArrayList<com.tiny.platform.infrastructure.auth.role.pbac.JdbcRoleMemberChanges.Mutation>();
        memberChanges(constraints,mutations::add).change(70002,memberDelta());
        assertEquals(hidden,jdbc.queryForMap("SELECT * FROM role_assignment WHERE id=71002"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE id=71001",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE role_id=70002 AND principal_id=70012",Integer.class));
        verify(constraints).validateCurrentAssignments(eq("USER"),eq(70010L),eq(21L),eq("TENANT"),eq(21L),eq(List.of()),any());
        verify(constraints).validateCurrentAssignments(eq("USER"),eq(70012L),eq(21L),eq("TENANT"),eq(21L),eq(List.of(70002L)),any());
        assertEquals(1,mutations.size());
    }
    @Test void roleMemberDeniedGrantCannotPartiallyRevokeOrRewriteExistingSources() {
        enableRoleMembers(false);var changes=memberChanges(mock(RoleConstraintService.class),record->{});
        writer.update("DELETE FROM role_permission WHERE role_id=70001 AND permission_id=50");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->changes.change(70002,memberDelta()));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE id=71001",Integer.class));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->changes.change(70002,new com.tiny.platform.identityaccess.application.dto.role.RoleMemberDelta(List.of(),List.of(1L))));
        assertThrows(IllegalStateException.class,()->transactions.executeWithoutResult(tx->changes.change(70002,memberDelta())));
    }
    @Test void roleMemberConstraintAuditAndExpiryFailuresRollBackEveryChange() {
        enableRoleMembers(false);var constraints=mock(RoleConstraintService.class);
        org.mockito.Mockito.doThrow(new IllegalStateException("constraint rejected")).when(constraints).validateCurrentAssignments(any(),eq(70012L),any(),any(),any(),any(),any());
        assertThrows(IllegalStateException.class,()->memberChanges(constraints,record->{}).change(70002,memberDelta()));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE id=71001",Integer.class));
        assertThrows(IllegalStateException.class,()->memberChanges(mock(RoleConstraintService.class),record->{throw new IllegalStateException("audit failed");}).change(70002,memberDelta()));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE id=71001",Integer.class));
        assertThrows(RuntimeException.class,()->memberChanges(mock(RoleConstraintService.class),record->clock.advance()).change(70002,memberDelta()));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE id=71001",Integer.class));
    }
    @Test void roleMemberRecentProofAndMutationAuditUseTheSameCommitBoundary() {
        enableRoleMembers(false);var active=transactions.execute(tx->policies.readActiveForExecution());var constraints=new ArrayList<>(active.platformConstraints());
        constraints.add(new PolicyModel.PlatformConstraint("member-totp","access:role:members:grant","role-member",new PolicyModel.Not(new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text("RECENT")))));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,active.policies(),constraints),"fixture-publisher");
        java.util.function.Consumer<com.tiny.platform.infrastructure.auth.role.pbac.JdbcRoleMemberChanges.Mutation> write=record->transactionalAudit.logRoleMemberMutation(record.tenant(),record.role(),"access:role:members:change",new tools.jackson.databind.ObjectMapper().writeValueAsString(record));
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->memberChanges(mock(RoleConstraintService.class),write).change(70002,memberDelta()));
        verifiedTotpAt(clock.instant().minusMillis(299500));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->memberChanges(mock(RoleConstraintService.class),record->{write.accept(record);clock.advanceMillis(500);}).change(70002,memberDelta()));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE module='role-member' AND event_type='PBAC_MUTATION'",Integer.class));
        verifiedTotpAt(clock.instant());memberChanges(mock(RoleConstraintService.class),write).change(70002,memberDelta());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE tenant_id=21 AND module='role-member' AND event_type='PBAC_MUTATION'",Integer.class));
    }
    @Test void roleMemberHttpRejectsReplacementAndScopeForgeryAndRechecksSource() throws Exception {
        enableRoleMembers(false);
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new com.tiny.platform.application.controller.role.RoleMemberController(memberQueries(),memberChanges(mock(RoleConstraintService.class),record->{})))
            .setControllerAdvice(new com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler(),new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/sys/roles/70002/members")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/sys/roles/70002/members").param("scopeType","ORG")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/sys/roles/70002/users")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/sys/roles/70002/members").contentType(org.springframework.http.MediaType.APPLICATION_JSON).content("{\"addUserIds\":[70012],\"removeAssignmentIds\":[71001],\"userIds\":[]}"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        writer.update("UPDATE role_assignment SET status='REVOKED' WHERE id=70001");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/sys/roles/70002/members").contentType(org.springframework.http.MediaType.APPLICATION_JSON).content("{\"addUserIds\":[70012],\"removeAssignmentIds\":[71001]}"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
    }
    private void enableUserRoles() {enableUserRoles(false);}
    private void enableUserRoles(boolean shared) {
        if(!shared)enableRoleMembers(false);
        jdbc.update("INSERT INTO role (id,tenant_id,role_level,code,name,enabled,builtin,risk_level,approval_mode,created_at) VALUES (70003,21,'TENANT','FUTURE_ROLE','Future',TRUE,FALSE,'NORMAL','NONE','2000-01-01'),(70004,21,'TENANT','NEW_ROLE','New',TRUE,FALSE,'NORMAL','NONE','2000-01-01')");
        jdbc.update("INSERT INTO role_assignment (id,principal_type,principal_id,role_id,tenant_id,scope_type,scope_id,status,start_time,end_time,granted_at,updated_at) VALUES (71003,'USER',70010,70003,21,'TENANT',21,'ACTIVE','2090-01-01','2099-01-01','2000-01-01','2000-01-01')");
        if(shared) {
            jdbc.update("INSERT INTO permission (id,permission_code,enabled,tenant_id) VALUES (53,'access:user:roles:change',TRUE,21)");
            jdbc.update("INSERT INTO role_permission (role_id,permission_id,tenant_id) VALUES (70001,53,21)");
        } else {jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES (53,'access:user:roles:change',TRUE,21)");jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (70001,53,21)");}
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        rules.add(new PolicyModel.Policy("user-role-command",new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),"access:user:roles:change","user-role-command",PolicyModel.Effect.ALLOW,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")),new PolicyModel.Text("70010")),Set.of()));
        rules.add(new PolicyModel.Policy("user-role-grant",new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),"access:role:members:grant","role-member",PolicyModel.Effect.ALLOW,new PolicyModel.All(List.of(new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")),new PolicyModel.Text("70010")),new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new PolicyModel.Text("70004")))),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.infrastructure.auth.role.pbac.JdbcUserRoleAssignments userRoleAssignments(RoleConstraintService constraints,java.util.function.Consumer<com.tiny.platform.infrastructure.auth.role.pbac.JdbcUserRoleAssignments.Mutation> audit) {
        return new com.tiny.platform.infrastructure.auth.role.pbac.JdbcUserRoleAssignments(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),constraints,decisions::add,audit);
    }
    private com.tiny.platform.identityaccess.application.dto.role.UserRoleDelta userRoleDelta() {return new com.tiny.platform.identityaccess.application.dto.role.UserRoleDelta(List.of(70004L),List.of(71001L));}
    @Test void userRoleQueriesFilterRelationshipBeforeLimitAndChangesPreserveInvisibleFutureAssignment() {
        enableUserRoles();var constraints=mock(RoleConstraintService.class);var port=userRoleAssignments(constraints,record->{});
        assertEquals(List.of(71001L),port.visibleAssignments(70010).stream().map(com.tiny.platform.identityaccess.application.service.UserRoleAssignments.Assignment::assignmentId).toList());
        assertEquals(List.of(70004L),port.candidates(70010,null,1).stream().map(com.tiny.platform.identityaccess.application.service.UserRoleAssignments.Candidate::roleId).toList());
        assertTrue(port.candidates(70010,"unknown",1).isEmpty());
        var hidden=jdbc.queryForMap("SELECT * FROM role_assignment WHERE id=71003");port.change(70010,userRoleDelta());
        assertEquals(hidden,jdbc.queryForMap("SELECT * FROM role_assignment WHERE id=71003"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE id=71001",Integer.class));
        verify(constraints).validateCurrentAssignments(eq("USER"),eq(70010L),eq(21L),eq("TENANT"),eq(21L),eq(List.of(70004L)),any());
    }
    @Test void userRolePartialDenialForeignAssignmentAndAuditFailureCannotPartiallyCommit() {
        enableUserRoles();var port=userRoleAssignments(mock(RoleConstraintService.class),record->{});
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->port.change(70010,new com.tiny.platform.identityaccess.application.dto.role.UserRoleDelta(List.of(70004L,70001L),List.of(71001L))));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->port.change(70010,new com.tiny.platform.identityaccess.application.dto.role.UserRoleDelta(List.of(),List.of(71002L))));
        assertThrows(IllegalStateException.class,()->userRoleAssignments(mock(RoleConstraintService.class),record->{throw new IllegalStateException("audit failed");}).change(70010,userRoleDelta()));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE id=71001",Integer.class));
        writer.update("UPDATE role_assignment SET status='REVOKED' WHERE id=70001");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->port.visibleAssignments(70010));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->port.change(70010,userRoleDelta()));
    }
    @Test void userRoleRecentProofAndSameTransactionAuditProtectCommit() {
        enableUserRoles();var active=transactions.execute(tx->policies.readActiveForExecution());var constraints=new ArrayList<>(active.platformConstraints());
        constraints.add(new PolicyModel.PlatformConstraint("user-role-totp","access:role:members:grant","role-member",new PolicyModel.Not(new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text("RECENT")))));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,active.policies(),constraints),"fixture-publisher");
        java.util.function.Consumer<com.tiny.platform.infrastructure.auth.role.pbac.JdbcUserRoleAssignments.Mutation> write=record->transactionalAudit.logUserRoleMutation(record.tenant(),record.user(),"access:user:roles:change",new tools.jackson.databind.ObjectMapper().writeValueAsString(record));
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->userRoleAssignments(mock(RoleConstraintService.class),write).change(70010,userRoleDelta()));
        verifiedTotpAt(clock.instant().minusMillis(299500));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->userRoleAssignments(mock(RoleConstraintService.class),record->{write.accept(record);clock.advanceMillis(500);}).change(70010,userRoleDelta()));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE module='user-role' AND event_type='PBAC_MUTATION'",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE id=71001",Integer.class));
        verifiedTotpAt(clock.instant());userRoleAssignments(mock(RoleConstraintService.class),write).change(70010,userRoleDelta());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE module='user-role' AND event_type='PBAC_MUTATION' AND tenant_id=21",Integer.class));
    }
    @Test void userRoleHttpRejectsOldReplacementAndForeignScopeAndRechecksRevocation() throws Exception {
        enableUserRoles();var port=userRoleAssignments(mock(RoleConstraintService.class),record->{});
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new com.tiny.platform.application.controller.role.UserRoleAssignmentController(port))
            .setControllerAdvice(new com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler(),new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/sys/users/70010/role-assignments")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/sys/users/70010/roles")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/sys/users/70010/role-assignments").param("scopeType","ORG")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/sys/users/70010/role-assignments").contentType(org.springframework.http.MediaType.APPLICATION_JSON).content("{\"addRoleIds\":[70004],\"removeAssignmentIds\":[71001],\"roleIds\":[]}"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        writer.update("UPDATE role_assignment SET status='REVOKED' WHERE id=70001");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/sys/users/70010/role-assignments").contentType(org.springframework.http.MediaType.APPLICATION_JSON).content("{\"addRoleIds\":[70004],\"removeAssignmentIds\":[71001]}"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
    }
    private void enableConstraintChanges(boolean tenantScope) {
        var keys=new SpringLiquibase();keys.setDataSource(source);keys.setChangeLog("classpath:db/changelog/159-platform-role-constraints-normalized-tenant-unique.yaml");
        try {keys.afterPropertiesSet();} catch(Exception failure){throw new IllegalStateException(failure);}
        if(tenantScope)enableRoleMembers(false);
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,normalized_tenant_id) VALUES (56,'access:role-constraint:update',TRUE,?)",tenantScope?21:0);
        jdbc.update("INSERT INTO role_permission (role_id,permission_id,normalized_tenant_id) VALUES (?,56,?)",tenantScope?70001:1,tenantScope?21:0);
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        rules.add(new PolicyModel.Policy("constraint-change",new PolicyModel.Scope(tenantScope?PolicyModel.ScopeKind.TENANT:PolicyModel.ScopeKind.PLATFORM,tenantScope?"21":"platform"),
            "access:role-constraint:update","role-constraint",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.infrastructure.auth.role.service.RoleConstraintRuleAdminService constraintChanges(java.util.function.Consumer<com.tiny.platform.infrastructure.auth.role.service.RoleConstraintMutationPolicy.Mutation> audit) {
        var repositories=new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(factory.getObject()));
        return new com.tiny.platform.infrastructure.auth.role.service.RoleConstraintRuleAdminService(
            repositories.getRepository(com.tiny.platform.infrastructure.auth.role.repository.RoleHierarchyRepository.class),
            repositories.getRepository(com.tiny.platform.infrastructure.auth.role.repository.RoleMutexRepository.class),
            repositories.getRepository(com.tiny.platform.infrastructure.auth.role.repository.RoleCardinalityRepository.class),
            repositories.getRepository(com.tiny.platform.infrastructure.auth.role.repository.RolePrerequisiteRepository.class),
            repositories.getRepository(com.tiny.platform.infrastructure.auth.role.repository.RoleRepository.class),
            new com.tiny.platform.infrastructure.auth.role.service.RoleConstraintMutationPolicy(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),decisions::add,audit));
    }
    @Test void constraintMutationsAuthorizeAllFamiliesAndRevokedSourcesCannotWrite() {
        enableConstraintChanges(false);var events=new ArrayList<com.tiny.platform.infrastructure.auth.role.service.RoleConstraintMutationPolicy.Mutation>();var admin=constraintChanges(events::add);
        admin.upsertPlatformRoleHierarchyEdge(2L,1L);admin.upsertPlatformRoleMutex(2L,1L);
        admin.upsertPlatformRolePrerequisite(2L,1L);admin.upsertPlatformRoleCardinality(2L,"PLATFORM",3);
        assertEquals(4,events.size());
        assertEquals(1L,jdbc.queryForObject("SELECT left_role_id FROM role_mutex",Long.class));
        admin.deletePlatformRoleHierarchyEdge(2L,1L);admin.deletePlatformRoleMutex(1L,2L);
        admin.deletePlatformRolePrerequisite(2L,1L);admin.deletePlatformRoleCardinality(2L,"PLATFORM");
        assertEquals(8,events.size());assertTrue(events.getLast().existed());assertEquals(3,events.getLast().previousMax());
        for(String table:List.of("role_hierarchy","role_mutex","role_prerequisite","role_cardinality"))assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM "+table,Integer.class));
        writer.update("DELETE FROM role_permission WHERE permission_id=56");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->admin.upsertPlatformRoleCardinality(2L,"PLATFORM",9));
    }
    @Test void constraintMutationPoliciesSeeBeforeAndProposedLimitsAndRollbackAuditFailure() {
        enableConstraintChanges(false);var admin=constraintChanges(record->{});admin.upsertPlatformRoleCardinality(2L,"PLATFORM",3);
        assertThrows(IllegalStateException.class,()->constraintChanges(record->{throw new IllegalStateException("audit failed");}).upsertPlatformRoleCardinality(2L,"PLATFORM",4));
        assertEquals(3,jdbc.queryForObject("SELECT max_assignments FROM role_cardinality",Integer.class));
        var active=transactions.execute(tx->policies.readActiveForExecution());var constraints=new ArrayList<>(active.platformConstraints());
        constraints.add(new PolicyModel.PlatformConstraint("deny-limit-increase","access:role-constraint:update","role-constraint",new PolicyModel.All(List.of(
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"maxAssignments")),new PolicyModel.IntegerValue(3)),
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedMaxAssignments")),new PolicyModel.IntegerValue(4))))));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,active.policies(),constraints),"fixture-publisher");
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->admin.upsertPlatformRoleCardinality(2L,"PLATFORM",4));
        assertEquals(3,jdbc.queryForObject("SELECT max_assignments FROM role_cardinality",Integer.class));
        assertThrows(IllegalStateException.class,()->transactions.executeWithoutResult(tx->admin.deletePlatformRoleCardinality(2L,"PLATFORM")));
    }
    @Test void tenantConstraintMutationsRejectForeignRolesAndMembershipRevocation() {
        enableConstraintChanges(true);var admin=constraintChanges(record->{});
        admin.upsertRoleHierarchyEdge(21L,70002L,70001L);admin.upsertRoleMutex(21L,70001L,70002L);
        admin.upsertRolePrerequisite(21L,70002L,70001L);admin.upsertRoleCardinality(21L,70002L,"TENANT",3);
        assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,()->admin.upsertRoleHierarchyEdge(21L,70001L,70002L));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->admin.upsertRoleMutex(21L,70001L,1L));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->admin.deleteRoleMutex(22L,70001L,70002L));
        writer.update("UPDATE tenant_user SET status='LEFT' WHERE user_id=70007");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->admin.deleteRoleCardinality(21L,70002L,"TENANT"));
    }
    @Test void platformConstraintMutationRejectsCycleWithCurrentLockedGraph() {
        enableConstraintChanges(false);var admin=constraintChanges(record->{});admin.upsertPlatformRoleHierarchyEdge(2L,1L);
        assertThrows(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class,()->admin.upsertPlatformRoleHierarchyEdge(1L,2L));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_hierarchy",Integer.class));
    }
    @Test void constraintMutationHttpAlwaysReauthorizesAndHasNoCachedResponseBypass() throws Exception {
        enableConstraintChanges(false);
        var controller=new com.tiny.platform.application.controller.role.PlatformRoleConstraintRuleController(constraintChanges(record->{}),constraintQueries(decisions::add),violationQueries(decisions::add));
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler(),new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/platform/role-constraints/cardinality")
            .header("X-Idempotency-Key","repeat-constraint").contentType("application/json").content("{\"roleId\":2,\"scopeType\":\"PLATFORM\",\"maxAssignments\":3}"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/platform/role-constraints/cardinality").param("roleId","2").param("scopeType","PLATFORM"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNoContent());
        writer.update("DELETE FROM role_permission WHERE permission_id=56");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/platform/role-constraints/cardinality")
            .header("X-Idempotency-Key","repeat-constraint").contentType("application/json").content("{\"roleId\":2,\"scopeType\":\"PLATFORM\",\"maxAssignments\":3}"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        for(var method:controller.getClass().getDeclaredMethods())assertFalse(method.isAnnotationPresent(com.tiny.platform.infrastructure.idempotent.sdk.annotation.Idempotent.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_cardinality",Integer.class));
    }
    @Test void constraintMutationRecentProofAndAuditExpireWithOwningTransaction() {
        enableConstraintChanges(false);var active=transactions.execute(tx->policies.readActiveForExecution());var constraints=new ArrayList<>(active.platformConstraints());
        constraints.add(new PolicyModel.PlatformConstraint("constraint-totp","access:role-constraint:update","role-constraint",new PolicyModel.Not(new PolicyModel.Equal(
            (new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text("RECENT")))));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,active.policies(),constraints),"fixture-publisher");
        java.util.function.Consumer<com.tiny.platform.infrastructure.auth.role.service.RoleConstraintMutationPolicy.Mutation> audit=record->transactionalAudit.logRoleConstraintMutation(record.command().tenantId(),"access:role-constraint:update",new tools.jackson.databind.ObjectMapper().writeValueAsString(record));
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->constraintChanges(audit).upsertPlatformRoleCardinality(2L,"PLATFORM",3));
        verifiedTotpAt(clock.instant().minusMillis(299500));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->constraintChanges(record->{audit.accept(record);clock.advanceMillis(500);}).upsertPlatformRoleCardinality(2L,"PLATFORM",3));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_cardinality",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE event_type='PBAC_MUTATION'",Integer.class));
        verifiedTotpAt(clock.instant());constraintChanges(audit).upsertPlatformRoleCardinality(2L,"PLATFORM",3);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE event_type='PBAC_MUTATION'",Integer.class));
    }
    private void enableConstraintQueries(boolean tenantScope) {
        if(tenantScope)enableRoleMembers(false);
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,normalized_tenant_id) VALUES (55,'access:role-constraint:read',TRUE,?)",tenantScope?21:0);
        jdbc.update("INSERT INTO role_permission (role_id,permission_id,normalized_tenant_id) VALUES (?,55,?)",tenantScope?70001:1,tenantScope?21:0);
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        rules.add(new PolicyModel.Policy("constraint-query",new PolicyModel.Scope(tenantScope?PolicyModel.ScopeKind.TENANT:PolicyModel.ScopeKind.PLATFORM,tenantScope?"21":"platform"),
            "access:role-constraint:read","role-constraint",PolicyModel.Effect.ALLOW,
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new PolicyModel.Text(tenantScope?"70002":"2")),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
        jdbc.update("INSERT INTO role_cardinality (id,tenant_id,role_id,scope_type,max_assignments,created_at,updated_at) VALUES (82001,?,?,?,5,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",tenantScope?21:null,tenantScope?70002:2,tenantScope?"TENANT":"PLATFORM");
    }
    @Test void constraintQueriesUseNumericOrderingAndMutationsCompareProposedAgainstCurrent() {
        enableConstraintChanges(false);enableConstraintQueries(false);
        writer.update("UPDATE role_cardinality SET max_assignments=10 WHERE id=82001");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());rules.removeIf(p->p.id().equals("constraint-query"));
        rules.add(new PolicyModel.Policy("numeric-constraint-query",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),"access:role-constraint:read","role-constraint",PolicyModel.Effect.ALLOW,
            new PolicyModel.Compare((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"maxAssignments")),PolicyModel.Comparison.GT,new PolicyModel.IntegerValue(3)),Set.of()));
        var constraints=new ArrayList<>(active.platformConstraints());constraints.add(new PolicyModel.PlatformConstraint("no-limit-increase","access:role-constraint:update","role-constraint",
            new PolicyModel.CompareAttributes((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedMaxAssignments")),PolicyModel.Comparison.GT,(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"maxAssignments")))));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,constraints),"fixture-publisher");
        var rows=constraintQueries(decisions::add).cardinality(true);assertEquals(1,rows.size());assertEquals(10,rows.getFirst().getMaxAssignments());
        var admin=constraintChanges(record->{});
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->admin.upsertPlatformRoleCardinality(2L,"PLATFORM",11));
        admin.upsertPlatformRoleCardinality(2L,"PLATFORM",2);
        assertEquals(2,jdbc.queryForObject("SELECT max_assignments FROM role_cardinality WHERE role_id=2",Integer.class));
        assertTrue(constraintQueries(decisions::add).cardinality(true).isEmpty());
    }
    @Test void constraintQueriesFilterEachFamilyAndRejectRevokedSource() {
        enableConstraintQueries(false);
        jdbc.update("INSERT INTO role (id,role_level,code,name,enabled,builtin,risk_level,approval_mode,created_at) VALUES (3,'PLATFORM','EXTRA','Extra',TRUE,FALSE,'NORMAL','NONE',CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO role_hierarchy (id,child_role_id,parent_role_id,created_at,updated_at) VALUES (82001,2,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP),(82002,3,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO role_mutex (id,left_role_id,right_role_id,created_at,updated_at) VALUES (82001,2,3,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP),(82002,1,3,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO role_prerequisite (id,role_id,required_role_id,created_at,updated_at) VALUES (82001,2,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP),(82002,3,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO role_cardinality (id,role_id,scope_type,max_assignments,created_at,updated_at) VALUES (82002,1,'PLATFORM',2,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        var queries=constraintQueries(decisions::add);
        assertEquals(List.of(2L),queries.hierarchy(true).stream().map(com.tiny.platform.infrastructure.auth.role.domain.RoleHierarchy::getChildRoleId).toList());
        assertEquals(List.of(2L),queries.mutex(true).stream().map(com.tiny.platform.infrastructure.auth.role.domain.RoleMutex::getLeftRoleId).toList());
        assertEquals(List.of(2L),queries.prerequisite(true).stream().map(com.tiny.platform.infrastructure.auth.role.domain.RolePrerequisite::getRoleId).toList());
        assertEquals(List.of(2L),queries.cardinality(true).stream().map(com.tiny.platform.infrastructure.auth.role.domain.RoleCardinality::getRoleId).toList());
        writer.update("DELETE FROM role_permission WHERE permission_id=55");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.hierarchy(true));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.mutex(true));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.prerequisite(true));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.cardinality(true));
    }
    @Test void constraintQueriesRequireExactTenantAndCurrentMembership() {
        enableConstraintQueries(true);var queries=constraintQueries(decisions::add);
        jdbc.update("INSERT INTO role_cardinality (id,tenant_id,role_id,scope_type,max_assignments,created_at,updated_at) VALUES (82002,22,70002,'TENANT',2,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP),(82003,NULL,70002,'PLATFORM',2,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        assertEquals(1,queries.cardinality(false).size());assertEquals(5,queries.cardinality(false).getFirst().getMaxAssignments());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.cardinality(true));
        writer.update("UPDATE tenant_user SET status='LEFT' WHERE user_id=70007");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.cardinality(false));
    }
    @Test void constraintQueryRejectsOuterTransactionAuditFailureAndExpiry() {
        enableConstraintQueries(false);var queries=constraintQueries(decisions::add);
        assertThrows(IllegalStateException.class,()->transactions.execute(tx->queries.cardinality(true)));
        assertThrows(IllegalStateException.class,()->constraintQueries(record->{throw new IllegalStateException("audit failed");}).cardinality(true));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->constraintQueries(record->clock.advance()).cardinality(true));
    }
    @Test void constraintHttpUsesFinalPolicyWithoutOldGuard() throws Exception {
        enableConstraintQueries(false);
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new com.tiny.platform.application.controller.role.PlatformRoleConstraintRuleController(
            mock(com.tiny.platform.infrastructure.auth.role.service.RoleConstraintRuleAdminService.class),constraintQueries(decisions::add),violationQueries(decisions::add)))
            .setControllerAdvice(new com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler(),new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/platform/role-constraints/cardinality"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$[0].roleId").value(2));
        writer.update("DELETE FROM role_permission WHERE permission_id=55");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/platform/role-constraints/cardinality"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
    }
    private com.tiny.platform.infrastructure.auth.role.service.RoleConstraintReadService constraintQueries(java.util.function.Consumer<PbacExecutionService.AuditRecord> audit) {
        return new com.tiny.platform.infrastructure.auth.role.service.RoleConstraintReadService(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),audit);
    }
    private void enableViolationQueries(boolean tenantScope) {
        if(tenantScope)enableRoleMembers(false);
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,normalized_tenant_id) VALUES (54,'access:role-constraint:violations:read',TRUE,?)",tenantScope?21:0);
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (?,54,?)",tenantScope?70001:1,tenantScope?21:0);
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        rules.add(new PolicyModel.Policy("violation-query",new PolicyModel.Scope(tenantScope?PolicyModel.ScopeKind.TENANT:PolicyModel.ScopeKind.PLATFORM,tenantScope?"21":"platform"),
            "access:role-constraint:violations:read","role-constraint-violation",PolicyModel.Effect.ALLOW,
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"principalId")),new PolicyModel.Text("10")),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
        jdbc.update("INSERT INTO role_constraint_violation_log (id,tenant_id,principal_type,principal_id,scope_type,scope_id,violation_type,violation_code,created_at) VALUES (81001,NULL,'USER',10,'PLATFORM',NULL,'CARDINALITY','LIMIT','2026-01-01'),(81002,NULL,'USER',8,'PLATFORM',NULL,'MUTEX','CONFLICT','2026-01-02'),(81003,21,'USER',10,'TENANT',21,'CARDINALITY','LIMIT','2026-01-03'),(81004,22,'USER',10,'TENANT',22,'CARDINALITY','LIMIT','2026-01-04'),(81005,21,'USER',8,'TENANT',21,'MUTEX','CONFLICT','2026-01-05')");
    }
    private com.tiny.platform.infrastructure.auth.role.service.RoleConstraintViolationLogQueryService violationQueries(java.util.function.Consumer<PbacExecutionService.AuditRecord> audit) {
        return new com.tiny.platform.infrastructure.auth.role.service.RoleConstraintViolationLogQueryService(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),audit);
    }
    private org.springframework.data.domain.Page<com.tiny.platform.infrastructure.auth.role.domain.RoleConstraintViolationLog> platformViolations(com.tiny.platform.infrastructure.auth.role.service.RoleConstraintViolationLogQueryService queries) {
        return queries.queryInPlatform(null,null,null,null,null,null,null,null,org.springframework.data.domain.PageRequest.of(0,1));
    }
    @Test void violationPolicyFiltersBeforeCountAndPlatformCannotReadTenantEvidence() {
        enableViolationQueries(false);var queries=violationQueries(decisions::add);var result=platformViolations(queries);
        assertEquals(1,result.getTotalElements());assertEquals(81001L,result.getContent().getFirst().getId());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.query(21L,null,null,null,null,null,null,null,null,org.springframework.data.domain.PageRequest.of(0,1)));
        writer.update("DELETE FROM role_permission WHERE permission_id=54");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->platformViolations(queries));
    }
    @Test void violationQueryRequiresExactTenantMembershipAndRejectsCrossScope() {
        enableViolationQueries(true);var queries=violationQueries(decisions::add);
        var result=queries.query(21L,null,null,null,null,null,null,null,null,org.springframework.data.domain.PageRequest.of(0,1));
        assertEquals(1,result.getTotalElements());assertEquals(81003L,result.getContent().getFirst().getId());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->platformViolations(queries));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.query(22L,null,null,null,null,null,null,null,null,org.springframework.data.domain.PageRequest.of(0,1)));
        writer.update("UPDATE tenant_user SET status='LEFT' WHERE user_id=70007");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.query(21L,null,null,null,null,null,null,null,null,org.springframework.data.domain.PageRequest.of(0,1)));
    }
    @Test void violationQueryRejectsOuterSnapshotsAuditFailureAndExpiredSources() {
        enableViolationQueries(false);var queries=violationQueries(decisions::add);
        assertThrows(IllegalStateException.class,()->transactions.execute(tx->platformViolations(queries)));
        assertThrows(IllegalStateException.class,()->platformViolations(violationQueries(record->{throw new IllegalStateException("audit failed");})));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->platformViolations(violationQueries(record->clock.advance())));
    }
    @Test void violationHttpUsesFinalQueryPolicyAndRejectsInvalidPagination() throws Exception {
        enableViolationQueries(false);
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new com.tiny.platform.application.controller.role.PlatformRoleConstraintRuleController(
            mock(com.tiny.platform.infrastructure.auth.role.service.RoleConstraintRuleAdminService.class),constraintQueries(decisions::add),violationQueries(decisions::add)))
            .setCustomArgumentResolvers(new org.springframework.data.web.PageableHandlerMethodArgumentResolver())
            .setControllerAdvice(new com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler(),new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/platform/role-constraints/violations"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.totalElements").value(1));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/platform/role-constraints/violations").param("sort","principalId,asc"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        writer.update("DELETE FROM role_permission WHERE permission_id=54");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/platform/role-constraints/violations"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
    }
    private void enableAuthenticationQueries() { enableAuthenticationQueries(false); }
    private void enableAuthenticationQueries(boolean existingTenants) {
        if(!existingTenants) {
        jdbc.execute("CREATE TABLE tenant (id BIGINT PRIMARY KEY,enabled BOOLEAN,lifecycle_status VARCHAR(16),expires_at DATETIME) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE tenant_user (id BIGINT PRIMARY KEY,user_id BIGINT,tenant_id BIGINT,status VARCHAR(16),joined_at DATETIME,left_at DATETIME,INDEX idx_tenant_user_tenant_status(tenant_id,status)) ENGINE=InnoDB");
        jdbc.update("INSERT INTO tenant VALUES (21,TRUE,'ACTIVE',NULL),(22,TRUE,'DECOMMISSIONED',NULL)");
        }
        jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES (46,'platform:audit:authentication:read',TRUE,0),(47,'platform:audit:authentication:export',TRUE,0)");
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (1,46,0)");
        jdbc.execute("CREATE TABLE user_authentication_audit (id BIGINT PRIMARY KEY,tenant_id BIGINT,user_id BIGINT,username VARCHAR(50),event_type VARCHAR(50),success BOOLEAN,authentication_provider VARCHAR(50),authentication_factor VARCHAR(50),ip_address VARCHAR(45),user_agent LONGTEXT,session_id VARCHAR(128),token_id VARCHAR(128),tenant_resolution_code VARCHAR(64),tenant_resolution_source VARCHAR(64),created_at DATETIME) ENGINE=InnoDB");
        jdbc.update("INSERT INTO user_authentication_audit (id,tenant_id,user_id,username,event_type,success,authentication_provider,session_id,created_at) VALUES (1001,21,7,'alice','LOGIN',TRUE,'LOCAL','secret-session-1','2026-01-01'),(1002,21,7,'alice','LOGIN',FALSE,'LOCAL','secret-session-2','2026-01-02'),(1003,22,7,'alice','LOGIN',TRUE,'LOCAL','secret-session-3','2026-01-03'),(1004,NULL,7,'hidden','LOGIN',TRUE,'REMOTE','secret-session-4','2026-01-04')");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        for(String action:List.of("platform:audit:authentication:read","platform:audit:authentication:export"))rules.add(new PolicyModel.Policy("audit-"+action,new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),action,"governed-authentication-event",PolicyModel.Effect.ALLOW,
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"authenticationProvider")),new PolicyModel.Text("LOCAL")),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.infrastructure.auth.audit.pbac.JdbcAuthenticationAuditQueries authenticationQueries(java.util.function.Consumer<PbacExecutionService.AuditRecord> audit) {
        return new com.tiny.platform.infrastructure.auth.audit.pbac.JdbcAuthenticationAuditQueries(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),audit,record->{});
    }
    private com.tiny.platform.core.oauth.service.AuthenticationAuditQuery authenticationQuery(Long tenant) {
        return new com.tiny.platform.core.oauth.service.AuthenticationAuditQuery(tenant,null,null,null,null,null,null);
    }
    private void enableSelfLoginHistory(boolean tenantScope) {
        enableAuthenticationQueries();
        long normalized=tenantScope?21:0;
        jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES (52,'account:login-history:read',TRUE,?)",normalized);
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (1,52,?)",normalized);
        if(tenantScope) {
            jdbc.update("UPDATE role SET tenant_id=21,role_level='TENANT' WHERE id=1");
            jdbc.update("UPDATE role_assignment SET tenant_id=21,scope_type='TENANT',scope_id=21 WHERE id=1");
            jdbc.update("INSERT INTO tenant_user VALUES (71,7,21,'ACTIVE','2000-01-01',NULL)");
            var principal=new SecurityUser(7L,21L,"renamed-user","",List.of(),true,true,true,true);
            SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal,null,List.of()));
            TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveTenantId(21L);TenantContext.setActiveScopeId(21L);fixtureLoginCredential();
        }
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        rules.add(new PolicyModel.Policy("self-login",new PolicyModel.Scope(tenantScope?PolicyModel.ScopeKind.TENANT:PolicyModel.ScopeKind.PLATFORM,tenantScope?"21":"platform"),
            "account:login-history:read","self-login-event",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
        jdbc.update("INSERT INTO user_authentication_audit (id,tenant_id,user_id,username,event_type,success,created_at) VALUES (1005,21,8,'renamed-user','LOGIN',TRUE,'2026-01-05'),(1006,NULL,8,'pbac_7','LOGIN',TRUE,'2026-01-06'),(1007,21,7,'alice','LOGOUT',TRUE,'2026-01-07')");
    }
    @Test void selfLoginHistoryUsesStableActorAndExactTenantBeforePagination() {
        enableSelfLoginHistory(true);var queries=authenticationQueries(decisions::add);
        var result=queries.currentLoginHistory(0,1);assertEquals(2,result.total());assertEquals(1002L,result.records().getFirst().id());
        var encoded=new tools.jackson.databind.ObjectMapper().writeValueAsString(result);
        assertFalse(encoded.contains("session"));assertFalse(encoded.contains("token"));
        assertThrows(IllegalArgumentException.class,()->queries.currentLoginHistory(0,101));
        writer.update("UPDATE tenant_user SET status='LEFT' WHERE id=71");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.currentLoginHistory(0,20));
    }
    @Test void selfLoginHistoryPlatformCannotReadOwnTenantEventsOrReuseManagementPermission() {
        enableSelfLoginHistory(false);var queries=authenticationQueries(decisions::add);
        assertEquals(List.of(1004L),queries.currentLoginHistory(0,20).records().stream().map(com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries.LoginEntry::id).toList());
        writer.update("DELETE FROM role_permission WHERE permission_id=52");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.currentLoginHistory(0,20));
        assertEquals(3,queries.list(com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries.Domain.PLATFORM,authenticationQuery(null),0,20).total());
    }
    private com.tiny.platform.identityaccess.application.port.NativeAvatarCommands deniedNativeAvatarQueries(){
        var avatar=mock(com.tiny.platform.identityaccess.application.port.NativeAvatarCommands.class);
        when(avatar.readOwn()).thenThrow(new org.springframework.security.access.AccessDeniedException("Fixture has no avatar read grant"));when(avatar.hasOwnAvatar()).thenThrow(new org.springframework.security.access.AccessDeniedException("Fixture has no avatar read grant"));return avatar;
    }
    @Test void selfLoginHistoryHttpRejectsScopeForgeryAndCurrentRevocation() throws Exception {
        enableSelfLoginHistory(true);
        var controller=new com.tiny.platform.application.controller.user.UserController(mock(com.tiny.platform.infrastructure.auth.user.service.UserService.class),authenticationQueries(decisions::add),deniedNativeAvatarQueries(),mock(org.springframework.security.core.userdetails.UserDetailsService.class),mock(com.tiny.platform.core.oauth.security.AuthUserResolutionService.class),mock(com.tiny.platform.core.oauth.security.PermissionVersionService.class),mock(com.tiny.platform.identityaccess.application.port.ActiveScopeCredentialAcceptance.class),mock(com.tiny.platform.identityaccess.application.port.ScopedUserQueries.class),mock(com.tiny.platform.identityaccess.application.port.CredentialRealmVerifier.class),mock(org.springframework.security.web.context.SecurityContextRepository.class));
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller)
            .setCustomArgumentResolvers(new org.springframework.data.web.PageableHandlerMethodArgumentResolver())
            .setControllerAdvice(new com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler(),new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/sys/users/current/login-history").param("size","1"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.totalElements").value(2));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/sys/users/current/login-history").param("userId","8"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        writer.update("UPDATE role_assignment SET status='REVOKED' WHERE id=1");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/sys/users/current/login-history"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
    }
    @Test void selfLoginHistoryExpiryAndDecisionAuditFailureDoNotReturnData() {
        enableSelfLoginHistory(false);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->authenticationQueries(record->clock.advance()).currentLoginHistory(0,20));
        assertThrows(IllegalStateException.class,()->authenticationQueries(record->{throw new IllegalStateException("audit failed");}).currentLoginHistory(0,20));
    }
    @Test void authenticationQueriesFilterBeforePageSummaryAndNeverProjectSessionCredentials() {
        enableAuthenticationQueries();var queries=authenticationQueries(decisions::add);var domain=com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries.Domain.PLATFORM;
        var page=queries.list(domain,authenticationQuery(null),0,1);assertEquals(3,page.total());assertEquals(1003L,page.records().getFirst().id());
        var summary=queries.summary(domain,authenticationQuery(21L));assertEquals(2,summary.totalCount());assertEquals(1,summary.failureCount());assertEquals(1,summary.loginSuccessCount());assertEquals(1,summary.loginFailureCount());
        String encoded=new tools.jackson.databind.ObjectMapper().writeValueAsString(page);
        assertFalse(encoded.contains("secret-session"));assertFalse(encoded.contains("sessionId"));
        assertEquals(jdbc.queryForObject("SELECT SHA2('secret-session-3',256)",String.class),page.records().getFirst().sessionReference());
        writer.update("DELETE FROM role_permission WHERE permission_id=46");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.summary(domain,authenticationQuery(null)));
    }
    @Test void authenticationExportIsIndependentAndRestrictedHistoryNeedsRecentProofAndJustification() {
        enableAuthenticationQueries();var queries=authenticationQueries(decisions::add);var domain=com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries.Domain.PLATFORM;
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.export(domain,authenticationQuery(null),null,null,List::size));
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (1,47,0)");assertEquals(2,queries.<Integer>export(domain,authenticationQuery(null),null,null,List::size).intValue());
        verifiedTotpAt(clock.instant());assertEquals(2,queries.<Integer>export(domain,authenticationQuery(null),null,null,List::size).intValue());
        assertEquals(3,queries.<Integer>export(domain,authenticationQuery(null),"incident",null,List::size).intValue());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.export(domain,authenticationQuery(null),"incident",null,rows->{clock.advance();return rows.size();}));
        writer.update("DELETE FROM role_permission WHERE permission_id=47");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.export(domain,authenticationQuery(null),"incident",null,List::size));
    }
    @Test void authenticationQueriesRejectOuterSnapshotsAndUnknownOwnerLifecycle() {
        enableAuthenticationQueries();var domain=com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries.Domain.PLATFORM;
        var queries=authenticationQueries(decisions::add);
        assertThrows(IllegalStateException.class,()->transactions.execute(tx->queries.list(domain,authenticationQuery(null),0,20)));
        jdbc.update("UPDATE tenant SET lifecycle_status='UNKNOWN' WHERE id=21");assertEquals(1,queries.list(domain,authenticationQuery(null),0,20).total());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.list(com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries.Domain.TENANT,authenticationQuery(null),0,20));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->authenticationQueries(record->clock.advance()).list(domain,authenticationQuery(null),0,20));
    }
    @Test void tenantAuthenticationQueriesCannotReadAnotherTenantOrUsePlatformGovernance() {
        enableAuthenticationQueries();jdbc.update("INSERT INTO tenant_user VALUES (71,7,21,'ACTIVE','2000-01-01',NULL)");
        jdbc.update("UPDATE role SET tenant_id=21,role_level='TENANT' WHERE id=1");
        jdbc.update("UPDATE role_assignment SET tenant_id=21,scope_type='TENANT',scope_id=21 WHERE id=1");
        jdbc.update("UPDATE permission SET permission_code='audit:authentication:read',normalized_tenant_id=21 WHERE id=46");jdbc.update("UPDATE role_permission SET normalized_tenant_id=21 WHERE permission_id=46");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        rules.add(new PolicyModel.Policy("tenant-audit",new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),"audit:authentication:read","tenant-authentication-event",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
        var principal=new com.tiny.platform.core.oauth.model.SecurityUser(7L,21L,"reader","",List.of(),true,true,true,true);
        SecurityContextHolder.getContext().setAuthentication(org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(principal,null,List.of()));
        TenantContext.setActiveTenantId(21L);TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveScopeId(21L);fixtureLoginCredential();
        var queries=authenticationQueries(decisions::add);var domain=com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries.Domain.TENANT;
        assertEquals(2,queries.list(domain,authenticationQuery(null),0,20).total());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.list(domain,authenticationQuery(22L),0,20));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.list(com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries.Domain.PLATFORM,authenticationQuery(null),0,20));
        writer.update("UPDATE tenant_user SET status='LEFT' WHERE id=71");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.summary(domain,authenticationQuery(null)));
    }
    @Test void authenticationQueriesRealHttpKeepsDomainsAndExportIndependent() throws Exception {
        enableAuthenticationQueries();var queries=authenticationQueries(decisions::add);
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(
            new com.tiny.platform.application.controller.audit.PlatformAuthenticationAuditController(queries),
            new com.tiny.platform.application.controller.audit.AuthenticationAuditController(queries))
            .setCustomArgumentResolvers(new org.springframework.data.web.PageableHandlerMethodArgumentResolver())
            .setControllerAdvice(new com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler(),new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/platform/audit/authentication").param("tenantId","21"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.totalElements").value(2));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/sys/audit/authentication"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/platform/audit/authentication/export"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (1,47,0)");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/platform/audit/authentication/export"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.request().asyncNotStarted());
        writer.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=46");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/platform/audit/authentication/summary"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
    }
    @Test void authenticationExportBudgetAndAuditFailureDoNotReturnPreparedData() {
        enableAuthenticationQueries();jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (1,47,0)");
        var domain=com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries.Domain.PLATFORM;
        var guarded=new com.tiny.platform.infrastructure.auth.audit.pbac.JdbcAuthenticationAuditQueries(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),decisions::add,
            record->{assertEquals("incident",record.reason());throw new IllegalStateException("export audit unavailable");});
        assertThrows(IllegalStateException.class,()->guarded.export(domain,authenticationQuery(21L),"incident",null,List::size));
        jdbc.update("UPDATE user_authentication_audit SET user_agent=REPEAT('x',9*1024*1024) WHERE id=1001");
        assertThrows(com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries.BudgetExceeded.class,()->authenticationQueries(decisions::add).export(domain,authenticationQuery(21L),null,null,rows->{fail("Oversize data must not reach response renderer");return null;}));
    }
    private void enableAuditQueries() {
        jdbc.execute("CREATE TABLE tenant (id BIGINT PRIMARY KEY,enabled BOOLEAN,lifecycle_status VARCHAR(16),expires_at DATETIME) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE tenant_user (id BIGINT PRIMARY KEY,user_id BIGINT,tenant_id BIGINT,status VARCHAR(16),joined_at DATETIME,left_at DATETIME,INDEX idx_tenant_user_tenant_status(tenant_id,status)) ENGINE=InnoDB");
        jdbc.update("INSERT INTO tenant VALUES (21,TRUE,'ACTIVE',NULL),(22,TRUE,'DECOMMISSIONED',NULL)");
        jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES (44,'platform:audit:authorization:read',TRUE,0),(45,'platform:audit:authorization:export',TRUE,0)");
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (1,44,0)");
        jdbc.update("INSERT INTO authorization_audit_log (id,tenant_id,event_type,actor_user_id,target_user_id,module,result,event_detail,created_at) VALUES (1001,21,'FIXTURE',7,10,'visible','SUCCESS','{\"requirementGroup\":1}','2026-01-01'),(1002,21,'FIXTURE',7,10,'visible','DENIED','{\"requirementGroup\":10}','2026-01-02'),(1003,22,'FIXTURE',7,10,'visible','SUCCESS','{}','2026-01-03'),(1004,NULL,'HIDDEN',7,10,'hidden','SUCCESS','{}','2026-01-04')");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        for(String action:List.of("platform:audit:authorization:read","platform:audit:authorization:export"))rules.add(new PolicyModel.Policy("audit-"+action,new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),action,"governed-authorization-event",PolicyModel.Effect.ALLOW,
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"module")),new PolicyModel.Text("visible")),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.infrastructure.auth.audit.pbac.JdbcAuthorizationAuditQueries auditQueries(java.util.function.Consumer<PbacExecutionService.AuditRecord> audit) {
        return new com.tiny.platform.infrastructure.auth.audit.pbac.JdbcAuthorizationAuditQueries(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),audit,record->{});
    }
    private com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditQuery auditQuery(Long tenant) {
        return new com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditQuery(tenant,null,null,null,null,null,null,null,null,null,null,null);
    }
    @Test void auditQueriesFilterBeforePageCountSummaryAndExactJsonFilters() {
        enableAuditQueries();var queries=auditQueries(decisions::add);var domain=com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditQueries.Domain.PLATFORM;
        var page=queries.list(domain,auditQuery(null),0,1);assertEquals(3,page.total());assertEquals(1003L,page.records().getFirst().id());
        var summary=queries.summary(domain,auditQuery(21L));assertEquals(2,summary.totalCount());assertEquals(0,summary.decisionDenyCount());assertEquals(0,summary.decisionAllowCount());assertEquals(2,summary.otherCount());
        assertEquals(3,queries.byEvent(domain,"FIXTURE",0,20).total());assertEquals(3,queries.byUser(domain,10).size());
        var filter=new com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditQuery(null,null,null,null,null,null,null,null,1,null,null,null);
        assertEquals(List.of(1001L),queries.list(domain,filter,0,20).records().stream().map(com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditQueries.Entry::id).toList());
        writer.update("DELETE FROM role_permission WHERE permission_id=44");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.summary(domain,auditQuery(null)));
    }
    @Test void auditExportIsIndependentAndRestrictedHistoryNeedsRecentProofAndJustification() {
        enableAuditQueries();var queries=auditQueries(decisions::add);var domain=com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditQueries.Domain.PLATFORM;
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.export(domain,auditQuery(null),null,null,List::size));
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (1,45,0)");assertEquals(2,queries.<Integer>export(domain,auditQuery(null),null,null,List::size).intValue());
        verifiedTotpAt(clock.instant());assertEquals(2,queries.<Integer>export(domain,auditQuery(null),null,null,List::size).intValue());
        assertEquals(3,queries.<Integer>export(domain,auditQuery(null),"incident",null,List::size).intValue());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.export(domain,auditQuery(null),"incident",null,rows->{clock.advance();return rows.size();}));
        writer.update("DELETE FROM role_permission WHERE permission_id=45");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.export(domain,auditQuery(null),"incident",null,List::size));
    }
    @Test void auditQueriesRejectOuterSnapshotsAndUnknownOwnerLifecycle() {
        enableAuditQueries();var domain=com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditQueries.Domain.PLATFORM;
        var queries=auditQueries(decisions::add);
        assertThrows(IllegalStateException.class,()->transactions.execute(tx->queries.list(domain,auditQuery(null),0,20)));
        jdbc.update("UPDATE tenant SET lifecycle_status='UNKNOWN' WHERE id=21");assertEquals(1,queries.list(domain,auditQuery(null),0,20).total());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.list(com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditQueries.Domain.TENANT,auditQuery(null),0,20));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->auditQueries(record->clock.advance()).list(domain,auditQuery(null),0,20));
    }
    @Test void tenantAuditQueriesCannotReadAnotherTenantOrUsePlatformGovernance() {
        enableAuditQueries();jdbc.update("INSERT INTO tenant_user VALUES (71,7,21,'ACTIVE','2000-01-01',NULL)");
        jdbc.update("UPDATE role SET tenant_id=21,role_level='TENANT' WHERE id=1");
        jdbc.update("UPDATE role_assignment SET tenant_id=21,scope_type='TENANT',scope_id=21 WHERE id=1");
        jdbc.update("UPDATE permission SET permission_code='audit:authorization:read',normalized_tenant_id=21 WHERE id=44");jdbc.update("UPDATE role_permission SET normalized_tenant_id=21 WHERE permission_id=44");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        rules.add(new PolicyModel.Policy("tenant-audit",new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),"audit:authorization:read","tenant-authorization-event",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
        var principal=new com.tiny.platform.core.oauth.model.SecurityUser(7L,21L,"reader","",List.of(),true,true,true,true);
        SecurityContextHolder.getContext().setAuthentication(org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(principal,null,List.of()));
        TenantContext.setActiveTenantId(21L);TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveScopeId(21L);fixtureLoginCredential();
        var queries=auditQueries(decisions::add);var domain=com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditQueries.Domain.TENANT;
        assertEquals(2,queries.list(domain,auditQuery(null),0,20).total());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.list(domain,auditQuery(22L),0,20));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.list(com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditQueries.Domain.PLATFORM,auditQuery(null),0,20));
        writer.update("UPDATE tenant_user SET status='LEFT' WHERE id=71");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.summary(domain,auditQuery(null)));
    }
    @Test void auditQueriesRealHttpKeepsDomainsAndExportIndependent() throws Exception {
        enableAuditQueries();var queries=auditQueries(decisions::add);
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(
            new com.tiny.platform.application.controller.audit.PlatformAuthorizationAuditController(queries,auditRetention(record->{})),
            new com.tiny.platform.application.controller.audit.AuthorizationAuditController(queries,auditRetention(record->{})))
            .setCustomArgumentResolvers(new org.springframework.data.web.PageableHandlerMethodArgumentResolver())
            .setControllerAdvice(new com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler(),new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/platform/audit/authorization").param("tenantId","21"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.totalElements").value(2));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/sys/audit/authorization"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/platform/audit/authorization/export"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (1,45,0)");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/platform/audit/authorization/export"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.request().asyncNotStarted());
        writer.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=44");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/platform/audit/authorization/summary"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
    }
    @Test void auditExportBudgetAndAuditFailureDoNotReturnPreparedData() {
        enableAuditQueries();jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (1,45,0)");
        var domain=com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditQueries.Domain.PLATFORM;
        var guarded=new com.tiny.platform.infrastructure.auth.audit.pbac.JdbcAuthorizationAuditQueries(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),decisions::add,
            record->{assertEquals("incident",record.reason());throw new IllegalStateException("export audit unavailable");});
        assertThrows(IllegalStateException.class,()->guarded.export(domain,auditQuery(21L),"incident",null,List::size));
        jdbc.update("UPDATE authorization_audit_log SET event_detail=JSON_QUOTE(REPEAT('x',9*1024*1024)) WHERE id=1001");
        assertThrows(com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditQueries.BudgetExceeded.class,()->auditQueries(decisions::add).export(domain,auditQuery(21L),null,null,rows->{fail("Oversize data must not reach response renderer");return null;}));
    }
    private void enableAuditRetention() {
        jdbc.execute("CREATE INDEX idx_aal_scope_retention ON authorization_audit_log (tenant_id,created_at,id)");
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,normalized_tenant_id) VALUES (43,'audit:authorization:purge',TRUE,0)");
        jdbc.update("INSERT INTO role_permission (role_id,permission_id,normalized_tenant_id) VALUES (1,43,0)");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        rules.add(new PolicyModel.Policy("audit-retention",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),"audit:authorization:purge","authorization-audit-retention",PolicyModel.Effect.ALLOW,
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"retentionDays")),new PolicyModel.IntegerValue(90)),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.infrastructure.auth.audit.pbac.JdbcAuthorizationAuditRetention auditRetention(java.util.function.Consumer<com.tiny.platform.infrastructure.auth.audit.pbac.JdbcAuthorizationAuditRetention.Mutation> mutations) {
        return new com.tiny.platform.infrastructure.auth.audit.pbac.JdbcAuthorizationAuditRetention(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),decisions::add,mutations);
    }
    private void oldAudit(Long tenant) {
        jdbc.update("INSERT INTO authorization_audit_log (tenant_id,event_type,result,created_at) VALUES (?,'RETENTION_FIXTURE','SUCCESS','2020-01-01')",tenant);
    }
    private int oldAuditCount() {return jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE event_type='RETENTION_FIXTURE'",Integer.class);}
    @Test void auditRetentionRequiresIndependentAuthorityAndNeverDeletesOtherScopes() {
        oldAudit(null);oldAudit(21L);oldAudit(22L);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->auditRetention(record->{}).purge(90));
        enableAuditRetention();
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->auditRetention(record->{}).purge(1));
        assertThrows(IllegalArgumentException.class,()->auditRetention(record->{}).purge(0));
        assertThrows(IllegalArgumentException.class,()->auditRetention(record->{}).purge(3651));
        var mutations=new ArrayList<com.tiny.platform.infrastructure.auth.audit.pbac.JdbcAuthorizationAuditRetention.Mutation>();
        assertEquals(1,auditRetention(mutations::add).purge(90));assertEquals(2,oldAuditCount());assertNull(mutations.getFirst().tenantId());
        writer.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=43");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->auditRetention(mutations::add).purge(90));
    }
    @Test void auditRetentionIntegerRangeCannotAuthorizeShorterHistoryByTextOrdering() {
        enableAuditRetention();oldAudit(null);oldAudit(21L);
        var active=transactions.execute(tx->policies.readActiveForExecution());
        var rules=new ArrayList<>(active.policies());rules.removeIf(rule->rule.id().equals("audit-retention"));
        var days=(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"retentionDays"));
        rules.add(new PolicyModel.Policy("audit-retention",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),
            "audit:authorization:purge","authorization-audit-retention",PolicyModel.Effect.ALLOW,
            new PolicyModel.All(List.of(new PolicyModel.Compare(days,PolicyModel.Comparison.GTE,new PolicyModel.IntegerValue(90)),
                new PolicyModel.Compare(days,PolicyModel.Comparison.LTE,new PolicyModel.IntegerValue(365)))),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
        var mutations=new ArrayList<com.tiny.platform.infrastructure.auth.audit.pbac.JdbcAuthorizationAuditRetention.Mutation>();
        for(int rejected:List.of(9,89,366,999)) {
            assertThrows(PbacExecutionService.AuthorizationRejected.class,()->auditRetention(mutations::add).purge(rejected));
            assertEquals(2,oldAuditCount());assertTrue(mutations.isEmpty());
        }
        assertEquals(1,auditRetention(mutations::add).purge(100));assertEquals(1,oldAuditCount());
        assertEquals(100,mutations.getFirst().retentionDays());
    }
    @Test void auditRetentionFailureExpiryAndOwningRollbackPreserveHistory() {
        enableAuditRetention();oldAudit(null);
        assertThrows(IllegalStateException.class,()->auditRetention(record->{throw new IllegalStateException("audit failed");}).purge(90));
        assertEquals(1,oldAuditCount());
        var active=transactions.execute(tx->policies.readActiveForExecution());var constraints=new ArrayList<>(active.platformConstraints());
        constraints.add(new PolicyModel.PlatformConstraint("retention-totp","audit:authorization:purge","authorization-audit-retention",new PolicyModel.Not(new PolicyModel.Equal(
            (new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text("RECENT")))));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,active.policies(),constraints),"fixture-publisher");
        java.util.function.Consumer<com.tiny.platform.infrastructure.auth.audit.pbac.JdbcAuthorizationAuditRetention.Mutation> audit=record->transactionalAudit.logAuthorizationAuditRetentionMutation(record.tenantId(),"audit:authorization:purge",new tools.jackson.databind.ObjectMapper().writeValueAsString(record));
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->auditRetention(audit).purge(90));
        verifiedTotpAt(clock.instant().minusMillis(299500));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->auditRetention(record->{audit.accept(record);clock.advanceMillis(500);}).purge(90));
        assertEquals(1,oldAuditCount());
        verifiedTotpAt(clock.instant());var owner=new TransactionTemplate(manager);owner.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        assertThrows(IllegalStateException.class,()->owner.executeWithoutResult(tx->{auditRetention(audit).purge(90);throw new IllegalStateException("owner rejected");}));
        assertEquals(1,oldAuditCount());
        assertEquals(1,auditRetention(audit).purge(90));assertEquals(0,oldAuditCount());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE module='authorization-audit-retention' AND event_type='PBAC_MUTATION'",Integer.class));
    }
    @Test void auditRetentionBudgetRejectsWithoutPartialDeletionAndChunksBoundedSets() {
        enableAuditRetention();
        jdbc.update("INSERT INTO authorization_audit_log (tenant_id,event_type,result,created_at) VALUES "+String.join(",",Collections.nCopies(10001,"(NULL,'RETENTION_FIXTURE','SUCCESS','2020-01-01')")));
        assertThrows(IllegalStateException.class,()->auditRetention(record->fail("over-budget mutation audit")).purge(90));assertEquals(10001,oldAuditCount());
        jdbc.update("DELETE FROM authorization_audit_log WHERE event_type='RETENTION_FIXTURE' ORDER BY id LIMIT 9500");
        assertEquals(501,auditRetention(record->{}).purge(90));assertEquals(0,oldAuditCount());
    }
    @Test void auditRetentionRealControllerRechecksRetainedAuthentication() throws Exception {
        enableAuditRetention();oldAudit(null);
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new com.tiny.platform.application.controller.audit.PlatformAuthorizationAuditController(
            mock(com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditQueries.class),auditRetention(record->{})))
            .setControllerAdvice(new com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler(),new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/platform/audit/authorization/purge").param("retentionDays","90"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/platform/audit/authorization/purge").param("retentionDays","90").param("tenantId","21"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/platform/audit/authorization/purge").param("retentionDays","90","1"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        oldAudit(null);writer.update("UPDATE role_assignment SET status='REVOKED' WHERE id=1");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/platform/audit/authorization/purge").param("retentionDays","90"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());assertEquals(1,oldAuditCount());
    }
    @Test void auditRetentionTenantSourceCannotPurgePlatformOrOtherTenant() {
        enableAuditRetention();oldAudit(null);oldAudit(21L);oldAudit(22L);
        jdbc.execute("CREATE TABLE tenant (id BIGINT PRIMARY KEY,enabled BOOLEAN,lifecycle_status VARCHAR(16),expires_at DATETIME) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE tenant_user (id BIGINT PRIMARY KEY,user_id BIGINT,tenant_id BIGINT,status VARCHAR(16),joined_at DATETIME,left_at DATETIME,INDEX idx_tenant_user_tenant_status(tenant_id,status)) ENGINE=InnoDB");
        jdbc.update("INSERT INTO tenant VALUES (21,TRUE,'ACTIVE',NULL),(22,TRUE,'ACTIVE',NULL)");
        jdbc.update("INSERT INTO tenant_user VALUES (71,7,21,'ACTIVE','2000-01-01',NULL)");
        jdbc.update("UPDATE role SET tenant_id=21,role_level='TENANT' WHERE id=1");jdbc.update("UPDATE permission SET normalized_tenant_id=21 WHERE id=43");jdbc.update("UPDATE role_permission SET normalized_tenant_id=21 WHERE role_id=1");
        jdbc.update("UPDATE role_assignment SET scope_type='TENANT',scope_id=21,tenant_id=21 WHERE id=1");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        rules.add(new PolicyModel.Policy("tenant-retention",new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),"audit:authorization:purge","authorization-audit-retention",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
        var principal=new com.tiny.platform.core.oauth.model.SecurityUser(7L,21L,"reader","",List.of(),true,true,true,true);
        SecurityContextHolder.getContext().setAuthentication(org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(principal,null,List.of()));
        TenantContext.setActiveTenantId(21L);TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveScopeId(21L);fixtureLoginCredential();
        assertEquals(1,auditRetention(record->{}).purge(90));assertEquals(2,oldAuditCount());oldAudit(21L);
        writer.update("UPDATE tenant_user SET status='LEFT' WHERE id=71");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->auditRetention(record->{}).purge(90));assertEquals(3,oldAuditCount());
    }
    private void enablePermissionStatus() {
        jdbc.update("INSERT INTO permission (id,permission_code,enabled,normalized_tenant_id,permission_name,module_code,updated_at) VALUES (42,'access:permission:status:update',TRUE,0,'Status','access','2026-09-30')");
        jdbc.update("INSERT INTO role_permission (role_id,permission_id) VALUES (1,42)");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        rules.add(new PolicyModel.Policy("permission-status",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),"access:permission:status:update","permission",PolicyModel.Effect.ALLOW,
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionId")),new PolicyModel.Text("23")),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");
    }
    private com.tiny.platform.infrastructure.auth.permission.pbac.JdbcPermissionStatusChanges permissionStatus(java.util.function.Consumer<com.tiny.platform.infrastructure.auth.permission.pbac.JdbcPermissionStatusChanges.Mutation> mutations) {
        return new com.tiny.platform.infrastructure.auth.permission.pbac.JdbcPermissionStatusChanges(source,manager,policies,registry,clock,ZoneOffset.UTC,java.time.Duration.ofMinutes(5),decisions::add,mutations);
    }
    @Test void permissionStatusRequiresIndependentAuthorityAndPreservesBindings() {
        enablePermissionChanges();enablePermissionCatalog();
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->permissionStatus(record->{}).update(23,false));
        enablePermissionStatus();var events=new ArrayList<com.tiny.platform.infrastructure.auth.permission.pbac.JdbcPermissionStatusChanges.Mutation>();
        var original=targetPermissions();permissionStatus(events::add).update(23,false);
        assertFalse(jdbc.queryForObject("SELECT enabled FROM permission WHERE id=23",Boolean.class));assertEquals(original,targetPermissions());
        assertTrue(events.getFirst().before());assertFalse(events.getFirst().after());
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->permissionStatus(events::add).update(24,false));
        writer.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=42");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->permissionStatus(events::add).update(23,true));
    }
    @Test void permissionStatusUsesBeforeProposedFactsAndRollsBackAuditFailure() {
        enablePermissionChanges();enablePermissionCatalog();enablePermissionStatus();
        assertThrows(IllegalStateException.class,()->permissionStatus(record->{throw new IllegalStateException("audit down");}).update(23,false));
        assertTrue(jdbc.queryForObject("SELECT enabled FROM permission WHERE id=23",Boolean.class));
        var active=transactions.execute(tx->policies.readActiveForExecution());var constraints=new ArrayList<>(active.platformConstraints());
        constraints.add(new PolicyModel.PlatformConstraint("no-enable","access:permission:status:update","permission",new PolicyModel.All(List.of(
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionEnabled")),new PolicyModel.Flag(false)),
            new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedEnabled")),new PolicyModel.Flag(true))))));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,active.policies(),constraints),"fixture-publisher");
        permissionStatus(record->{}).update(23,false);
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->permissionStatus(record->{}).update(23,true));
        assertFalse(jdbc.queryForObject("SELECT enabled FROM permission WHERE id=23",Boolean.class));
    }
    @Test void permissionStatusFreshTotpAndDurableAuditShareOwningCommit() {
        enablePermissionChanges();enablePermissionCatalog();enablePermissionStatus();
        var active=transactions.execute(tx->policies.readActiveForExecution());var constraints=new ArrayList<>(active.platformConstraints());
        constraints.add(new PolicyModel.PlatformConstraint("permission-totp","access:permission:status:update","permission",new PolicyModel.Not(new PolicyModel.Equal(
            (new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text("RECENT")))));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,active.policies(),constraints),"fixture-publisher");
        java.util.function.Consumer<com.tiny.platform.infrastructure.auth.permission.pbac.JdbcPermissionStatusChanges.Mutation> audit=record->transactionalAudit.logPermissionStatusMutation(record.tenantId(),"access:permission:status:update",new tools.jackson.databind.ObjectMapper().writeValueAsString(record));
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->permissionStatus(audit).update(23,false));
        verifiedTotpAt(clock.instant().minusMillis(299500));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->permissionStatus(record->{audit.accept(record);clock.advanceMillis(500);}).update(23,false));
        assertTrue(jdbc.queryForObject("SELECT enabled FROM permission WHERE id=23",Boolean.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE module='permission' AND event_type='PBAC_MUTATION'",Integer.class));
        verifiedTotpAt(clock.instant());var owner=new TransactionTemplate(manager);owner.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        assertThrows(IllegalStateException.class,()->owner.executeWithoutResult(tx->{permissionStatus(audit).update(23,false);throw new IllegalStateException("outer command rejected");}));
        assertTrue(jdbc.queryForObject("SELECT enabled FROM permission WHERE id=23",Boolean.class));
        permissionStatus(audit).update(23,false);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE module='permission' AND event_type='PBAC_MUTATION' AND tenant_id IS NULL AND role_id IS NULL",Integer.class));
    }
    @Test void permissionStatusHttpRejectsUnknownFieldsAndRetainedRevokedAuthentication() throws Exception {
        enablePermissionChanges();enablePermissionCatalog();enablePermissionStatus();
        var service=new com.tiny.platform.accesscontrol.infrastructure.spring.permission.PermissionManagementServiceImpl(permissionCatalog(decisions::add),permissionStatus(record->{}));
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new com.tiny.platform.accesscontrol.adapter.web.permission.PermissionManagementController(service))
            .setControllerAdvice(new com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler(),new com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler()).build();
        var mapper=new tools.jackson.databind.ObjectMapper();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/sys/permissions/23/enabled").contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("enabled",false,"roleIds",List.of(2)))))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        String body=mapper.writeValueAsString(Map.of("enabled",false));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/sys/permissions/23/enabled").contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(body))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNoContent());
        writer.update("DELETE FROM role_permission WHERE role_id=1 AND permission_id=42");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/sys/permissions/23/enabled").contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(body))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
    }
    private void assignTargetRole() {
        writer.update("INSERT INTO role_assignment (id,principal_type,principal_id,role_id,scope_type,status,start_time,end_time,granted_at,updated_at) VALUES (2,'USER',10,2,'PLATFORM','ACTIVE','2000-01-01','2099-01-01','2000-01-01','2000-01-01')");
    }
    @Test void platformUserPolicyFiltersCountPageAndDetailConsistently() {
        enableUserReads();var queries=userQueries(decisions::add);
        var page=queries.list(null,null,null,org.springframework.data.domain.PageRequest.of(0,1));
        assertEquals(1,page.getTotalElements());assertEquals(10L,page.getContent().getFirst().userId());
        assertTrue(queries.get(7L).isEmpty());assertTrue(queries.get(999L).isEmpty());assertEquals(10L,queries.get(10L).orElseThrow().userId());
        assertEquals(0,queries.list("pbac_7",null,null,org.springframework.data.domain.PageRequest.of(0,1)).getTotalElements());
        assertFalse(java.util.Arrays.stream(com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserDetailDto.class.getRecordComponents()).anyMatch(c->c.getName().equals("roles")));
    }
    @Test void platformUserAssignedRolesRequireIndependentGrantAndFilterBeforeProjection() {
        enableUserReads();assignTargetRole();var queries=userQueries(decisions::add);
        assertEquals(List.of(2L),queries.roles(10L).stream().map(r->r.roleId()).toList());
        assertTrue(queries.roles(7L).isEmpty());
        writer.update("DELETE FROM role_permission WHERE permission_id=10");
        assertTrue(queries.get(10L).isPresent());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.roles(10L));
        writer.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (1,10,0)");writer.update("DELETE FROM role_permission WHERE permission_id=9");
        assertEquals(1,queries.roles(10L).size());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.get(10L));
    }
    @Test void platformUserCurrentRevocationAndProfileStateOverrideRetainedAuthentication() {
        enableUserReads();var queries=userQueries(decisions::add);assertTrue(queries.get(10L).isPresent());
        writer.update("UPDATE platform_user_profile SET status='DISABLED' WHERE user_id=7");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.get(10L));
        writer.update("UPDATE platform_user_profile SET status='ACTIVE' WHERE user_id=7");writer.update("UPDATE role_assignment SET status='REVOKED' WHERE id=1");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.list(null,null,null,org.springframework.data.domain.PageRequest.of(0,10)));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.roles(10L));
    }
    @Test void platformUserReadDeniesAuditFailureOldSnapshotAndCrossScope() {
        enableUserReads();var queries=userQueries(decisions::add);
        assertThrows(IllegalStateException.class,()->userQueries(r->{throw new IllegalStateException("audit unavailable");}).get(10L));
        assertThrows(IllegalStateException.class,()->transactions.execute(s1->queries.get(10L)));
        assertThrows(IllegalArgumentException.class,()->queries.list(null,null,null,org.springframework.data.domain.PageRequest.of(0,101)));
        TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveTenantId(1L);TenantContext.setActiveScopeId(1L);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->queries.get(10L));
    }
    @Test void platformUserRoleProjectionNaturalExpiryBlocksStaleResponseAtCompletion() {
        enableUserReads();assignTargetRole();
        writer.update("UPDATE role_assignment SET end_time='2026-09-30 00:00:00.250000' WHERE id=2");
        assertTrue(userQueries(decisions::add).get(10L).orElseThrow().hasPlatformRoleAssignment());
        assertThrows(IllegalStateException.class,()->userQueries(r->clock.advanceMillis(500)).get(10L));
        assertFalse(userQueries(decisions::add).get(10L).orElseThrow().hasPlatformRoleAssignment());
        assertTrue(userQueries(decisions::add).roles(10L).isEmpty());
    }
    @Test void platformUserHttpDoesNotExposeRolesInProfileAndDeniesRevokedRead() throws Exception {
        enableUserReads();assignTargetRole();
        var app=new com.tiny.platform.infrastructure.auth.user.service.PlatformUserManagementServiceImpl(mock(PlatformUserProfileRepository.class),profileMutations(record->{}),mock(RoleAssignmentSyncService.class),userQueries(decisions::add),roleChanges(record->{}));
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new com.tiny.platform.application.controller.user.PlatformUserManagementController(app))
            .addFilters(new org.springframework.security.web.access.ExceptionTranslationFilter(new org.springframework.security.web.authentication.HttpStatusEntryPoint(org.springframework.http.HttpStatus.UNAUTHORIZED))).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/platform/users/10"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.roles").doesNotExist());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/platform/users/7"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());
        writer.update("DELETE FROM role_permission WHERE permission_id=9");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/platform/users/10"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
    }

    @Test void platformUserListInvalidPagingSortAndFiltersAreBadRequests() throws Exception {
        enableUserReads();assignTargetRole();
        var app=new com.tiny.platform.infrastructure.auth.user.service.PlatformUserManagementServiceImpl(mock(PlatformUserProfileRepository.class),profileMutations(record->{}),mock(RoleAssignmentSyncService.class),userQueries(decisions::add),roleChanges(record->{}));
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new com.tiny.platform.application.controller.user.PlatformUserManagementController(app))
            .setCustomArgumentResolvers(new org.springframework.data.web.PageableHandlerMethodArgumentResolver())
            .setControllerAdvice(new com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler()).build();
        for(var invalid:List.of(Map.entry("sort","id,desc"),Map.entry("size","101"),Map.entry("page","10001"),Map.entry("status","UNKNOWN"),Map.entry("keyword","x".repeat(129)))) {
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/platform/users").param(invalid.getKey(),invalid.getValue()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        }
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/platform/users").param("sort","userId,desc").param("size","2"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
    }

    private int targetGrants() { return jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE principal_id=10", Integer.class); }
    private String status() { return jdbc.queryForObject("SELECT status FROM platform_role_assignment_request WHERE id=9", String.class); }
    @Test void auditQueryCatalogueSizeDoesNotLimitAFilteredPage() {
        enableAuthenticationQueries();
        var unrelated = java.util.stream.LongStream.range(100_000, 110_005)
            .mapToObj(id -> new Object[]{id, true, "ACTIVE"}).toList();
        jdbc.batchUpdate("INSERT INTO tenant(id,enabled,lifecycle_status) VALUES (?,?,?)", unrelated);
        var result = authenticationQueries(decisions::add).list(
            com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries.Domain.PLATFORM,
            authenticationQuery(21L), 0, 1);
        assertEquals(2, result.total());
        assertEquals(1002, result.records().getFirst().id());
    }

    @Test void auditQueryLocksOnlyContributingOwnersAndKeepsItsSnapshotWhileRevocationWaits() throws Exception {
        enableAuthenticationQueries();
        CountDownLatch inside = new CountDownLatch(1), release = new CountDownLatch(1);
        var queries = authenticationQueries(record -> { inside.countDown(); await(release); });
        try (var threads = Executors.newFixedThreadPool(3)) {
            var page = threads.submit(() -> { login(); try {
                return queries.list(com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries.Domain.PLATFORM,
                    authenticationQuery(21L), 0, 1);
            } finally { SecurityContextHolder.clearContext(); TenantContext.clear(); com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear(); } });
            try {
                assertTrue(inside.await(5, TimeUnit.SECONDS));
                // This tenant does not contribute to the requested count, summary or page.
                writer.update("UPDATE tenant SET lifecycle_status='FROZEN' WHERE id=22");
                var ownerChange = threads.submit(() -> writer.update("UPDATE tenant SET lifecycle_status='FROZEN' WHERE id=21"));
                var revoke = threads.submit(() -> writer.update("UPDATE role_assignment SET status='REVOKED' WHERE id=1"));
                assertThrows(TimeoutException.class, () -> ownerChange.get(200, TimeUnit.MILLISECONDS));
                assertThrows(TimeoutException.class, () -> revoke.get(200, TimeUnit.MILLISECONDS));
                // Independent append is neither locked nor silently included in the old snapshot.
                writer.update("INSERT INTO user_authentication_audit(id,tenant_id,user_id,event_type,success,authentication_provider,created_at) VALUES (1010,21,7,'LOGIN',TRUE,'LOCAL','2026-01-10')");
                release.countDown();
                var result = page.get(5, TimeUnit.SECONDS);
                assertEquals(2, result.total()); assertEquals(1002, result.records().getFirst().id());
                ownerChange.get(5, TimeUnit.SECONDS); revoke.get(5, TimeUnit.SECONDS);
            } finally { release.countDown(); }
        }
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> authenticationQueries(decisions::add)
            .list(com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries.Domain.PLATFORM, authenticationQuery(21L), 0, 1));
    }

    @Test void consolePageDoesNotLockOrBudgetTheWholeTable() {
        enableIdempotentConsole();
        var console = consolePbac(record -> {});
        long first = console.createRule(new com.tiny.platform.application.idempotent.pbac.IdempotentConsoleCommands.Rule("first", null, null, true, 30));
        var unrelated = java.util.stream.LongStream.range(0, 10_005)
            .mapToObj(id -> new Object[]{"other-" + id, true, 60}).toList();
        jdbc.batchUpdate("INSERT INTO sys_idempotent_rule(scope,enabled,ttl_seconds) VALUES (?,?,?)", unrelated);
        var result = console.list(com.tiny.platform.application.idempotent.pbac.IdempotentConsoleCommands.Kind.RULE, 0, 1);
        assertEquals(10_006, result.totalElements());
        assertEquals(first, ((Number) result.content().getFirst().get("id")).longValue());
    }

    @Test void consolePageProtectsReturnedObjectsAndSourceButNotUnreturnedRows() throws Exception {
        enableIdempotentConsole();
        var creator = consolePbac(record -> {});
        long first = creator.createRule(new com.tiny.platform.application.idempotent.pbac.IdempotentConsoleCommands.Rule("first", null, null, true, 30));
        long second = creator.createRule(new com.tiny.platform.application.idempotent.pbac.IdempotentConsoleCommands.Rule("second", null, null, true, 30));
        CountDownLatch inside = new CountDownLatch(1), release = new CountDownLatch(1);
        var console = new com.tiny.platform.application.idempotent.pbac.PbacIdempotentConsole(source, manager, policies, registry,
            clock, ZoneOffset.UTC, java.time.Duration.ofMinutes(5), record -> { inside.countDown(); await(release); }, ignored -> {});
        try (var threads = Executors.newFixedThreadPool(3)) {
            var page = threads.submit(() -> { login(); try {
                return console.list(com.tiny.platform.application.idempotent.pbac.IdempotentConsoleCommands.Kind.RULE, 0, 1);
            } finally { SecurityContextHolder.clearContext(); TenantContext.clear(); com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear(); } });
            try {
                assertTrue(inside.await(5, TimeUnit.SECONDS));
                writer.update("UPDATE sys_idempotent_rule SET scope='unreturned-change' WHERE id=?", second);
                var objectChange = threads.submit(() -> writer.update("UPDATE sys_idempotent_rule SET scope='returned-change' WHERE id=?", first));
                var revoke = threads.submit(() -> writer.update("UPDATE role_assignment SET status='REVOKED' WHERE id=1"));
                assertThrows(TimeoutException.class, () -> objectChange.get(200, TimeUnit.MILLISECONDS));
                assertThrows(TimeoutException.class, () -> revoke.get(200, TimeUnit.MILLISECONDS));
                release.countDown();
                var result = page.get(5, TimeUnit.SECONDS);
                assertEquals(2, result.totalElements()); assertEquals("first", result.content().getFirst().get("scope"));
                objectChange.get(5, TimeUnit.SECONDS); revoke.get(5, TimeUnit.SECONDS);
            } finally { release.countDown(); }
        }
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
            () -> creator.list(com.tiny.platform.application.idempotent.pbac.IdempotentConsoleCommands.Kind.RULE, 0, 1));
    }

    private void login() {
        var principal = new SecurityUser(7L, null, "reviewer", "", List.of(new SimpleGrantedAuthority(ACTION)), true,true,true,true);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal,null,principal.getAuthorities()));
        TenantContext.setActiveScopeType("PLATFORM");
        TenantContext.setActiveTenantId(null);
        TenantContext.setActiveScopeId(null);
        fixtureLoginCredential();
    }
    /** Every actor/scope performs an explicit owned login once; repeated helpers never renew after a revoke. */
    private void fixtureLoginCredential(){
        var key=fixtureCredentialKey();
        var original=originalFixtureLogins.computeIfAbsent(key,ignored->{
            if(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
                throw new IllegalStateException("Fixture login must precede the business transaction");
            return OwnedGlobalAuthenticationFixture.originalIssuer(jdbc,key.actor(),key.tenant(),clock,
                java.util.Set.of("FACTOR_PASSWORD"),clock.instant().plusSeconds(1800));
        });
        com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();
        com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.bind(original);
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(authentication.getPrincipal(),null,com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities.recordVerifiedFactors(authentication.getAuthorities(),original.originalFactors())));
    }
    /** Cross-node/context restore copies existing evidence; it never reloads current database credentials. */
    private void restoreOriginalFixtureCredential(){
        var original=originalFixtureLogins.get(fixtureCredentialKey());
        if(original==null)throw new IllegalStateException("Original fixture authentication is required before context restore");
        com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();
        com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.bind(original);
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(authentication.getPrincipal(),null,com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities.recordVerifiedFactors(authentication.getAuthorities(),original.originalFactors())));
    }
    private CredentialKey fixtureCredentialKey(){
        Long actor=com.tiny.platform.core.oauth.security.CurrentSubjectIdentity.resolveUserId(SecurityContextHolder.getContext().getAuthentication());
        String scope=TenantContext.getActiveScopeType();Long tenant=TenantContext.getActiveTenantId(),scopeId=TenantContext.getActiveScopeId();
        if(actor==null || actor<=0 || !("PLATFORM".equals(scope)&&tenant==null&&scopeId==null
                || "TENANT".equals(scope)&&tenant!=null&&tenant>0&&tenant.equals(scopeId)))
            throw new IllegalStateException("Explicit native fixture login identity/scope required");
        return new CredentialKey(actor,tenant,scope,scopeId);
    }

    private static void await(CountDownLatch latch) {
        try { if (!latch.await(10, TimeUnit.SECONDS)) { throw new IllegalStateException("Latch timed out"); } }
        catch (InterruptedException error) { Thread.currentThread().interrupt(); throw new IllegalStateException(error); }
    }
    private static String env(String key, String fallback) { String value = System.getenv(key); return value == null || value.isBlank() ? fallback : value; }
    private static final class TestClock extends Clock {
        private Instant value = Instant.parse("2026-09-30T00:00:00Z");
        void advance() { value = value.plusSeconds(2); }
        void advanceMillis(long milliseconds) { value = value.plusMillis(milliseconds); }
        @Override public Instant instant() { return value; }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
    }
    private void enableSchedulingTaskType(boolean platform,boolean shared)throws Exception {
        if(!platform&&!shared)enableRoleMembers(false);
        jdbc.execute("CREATE TABLE IF NOT EXISTS scheduling_task_type(id BIGINT AUTO_INCREMENT PRIMARY KEY,revision BIGINT NOT NULL DEFAULT 0,tenant_id BIGINT,code VARCHAR(128),name VARCHAR(128),executor VARCHAR(255),enabled BOOLEAN,created_by VARCHAR(128),default_timeout_sec INT,default_max_retry INT,created_at DATETIME,updated_at DATETIME,description TEXT,param_schema JSON,INDEX owner_id(tenant_id,id))");
        jdbc.update("INSERT IGNORE INTO scheduling_task_type(id,tenant_id,code,name,executor,enabled,created_by,default_timeout_sec,default_max_retry,created_at,updated_at,description,param_schema) VALUES(1401,21,'visible','Visible','bean',1,'legacy-user',0,0,'2026-01-01','2026-01-01','fixture','{}'),(1402,21,'hidden','Hidden','shell',0,'70007',0,0,'2026-01-02','2026-01-02','private','{}'),(1403,22,'foreign','Foreign','bean',1,'70007',0,0,'2026-01-03','2026-01-03','private','{}'),(1404,NULL,'platform','Platform','bean',1,'7',0,0,'2026-01-04','2026-01-04','fixture','{}')");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());int permission=platform?504:502;var scope=new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":"21");
        for(String verb:List.of("list","read")){String action=((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((verb))){case "false|list" -> Set.of("tenant.scheduling.task-type.list"); case "false|read" -> Set.of("tenant.scheduling.task-type.read"); case "false|delete" -> Set.of("tenant.scheduling.task-type.delete"); case "false|update" -> Set.of("tenant.scheduling.task-type.update"); case "false|create" -> Set.of("tenant.scheduling.task-type.create"); case "true|list" -> Set.of("platform.scheduling.task-type.list"); case "true|read" -> Set.of("platform.scheduling.task-type.read"); case "true|delete" -> Set.of("platform.scheduling.task-type.delete"); case "true|update" -> Set.of("platform.scheduling.task-type.update"); case "true|create" -> Set.of("platform.scheduling.task-type.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(?,?,TRUE,?)",permission,action,platform?0:21);if(shared){jdbc.update("UPDATE permission SET tenant_id=? WHERE id=?",platform?null:21L,permission);jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(?,?,?)",platform?1:70001,permission++,platform?null:21L);}else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(?,?,?)",platform?1:70001,permission++,platform?0:21);rules.add(new PolicyModel.Policy((platform?"platform-":"tenant-")+"scheduling-task-type-"+verb,scope,action,"scheduling-task-type",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));}
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");if(platform)login();
    }
    private com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingTaskTypeQueries schedulingTaskType(java.util.function.Consumer<List<PbacExecutionService.AuditRecord>> audit){return new com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingTaskTypeQueries(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,manager,policies,registry,clock,ZoneOffset.UTC,audit);}
    @Test void schedulingTaskTypeFiltersBeforeCountAndPagination()throws Exception{
        enableSchedulingTaskType(false,false);var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        for(String verb:List.of("list","read"))rules.add(new PolicyModel.Policy("audit-deny-delete-"+verb,new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),"scheduling:task-type:"+verb,"scheduling-task-type",PolicyModel.Effect.DENY,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("enabled"))),new PolicyModel.Text("0")),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");var query=schedulingTaskType(decisions::addAll);var page=query.list(false,null,null,0,1);assertEquals("1",page.totalElements());assertEquals(List.of("1401"),page.content().stream().map(row->row.id()).toList());assertEquals("1",query.list(false,null,null,1,1).totalElements());assertTrue(query.list(false,null,null,1,1).content().isEmpty());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.read(false,"1402"));assertEquals("0",query.list(false,"missing",null,0,10).totalElements());
    }
    @Test void schedulingTaskTypeListNeverIncludesDetailAndReadHasIndependentSource()throws Exception{
        enableSchedulingTaskType(false,false);var query=schedulingTaskType(decisions::addAll);assertEquals("2",query.list(false,null,null,0,10).totalElements());String json=new tools.jackson.databind.ObjectMapper().writeValueAsString(query.list(false,null,null,0,10));assertFalse(json.contains("detail"));assertFalse(json.contains("fixture"));assertTrue(query.read(false,"1401").description().contains("fixture"));
        jdbc.update("DELETE FROM role_permission WHERE permission_id=503");assertEquals("2",query.list(false,null,null,0,10).totalElements());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.read(false,"1401"));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.read(false,"1403"));
    }
    @Test void schedulingTaskTypePlatformScopeIsNativeOnlyAndRevocationIsCurrent()throws Exception{
        enableSchedulingTaskType(true,false);var query=schedulingTaskType(decisions::addAll);assertEquals(List.of("1404"),query.list(true,null,null,0,10).content().stream().map(row->row.id()).toList());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.read(true,"1401"));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.list(false,null,null,0,10));jdbc.update("DELETE FROM role_permission WHERE permission_id IN(504,505)");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.list(true,null,null,0,10));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.read(true,"1404"));
    }
    @Test void schedulingTaskTypeRejectsOuterSnapshotAuditFailureExpiryAndOversizedDetail()throws Exception{
        enableSchedulingTaskType(false,false);var query=schedulingTaskType(decisions::addAll);assertThrows(IllegalStateException.class,()->transactions.execute(tx->query.list(false,null,null,0,10)));assertThrows(IllegalArgumentException.class,()->query.list(false,null,null,-1,10));assertThrows(IllegalArgumentException.class,()->query.read(false,"9223372036854775808"));assertThrows(IllegalStateException.class,()->schedulingTaskType(records->{throw new IllegalStateException("audit unavailable");}).list(false,null,null,0,10));
        jdbc.update("UPDATE scheduling_task_type SET param_schema=JSON_OBJECT('large',REPEAT('x',65537)) WHERE id=1401");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.read(false,"1401"));assertThrows(RuntimeException.class,()->schedulingTaskType(records->clock.advance()).list(false,null,null,0,10));
    }
    @Test void schedulingTaskTypeHttpUsesStringIdsAndRetiresOldRoute()throws Exception{
        enableSchedulingTaskType(false,false);jdbc.update("UPDATE scheduling_task_type SET id=9007199254740993 WHERE id=1401");var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new com.tiny.platform.infrastructure.scheduling.controller.SchedulingTaskTypeController(schedulingTaskType(decisions::addAll))).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/sys/scheduling/task-types/9007199254740993")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Cache-Control","no-store")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.record.id").value("9007199254740993"));mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/scheduling/task-type/list")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());
    }
    @Test void schedulingTaskTypeFreshMigrationRegistersWithoutGrants()throws Exception{schedulingTaskTypeMigration(false);}
    @Test void schedulingTaskTypeUpgradeRetiresOldCarrierWithoutGrants()throws Exception{schedulingTaskTypeMigration(true);}
    private void schedulingTaskTypeMigration(boolean old)throws Exception{
        menuCarrierMigration(false);if(old){jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(21,'TENANT','/scheduling/task-type/list','GET',1)");jdbc.update("INSERT INTO api_endpoint_permission_requirement(api_endpoint_id,requirement_group,permission_id) SELECT id,0,1 FROM api_endpoint");}
        int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);for(int i=0;i<2;i++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/373-pbac-scheduling-task-type-query.yaml");migration.afterPropertiesSet();}
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri='/scheduling/task-type/list'",Integer.class));assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id JOIN permission p ON p.id=r.permission_id AND p.tenant_id=e.tenant_id WHERE e.tenant_id=21 AND e.uri LIKE '/sys/scheduling/task-types%'",Integer.class));assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id JOIN permission p ON p.id=r.permission_id WHERE e.tenant_id IS NULL AND p.tenant_id IS NULL AND e.uri LIKE '/platform/scheduling/task-types%'",Integer.class));assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }



    private void enableTaskTypeWrites(boolean platform,boolean shared)throws Exception {
        if(!shared)enableSchedulingTaskType(platform,false);
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='scheduling_task_type_command'",Integer.class)==0){
            jdbc.execute("CREATE TABLE IF NOT EXISTS scheduling_task(id BIGINT PRIMARY KEY,tenant_id BIGINT,type_id BIGINT NULL)");
            if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='scheduling_task' AND column_name='type_id'",Integer.class)==0)jdbc.execute("ALTER TABLE scheduling_task ADD COLUMN type_id BIGINT NULL");
            jdbc.execute("ALTER TABLE scheduling_task_type DROP COLUMN revision");
            var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/374-pbac-task-type-command-state.yaml");migration.afterPropertiesSet();
        }
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());int permission=platform?614:611;var scope=new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":"21");
        for(String verb:List.of("create","update","delete")){String action=((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((verb))){case "false|list" -> Set.of("tenant.scheduling.task-type.list"); case "false|read" -> Set.of("tenant.scheduling.task-type.read"); case "false|delete" -> Set.of("tenant.scheduling.task-type.delete"); case "false|update" -> Set.of("tenant.scheduling.task-type.update"); case "false|create" -> Set.of("tenant.scheduling.task-type.create"); case "true|list" -> Set.of("platform.scheduling.task-type.list"); case "true|read" -> Set.of("platform.scheduling.task-type.read"); case "true|delete" -> Set.of("platform.scheduling.task-type.delete"); case "true|update" -> Set.of("platform.scheduling.task-type.update"); case "true|create" -> Set.of("platform.scheduling.task-type.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(?,?,TRUE,?)",permission,action,platform?0:21);if(shared){jdbc.update("UPDATE permission SET tenant_id=? WHERE id=?",platform?null:21L,permission);jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(?,?,?)",platform?1:70001,permission++,platform?null:21L);}else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(?,?,?)",platform?1:70001,permission++,platform?0:21);rules.add(new PolicyModel.Policy((platform?"platform-":"tenant-")+"task-type-"+verb,scope,action,"scheduling-task-type",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));}
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");if(platform)login();
    }
    private tools.jackson.databind.node.ObjectNode taskTypeCommand(String verb,String revision){
        var node=new tools.jackson.databind.ObjectMapper().createObjectNode();node.put("commandId",UUID.randomUUID().toString());if(!verb.equals("create"))node.put("expectedRevision",revision);
        if(!verb.equals("delete")){node.put("code","new-type");node.put("name","New type");node.putNull("description");node.put("executor","bean");node.put("paramSchema","{}");node.put("defaultTimeoutSec",30);node.put("defaultMaxRetry",1);node.put("enabled",true);}return node;
    }
    private com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingTaskTypeCommands taskTypeWrites(java.util.function.Consumer<PbacExecutionService.AuditRecord> audit){return new com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingTaskTypeCommands(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,manager,policies,registry,clock,ZoneOffset.UTC,new tools.jackson.databind.ObjectMapper(),tenant->List.of(Map.of("id","bean")),schema->{},audit);}
    @Test void taskTypeCommandsCreateUpdateDeleteAndReplayReauthorize()throws Exception{
        enableTaskTypeWrites(false,false);var service=taskTypeWrites(decisions::add);var create=taskTypeCommand("create",null);var first=service.execute(false,"create",null,create);assertEquals("0",first.revision());assertEquals(first,service.execute(false,"create",null,create));assertEquals("70007",jdbc.queryForObject("SELECT created_by FROM scheduling_task_type WHERE id=?",String.class,first.id()));
        var update=taskTypeCommand("update","0");update.put("name","Changed");var changed=service.execute(false,"update",first.id(),update);assertEquals("1",changed.revision());assertEquals(changed,service.execute(false,"update",first.id(),update));assertThrows(com.tiny.platform.infrastructure.scheduling.exception.SchedulingException.class,()->service.execute(false,"update",first.id(),taskTypeCommand("update","0")));
        var delete=taskTypeCommand("delete","1");var removed=service.execute(false,"delete",first.id(),delete);assertEquals(removed,service.execute(false,"delete",first.id(),delete));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_task_type WHERE id=?",Integer.class,first.id()));
        jdbc.update("DELETE FROM role_permission WHERE permission_id=613");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(false,"delete",first.id(),delete));
    }
    @Test void taskTypeCommandsDenyProposedExecutorRollbackAndDoNotGrantWriteFromRead()throws Exception{
        enableTaskTypeWrites(false,false);var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());rules.add(new PolicyModel.Policy("deny-name",new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),"scheduling:task-type:update","scheduling-task-type",PolicyModel.Effect.DENY,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("proposedName"))),new PolicyModel.Text("New type")),Set.of()));policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture");
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->taskTypeWrites(decisions::add).execute(false,"update","1401",taskTypeCommand("update","0")));assertEquals("Visible",jdbc.queryForObject("SELECT name FROM scheduling_task_type WHERE id=1401",String.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_task_type_command",Integer.class));jdbc.update("DELETE FROM role_permission WHERE permission_id=611");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->taskTypeWrites(decisions::add).execute(false,"create",null,taskTypeCommand("create",null)));
    }
    @Test void taskTypeCommandsValidateExactPayloadExecutorScopeAndRevision()throws Exception{
        enableTaskTypeWrites(false,false);var service=taskTypeWrites(decisions::add);var unknown=taskTypeCommand("create",null);unknown.put("tenantId",22);assertThrows(IllegalArgumentException.class,()->service.execute(false,"create",null,unknown));var coercion=taskTypeCommand("create",null);coercion.put("defaultMaxRetry","1");assertThrows(IllegalArgumentException.class,()->service.execute(false,"create",null,coercion));var badSchema=taskTypeCommand("create",null);badSchema.put("paramSchema","[]");assertThrows(IllegalArgumentException.class,()->service.execute(false,"create",null,badSchema));var executor=taskTypeCommand("create",null);executor.put("executor","shell:foreign");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(false,"create",null,executor));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(false,"delete","1403",taskTypeCommand("delete","0")));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(true,"create",null,taskTypeCommand("create",null)));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_task_type_command",Integer.class));
    }
    @Test void taskTypeCommandsAuditFailureExpiryAndOuterSnapshotRollback()throws Exception{
        enableTaskTypeWrites(false,false);assertThrows(IllegalStateException.class,()->transactions.execute(tx->taskTypeWrites(decisions::add).execute(false,"create",null,taskTypeCommand("create",null))));assertThrows(IllegalStateException.class,()->taskTypeWrites(record->{throw new IllegalStateException("audit failure");}).execute(false,"create",null,taskTypeCommand("create",null)));
        var seen=new java.util.concurrent.atomic.AtomicInteger();assertThrows(RuntimeException.class,()->taskTypeWrites(record->{if(seen.incrementAndGet()==2)clock.advance();}).execute(false,"create",null,taskTypeCommand("create",null)));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_task_type WHERE code='new-type'",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_task_type_command",Integer.class));
    }
    @Test void taskTypeCommandsProtectReferencesAndReceiptIdentity()throws Exception{
        enableTaskTypeWrites(true,false);jdbc.update("INSERT INTO scheduling_task(id,tenant_id,type_id) VALUES(1,NULL,1404)");var service=taskTypeWrites(decisions::add);assertThrows(com.tiny.platform.infrastructure.scheduling.exception.SchedulingException.class,()->service.execute(true,"delete","1404",taskTypeCommand("delete","0")));jdbc.update("DELETE FROM scheduling_task WHERE id=1");service.execute(true,"delete","1404",taskTypeCommand("delete","0"));assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->jdbc.update("INSERT INTO scheduling_task(id,tenant_id,type_id) VALUES(1,NULL,1404)"));var command=taskTypeCommand("create",null);var result=service.execute(true,"create",null,command);command.put("name","Different");assertThrows(com.tiny.platform.infrastructure.scheduling.exception.SchedulingException.class,()->service.execute(true,"create",null,command));assertNull(jdbc.queryForObject("SELECT tenant_id FROM scheduling_task_type WHERE id=?",Long.class,result.id()));
    }
    @Test void taskTypeCommandsHttpRetiresOldMutationAndDoesNotReturnDefinition()throws Exception{
        enableTaskTypeWrites(false,false);var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new com.tiny.platform.infrastructure.scheduling.controller.SchedulingTaskTypeCommandController(taskTypeWrites(decisions::add))).build();var json=new tools.jackson.databind.ObjectMapper().writeValueAsString(taskTypeCommand("create",null));mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/sys/scheduling/task-types").contentType("application/json").content(json)).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Cache-Control","no-store")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.revision").value("0")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.name").doesNotExist());mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/scheduling/task-type").contentType("application/json").content(json)).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());
    }
    @Test void taskTypeCommandCarriersRetireAllOldWritesWithoutImplicitGrants()throws Exception{
        menuCarrierMigration(false);for(String method:List.of("POST","PUT","DELETE"))jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(21,'TENANT',?,?,1)",method.equals("POST")?"/scheduling/task-type":"/scheduling/task-type/{id}",method);int before=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);for(int i=0;i<2;i++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/375-pbac-task-type-command-carriers.yaml");migration.afterPropertiesSet();}assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri LIKE '/scheduling/task-type%'",Integer.class));assertEquals(6,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id WHERE e.uri LIKE '%/scheduling/task-types%' AND e.method IN('POST','PUT','DELETE') AND (e.tenant_id=21 OR e.tenant_id IS NULL)",Integer.class));assertEquals(before,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }

    @Test void taskTypeCommandReceiptCannotBypassNewDenyPolicy()throws Exception{
        enableTaskTypeWrites(false,false);var service=taskTypeWrites(decisions::add);var command=taskTypeCommand("create",null);service.execute(false,"create",null,command);var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());rules.add(new PolicyModel.Policy("new-deny-create",new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),"scheduling:task-type:create","scheduling-task-type",PolicyModel.Effect.DENY,new PolicyModel.Constant(true),Set.of()));policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture");assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.execute(false,"create",null,command));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_task_type WHERE code='new-type'",Integer.class));
    }
    @Test void taskTypeCommandConcurrentUpdateCannotOverwriteCommittedRevision()throws Exception{
        enableTaskTypeWrites(false,false);var authentication=org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();var entered=new java.util.concurrent.CountDownLatch(1);var release=new java.util.concurrent.CountDownLatch(1);var service=taskTypeWrites(record->{entered.countDown();try{if(!release.await(10,java.util.concurrent.TimeUnit.SECONDS))throw new IllegalStateException("test release timed out");}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException(e);}});
        var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
        java.util.function.Supplier<Runnable> context=()->()->{org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(authentication);TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveScopeId(21L);TenantContext.setActiveTenantId(21L);restoreOriginalFixtureCredential();};
        try{var first=pool.submit(()->{context.get().run();try{return service.execute(false,"update","1401",taskTypeCommand("update","0"));}finally{TenantContext.clear();org.springframework.security.core.context.SecurityContextHolder.clearContext();com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();}});assertTrue(entered.await(10,java.util.concurrent.TimeUnit.SECONDS));var second=pool.submit(()->{context.get().run();try{return taskTypeWrites(record->{}).execute(false,"update","1401",taskTypeCommand("update","0"));}finally{TenantContext.clear();org.springframework.security.core.context.SecurityContextHolder.clearContext();com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();}});release.countDown();assertEquals("1",first.get(15,java.util.concurrent.TimeUnit.SECONDS).revision());var error=assertThrows(java.util.concurrent.ExecutionException.class,()->second.get(15,java.util.concurrent.TimeUnit.SECONDS));assertInstanceOf(com.tiny.platform.infrastructure.scheduling.exception.SchedulingException.class,error.getCause());assertEquals(1L,jdbc.queryForObject("SELECT revision FROM scheduling_task_type WHERE id=1401",Long.class));}finally{release.countDown();pool.shutdownNow();}
    }

    private void enableSchedulingTask(boolean platform,boolean shared)throws Exception {
        if(!platform&&!shared)enableRoleMembers(false);
        jdbc.execute("CREATE TABLE IF NOT EXISTS scheduling_task(id BIGINT PRIMARY KEY,tenant_id BIGINT,created_by VARCHAR(128))");
        for(String field:List.of("revision BIGINT NOT NULL DEFAULT 0","created_by VARCHAR(128)","type_id BIGINT","code VARCHAR(128)","name VARCHAR(128)","executor VARCHAR(255)","enabled BOOLEAN","owner VARCHAR(128)","timeout_sec INT","max_retry INT","concurrency_policy VARCHAR(32)","block_strategy VARCHAR(32)","route_strategy VARCHAR(32)","schedule_type VARCHAR(32)","auto_schedule_enabled BOOLEAN","execution_authority_until DATETIME(6)","schedule_config VARCHAR(128)","schedule_timezone VARCHAR(64)","misfire_strategy VARCHAR(32)","next_trigger_at DATETIME","created_at DATETIME","updated_at DATETIME","description TEXT","params JSON","param_schema JSON","retry_policy JSON")){String column=field.split(" ")[0];if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='scheduling_task' AND column_name=?",Integer.class,column)==0)jdbc.execute("ALTER TABLE scheduling_task ADD "+field);}
        if(jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_task WHERE id=1601",Integer.class)==0)jdbc.update("INSERT INTO scheduling_task(id,tenant_id,code,name,executor,enabled,created_by,timeout_sec,max_retry,created_at,updated_at,description,param_schema,params,retry_policy,schedule_type,auto_schedule_enabled) VALUES(1601,21,'task-fixture-visible','Visible','bean',1,'legacy-user',0,0,'2026-01-01','2026-01-01','fixture','{}','{}','{}','CRON',0),(1602,21,'task-fixture-hidden','Hidden','shell',0,'70007',0,0,'2026-01-02','2026-01-02','private','{}','{}','{}','CRON',0),(1603,22,'task-fixture-foreign','Foreign','bean',1,'70007',0,0,'2026-01-03','2026-01-03','private','{}','{}','{}','CRON',0),(1604,NULL,'task-fixture-platform','Platform','bean',1,'7',0,0,'2026-01-04','2026-01-04','fixture','{}','{}','{}','CRON',0)");
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());int permission=platform?924:922;var scope=new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":"21");
        for(String verb:List.of("list","read")){String action=((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((verb))){case "false|list" -> Set.of("tenant.scheduling.task.list"); case "false|read" -> Set.of("tenant.scheduling.task.read"); case "false|activate" -> Set.of("tenant.scheduling.task.activate"); case "false|delete" -> Set.of("tenant.scheduling.task.delete"); case "false|update" -> Set.of("tenant.scheduling.task.update"); case "false|create" -> Set.of("tenant.scheduling.task.create"); case "true|list" -> Set.of("platform.scheduling.task.list"); case "true|read" -> Set.of("platform.scheduling.task.read"); case "true|activate" -> Set.of("platform.scheduling.task.activate"); case "true|delete" -> Set.of("platform.scheduling.task.delete"); case "true|update" -> Set.of("platform.scheduling.task.update"); case "true|create" -> Set.of("platform.scheduling.task.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(?,?,TRUE,?)",permission,action,platform?0:21);if(shared){jdbc.update("UPDATE permission SET tenant_id=? WHERE id=?",platform?null:21L,permission);jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(?,?,?)",platform?1:70001,permission++,platform?null:21L);}else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(?,?,?)",platform?1:70001,permission++,platform?0:21);rules.add(new PolicyModel.Policy((platform?"platform-":"tenant-")+"scheduling-task-"+verb,scope,action,"scheduling-task",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));}
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");if(platform)login();
    }
    private com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingTaskQueries schedulingTask(java.util.function.Consumer<List<PbacExecutionService.AuditRecord>> audit){return new com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingTaskQueries(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,manager,policies,registry,clock,ZoneOffset.UTC,audit);}
    @Test void schedulingTaskSharedFixtureDoesNotDuplicateRowsInExistingSchedulerSchema()throws Exception{
        jdbc.execute("CREATE TABLE scheduling_task(id BIGINT,tenant_id BIGINT,enabled BOOLEAN,auto_schedule_enabled BOOLEAN,next_trigger_at DATETIME(6),concurrency_policy VARCHAR(30))");enableSchedulingTask(false,false);assertEquals("2",schedulingTask(records->{}).list(false,null,"task-fixture",null,0,10).totalElements());enableSchedulingTask(true,false);assertEquals("1",schedulingTask(records->{}).list(true,null,"task-fixture",null,0,10).totalElements());assertEquals(4,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_task WHERE code LIKE 'task-fixture%'",Integer.class));
    }
    @Test void schedulingTaskFiltersBeforeCountAndPagination()throws Exception{
        enableSchedulingTask(false,false);var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());
        for(String verb:List.of("list","read"))rules.add(new PolicyModel.Policy("audit-deny-delete-"+verb,new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),"scheduling:task:"+verb,"scheduling-task",PolicyModel.Effect.DENY,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("enabled"))),new PolicyModel.Text("0")),Set.of()));
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");var query=schedulingTask(decisions::addAll);var page=query.list(false,null,null,null,0,1);assertEquals("1",page.totalElements());assertEquals(List.of("1601"),page.content().stream().map(row->row.get("id")).toList());assertEquals("1",query.list(false,null,null,null,1,1).totalElements());assertTrue(query.list(false,null,null,null,1,1).content().isEmpty());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.read(false,"1602"));assertEquals("0",query.list(false,null,"missing",null,0,10).totalElements());
    }
    @Test void schedulingTaskListNeverIncludesDetailAndReadHasIndependentSource()throws Exception{
        enableSchedulingTask(false,false);var query=schedulingTask(decisions::addAll);assertEquals("2",query.list(false,null,null,null,0,10).totalElements());String json=new tools.jackson.databind.ObjectMapper().writeValueAsString(query.list(false,null,null,null,0,10));assertFalse(json.contains("detail"));assertFalse(json.contains("paramSchema"));assertFalse(json.contains("params"));assertTrue(query.read(false,"1601").description().contains("fixture"));
        jdbc.update("DELETE FROM role_permission WHERE permission_id=923");assertEquals("2",query.list(false,null,null,null,0,10).totalElements());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.read(false,"1601"));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.read(false,"1603"));
    }
    @Test void schedulingTaskPlatformScopeIsNativeOnlyAndRevocationIsCurrent()throws Exception{
        enableSchedulingTask(true,false);var query=schedulingTask(decisions::addAll);assertEquals(List.of("1604"),query.list(true,null,null,null,0,10).content().stream().map(row->row.get("id")).toList());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.read(true,"1601"));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.list(false,null,null,null,0,10));jdbc.update("DELETE FROM role_permission WHERE permission_id IN(924,925)");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.list(true,null,null,null,0,10));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.read(true,"1604"));
    }
    @Test void schedulingTaskRejectsOuterSnapshotAuditFailureExpiryAndOversizedDetail()throws Exception{
        enableSchedulingTask(false,false);var query=schedulingTask(decisions::addAll);assertThrows(IllegalStateException.class,()->transactions.execute(tx->query.list(false,null,null,null,0,10)));assertThrows(IllegalArgumentException.class,()->query.list(false,null,null,null,-1,10));assertThrows(IllegalArgumentException.class,()->query.read(false,"9223372036854775808"));assertThrows(IllegalStateException.class,()->schedulingTask(records->{throw new IllegalStateException("audit unavailable");}).list(false,null,null,null,0,10));
        jdbc.update("UPDATE scheduling_task SET param_schema=JSON_OBJECT('large',REPEAT('x',131073)) WHERE id=1601");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.read(false,"1601"));assertThrows(RuntimeException.class,()->schedulingTask(records->clock.advance()).list(false,null,null,null,0,10));
    }
    @Test void schedulingTaskHttpUsesStringIdsAndRetiresOldRoute()throws Exception{
        enableSchedulingTask(false,false);jdbc.update("UPDATE scheduling_task SET id=9007199254740993 WHERE id=1601");var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new com.tiny.platform.infrastructure.scheduling.controller.SchedulingTaskController(schedulingTask(decisions::addAll))).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/sys/scheduling/tasks/9007199254740993")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Cache-Control","no-store")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.record.id").value("9007199254740993"));mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/scheduling/task/list")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());
    }
    @Test void schedulingTaskFreshMigrationRegistersWithoutGrants()throws Exception{schedulingTaskMigration(false);}
    @Test void schedulingTaskUpgradeRetiresOldCarrierWithoutGrants()throws Exception{schedulingTaskMigration(true);}
    private void schedulingTaskMigration(boolean old)throws Exception{
        menuCarrierMigration(false);if(old){jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(21,'TENANT','/scheduling/task/list','GET',1)");jdbc.update("INSERT INTO api_endpoint_permission_requirement(api_endpoint_id,requirement_group,permission_id) SELECT id,0,1 FROM api_endpoint");}
        int grants=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);for(int i=0;i<2;i++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/376-pbac-scheduling-task-query.yaml");migration.afterPropertiesSet();}
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri='/scheduling/task/list'",Integer.class));assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id JOIN permission p ON p.id=r.permission_id AND p.tenant_id=e.tenant_id WHERE e.tenant_id=21 AND e.uri LIKE '/sys/scheduling/tasks%'",Integer.class));assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id JOIN permission p ON p.id=r.permission_id WHERE e.tenant_id IS NULL AND p.tenant_id IS NULL AND e.uri LIKE '/platform/scheduling/tasks%'",Integer.class));assertEquals(grants,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }




    private void enableTaskWrites(boolean platform)throws Exception {enableTaskWrites(platform,false);}
    private void enableTaskWrites(boolean platform,boolean shared)throws Exception {
        if(!shared)enableSchedulingTask(platform,false);
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='scheduling_task_command'",Integer.class)==0){
            jdbc.execute("ALTER TABLE scheduling_task MODIFY id BIGINT NOT NULL AUTO_INCREMENT");
            jdbc.execute("ALTER TABLE scheduling_task DROP COLUMN revision");
            for(String table:List.of("scheduling_chain_node","scheduling_task_instance","scheduling_task_history")){
                jdbc.execute("CREATE TABLE IF NOT EXISTS "+table+"(id BIGINT PRIMARY KEY,task_id BIGINT)");
                if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name=? AND column_name='task_id'",Integer.class,table)==0)jdbc.execute("ALTER TABLE "+table+" ADD COLUMN task_id BIGINT");
            }
            var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/377-pbac-task-command-state.yaml");migration.afterPropertiesSet();
        }
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());int permission=platform?934:931;var scope=new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":"21");
        for(String verb:List.of("create","update","delete")){String action=((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((verb))){case "false|list" -> Set.of("tenant.scheduling.task.list"); case "false|read" -> Set.of("tenant.scheduling.task.read"); case "false|activate" -> Set.of("tenant.scheduling.task.activate"); case "false|delete" -> Set.of("tenant.scheduling.task.delete"); case "false|update" -> Set.of("tenant.scheduling.task.update"); case "false|create" -> Set.of("tenant.scheduling.task.create"); case "true|list" -> Set.of("platform.scheduling.task.list"); case "true|read" -> Set.of("platform.scheduling.task.read"); case "true|activate" -> Set.of("platform.scheduling.task.activate"); case "true|delete" -> Set.of("platform.scheduling.task.delete"); case "true|update" -> Set.of("platform.scheduling.task.update"); case "true|create" -> Set.of("platform.scheduling.task.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(?,?,TRUE,?)",permission,action,platform?0:21);if(shared){jdbc.update("UPDATE permission SET tenant_id=? WHERE id=?",platform?null:21L,permission);jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(?,?,?)",platform?1:70001,permission++,platform?null:21L);}else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(?,?,?)",platform?1:70001,permission++,platform?0:21);rules.add(new PolicyModel.Policy((platform?"platform-":"tenant-")+"task-"+verb,scope,action,"scheduling-task",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));}
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture-publisher");if(platform)login();
    }
    private tools.jackson.databind.node.ObjectNode taskCommand(String verb,String revision){
        var mapper=new tools.jackson.databind.ObjectMapper();var node=mapper.createObjectNode();node.put("commandId",UUID.randomUUID().toString());if(!verb.equals("create"))node.put("expectedRevision",revision);
        if(!verb.equals("delete"))node.set("definition",mapper.readTree("""
          {"code":"new-task","name":"New task","description":null,"executor":"bean","owner":null,
          "params":"{}","paramSchema":null,"timeoutSec":60,"maxRetry":0,"retryPolicy":null,
          "blockStrategy":"WAIT","routeStrategy":"ROUND","enabled":true,"scheduleType":"NONE",
          "autoScheduleEnabled":false,"executionAuthorityUntil":null,"scheduleConfig":"","scheduleTimezone":"UTC","misfireStrategy":"DO_NOTHING"}
          """));return node;
    }
    private com.tiny.platform.infrastructure.scheduling.delegation.SchedulingInstanceAuthorization nativeSchedulingConsent;
    private com.tiny.platform.infrastructure.scheduling.service.ScheduleRecoveryAuthority nativeScheduleRecovery;
    private final java.util.Set<Boolean> nativeSchedulingConsentScopes=new java.util.HashSet<>();
    private void enableNativeSchedulingConsent(boolean platform)throws Exception {
        if(!nativeSchedulingConsentScopes.add(platform))return;
        ensureOwnedDurableSourceSchema();
        jdbc.execute("CREATE TABLE IF NOT EXISTS scheduling_task_instance(id BIGINT PRIMARY KEY,task_id BIGINT)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS scheduling_handler_execution(id BIGINT PRIMARY KEY)");
        var leaseMigration=new SpringLiquibase();leaseMigration.setDataSource(source);leaseMigration.setChangeLog("classpath:db/changelog/387-pbac-scheduling-execution-lease.yaml");leaseMigration.afterPropertiesSet();
        String secret="owned-native-schedule-workload-secret-32-bytes";
        String digest=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        jdbc.update("INSERT INTO pbac_workload_principal(principal_id,credential_digest,enabled,revision,expires_at) SELECT 'scheduling-worker',?,TRUE,0,'2099-01-01' WHERE NOT EXISTS(SELECT 1 FROM pbac_workload_principal WHERE principal_id='scheduling-worker')",digest);
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());var scope=new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":"21");
        int permission=platform?200010:200000;
        for(String kind:List.of("task","chain")){
            String action=(platform?"platform:":"")+"scheduling:"+kind+":execute";
            jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id,tenant_id) VALUES(?,?,TRUE,?,?)",permission,action,platform?0:21,platform?null:21L);
            if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='role_permission' AND column_name='normalized_tenant_id' AND extra LIKE '%GENERATED%'",Integer.class)>0)
                jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(?,?,?)",platform?1:70001,permission++,platform?null:21L);
            else jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id,normalized_tenant_id) VALUES(?,?,?,?)",platform?1:70001,permission++,platform?null:21L,platform?0:21);
            rules.add(new PolicyModel.Policy("owned-native-schedule-"+(platform?"platform-":"tenant-")+kind,scope,action,"scheduling-execution",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));

        }
        if(jdbc.queryForObject("SELECT COUNT(*) FROM pbac_workload_source_head WHERE principal_id='scheduling-worker'",Integer.class)==0){
            var workloadGrants=new ArrayList<com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcWorkloadSourceStore.Grant>();
            for(boolean platformScope:List.of(false,true))for(String kind:List.of("task","chain"))
                workloadGrants.add(new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcWorkloadSourceStore.Grant(workloadGrants.size(),platformScope?"PLATFORM":"TENANT",platformScope?null:21L,(platformScope?"platform:":"")+"scheduling:"+kind+":execute","scheduling-execution","{\"kind\":\"constant\",\"value\":true}"));
            WorkloadSourceFixture.install(jdbc,"scheduling-worker",digest,workloadGrants,clock.instant().minusSeconds(60),clock.instant().plusSeconds(3600));
        }
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"owned-native-schedule-publisher");
        verifiedTotpAt(clock.instant());
        var tokens=new com.tiny.platform.core.oauth.security.TokenSecurityStateService(new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(source));
        var resources=new com.tiny.platform.infrastructure.scheduling.delegation.SchedulingInstanceResourceResolver(source,com.tiny.platform.testsupport.OperationConfigurationFixture.load());
        var current=new com.tiny.platform.core.oauth.security.pbac.JdbcDelegationCurrentAuthority(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(source,ZoneOffset.UTC),tokens,policies,registry,List.of(resources),new com.tiny.platform.core.oauth.security.pbac.WorkloadCredentialAuthenticator(Map.of("scheduling-worker",secret)),new tools.jackson.databind.ObjectMapper(),clock,ZoneOffset.UTC,decisions::addAll);
        var store=new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcDelegationAuthority(source,current,clock,ZoneOffset.UTC);
        var execution=new com.tiny.platform.infrastructure.scheduling.delegation.SchedulingDelegatedExecution(store,new com.tiny.platform.infrastructure.scheduling.delegation.JdbcSchedulingExecutionLeaseStore(source,clock));
        nativeSchedulingConsent=new com.tiny.platform.infrastructure.scheduling.delegation.SchedulingInstanceAuthorization(execution,resources,"scheduling-worker",source,store);
        nativeScheduleRecovery=new com.tiny.platform.infrastructure.scheduling.delegation.JdbcScheduleRecoveryAuthority(source,manager,store,resources,"scheduling-worker");
    }
    private void ensureOwnedGraphDelegationSchema(){
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='scheduling_chain_schedule_authorization'",Integer.class)>0)return;
        try{
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='scheduling_chain_version'",Integer.class)>0){
            if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='scheduling_chain_version' AND column_name='id' AND extra LIKE '%auto_increment%'",Integer.class)==0)jdbc.execute("ALTER TABLE scheduling_chain_version MODIFY id BIGINT NOT NULL AUTO_INCREMENT");
            for(String field:List.of("lock_version BIGINT NOT NULL DEFAULT 0","activated_at DATETIME")){String column=field.split(" ")[0];if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='scheduling_chain_version' AND column_name=?",Integer.class,column)==0)jdbc.execute("ALTER TABLE scheduling_chain_version ADD "+field);}
            if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='scheduling_chain_version' AND column_name='published_body_revision'",Integer.class)>0)jdbc.execute("ALTER TABLE scheduling_chain_version DROP COLUMN published_body_revision");
            var graphMigration=new SpringLiquibase();graphMigration.setDataSource(source);graphMigration.setChangeLog("classpath:db/changelog/390-pbac-chain-execution-state.yaml");graphMigration.afterPropertiesSet();
        }
        }catch(Exception failure){throw new IllegalStateException("Owned graph delegation schema required",failure);}
    }
    private com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingTaskCommands taskWrites(java.util.function.Consumer<PbacExecutionService.AuditRecord> audit){var commands=new com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingTaskCommands(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,manager,policies,registry,clock,ZoneOffset.UTC,new tools.jackson.databind.ObjectMapper(),tenant->List.of(Map.of("id","bean")),(schema,params)->{},audit);if(nativeSchedulingConsent!=null)commands.setScheduleAuthorization(c->nativeSchedulingConsent.establishSchedule(c.taskId(),c.tenantId(),c.subjectId(),c.commandId(),c.enabled(),c.executionAuthorityUntil()));return commands;}
    @Test void taskCommandsRejectOversizedLegacyBodyBeforeMutationAndReceipt()throws Exception{
        enableTaskWrites(false);var service=taskWrites(decisions::add);
        jdbc.update("UPDATE scheduling_task SET param_schema=JSON_OBJECT('legacy',REPEAT('x',131073)) WHERE id=1601");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(false,"update","1601",taskCommand("update","0")));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(false,"delete","1601",taskCommand("delete","0")));
        assertEquals(0,jdbc.queryForObject("SELECT revision FROM scheduling_task WHERE id=1601",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_task_command",Integer.class));
        assertTrue(jdbc.queryForObject("SELECT OCTET_LENGTH(param_schema) FROM scheduling_task WHERE id=1601",Long.class)>131072);
    }
    @Test void taskCommandsCommitRevisionAndReauthorizePersistentReceipt()throws Exception{
        enableTaskWrites(false);var service=taskWrites(decisions::add);var create=taskCommand("create",null);var result=service.execute(false,"create",null,create);assertEquals("0",result.revision());assertEquals(result,service.execute(false,"create",null,create));assertEquals("70007",jdbc.queryForObject("SELECT created_by FROM scheduling_task WHERE id=?",String.class,result.id()));
        var update=taskCommand("update","0");var changed=service.execute(false,"update",result.id(),update);assertEquals("1",changed.revision());assertEquals(changed,service.execute(false,"update",result.id(),update));assertThrows(com.tiny.platform.infrastructure.scheduling.exception.SchedulingException.class,()->service.execute(false,"update",result.id(),taskCommand("update","0")));
        var delete=taskCommand("delete","1");var deleted=service.execute(false,"delete",result.id(),delete);assertEquals(deleted,service.execute(false,"delete",result.id(),delete));jdbc.update("DELETE FROM role_permission WHERE permission_id=933");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(false,"delete",result.id(),delete));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_task WHERE id=?",Integer.class,result.id()));
    }
    @Test void taskCommandsDenyProposedExecutorAndRollbackAuditFailure()throws Exception{
        enableTaskWrites(false);var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());rules.add(new PolicyModel.Policy("deny-task-name",new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),"scheduling:task:update","scheduling-task",PolicyModel.Effect.DENY,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("proposedName"))),new PolicyModel.Text("New task")),Set.of()));policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture");
        assertThrows(PbacExecutionService.AuthorizationRejected.class,()->taskWrites(decisions::add).execute(false,"update","1601",taskCommand("update","0")));assertEquals("Visible",jdbc.queryForObject("SELECT name FROM scheduling_task WHERE id=1601",String.class));assertThrows(IllegalStateException.class,()->taskWrites(record->{throw new IllegalStateException("audit unavailable");}).execute(false,"create",null,taskCommand("create",null)));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_task_command",Integer.class));
    }
    @Test void taskCommandsProtectForeignScopeReferencesAndNoImplicitReadGrant()throws Exception{
        enableTaskWrites(false);var service=taskWrites(decisions::add);assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(false,"delete","1603",taskCommand("delete","0")));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(true,"create",null,taskCommand("create",null)));
        for(String table:List.of("scheduling_chain_node","scheduling_task_instance","scheduling_task_history")){jdbc.update("INSERT INTO "+table+" VALUES(1,1601)");assertThrows(com.tiny.platform.infrastructure.scheduling.exception.SchedulingException.class,()->service.execute(false,"delete","1601",taskCommand("delete","0")));jdbc.update("DELETE FROM "+table);}
        service.execute(false,"delete","1601",taskCommand("delete","0"));for(String table:List.of("scheduling_chain_node","scheduling_task_instance","scheduling_task_history"))assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->jdbc.update("INSERT INTO "+table+" VALUES(1,1601)"));jdbc.update("DELETE FROM role_permission WHERE permission_id=931");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(false,"create",null,taskCommand("create",null)));
    }
    @Test void taskCommandsRejectOuterTransactionExpiryAndReceiptInputMutation()throws Exception{
        enableTaskWrites(true);var service=taskWrites(decisions::add);assertThrows(IllegalStateException.class,()->transactions.execute(tx->service.execute(true,"create",null,taskCommand("create",null))));var input=taskCommand("create",null);var result=service.execute(true,"create",null,input);assertNull(jdbc.queryForObject("SELECT tenant_id FROM scheduling_task WHERE id=?",Long.class,result.id()));((tools.jackson.databind.node.ObjectNode)input.get("definition")).put("name","Other");assertThrows(com.tiny.platform.infrastructure.scheduling.exception.SchedulingException.class,()->service.execute(true,"create",null,input));
        var seen=new java.util.concurrent.atomic.AtomicInteger();assertThrows(RuntimeException.class,()->taskWrites(record->{if(seen.incrementAndGet()==2)clock.advance();}).execute(true,"update",result.id(),taskCommand("update","0")));assertEquals(0L,jdbc.queryForObject("SELECT revision FROM scheduling_task WHERE id=?",Long.class,result.id()));
    }

    @Test void taskCommandReceiptCannotBypassNewPolicyAndExecutorScope()throws Exception{
        enableTaskWrites(false);var service=taskWrites(decisions::add);var unknown=taskCommand("create",null);((tools.jackson.databind.node.ObjectNode)unknown.get("definition")).put("executor","foreign");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(false,"create",null,unknown));
        var command=taskCommand("create",null);service.execute(false,"create",null,command);var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());rules.add(new PolicyModel.Policy("new-task-deny",new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),"scheduling:task:create","scheduling-task",PolicyModel.Effect.DENY,new PolicyModel.Constant(true),Set.of()));policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture");assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.execute(false,"create",null,command));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_task WHERE code='new-task'",Integer.class));
    }
    @Test void taskCommandConcurrentUpdateCannotOverwriteCommittedDefinition()throws Exception{
        enableTaskWrites(false);var authentication=SecurityContextHolder.getContext().getAuthentication();var entered=new java.util.concurrent.CountDownLatch(1);var release=new java.util.concurrent.CountDownLatch(1);var service=taskWrites(record->{entered.countDown();try{if(!release.await(10,TimeUnit.SECONDS))throw new IllegalStateException("test timed out");}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException(e);}});
        var pool=Executors.newFixedThreadPool(2);Runnable context=()->{SecurityContextHolder.getContext().setAuthentication(authentication);TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveScopeId(21L);TenantContext.setActiveTenantId(21L);restoreOriginalFixtureCredential();};
        try{var first=pool.submit(()->{context.run();try{return service.execute(false,"update","1601",taskCommand("update","0"));}finally{TenantContext.clear();SecurityContextHolder.clearContext();com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();}});assertTrue(entered.await(10,TimeUnit.SECONDS));var second=pool.submit(()->{context.run();try{return taskWrites(record->{}).execute(false,"update","1601",taskCommand("update","0"));}finally{TenantContext.clear();SecurityContextHolder.clearContext();com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();}});release.countDown();assertEquals("1",first.get(15,TimeUnit.SECONDS).revision());var error=assertThrows(java.util.concurrent.ExecutionException.class,()->second.get(15,TimeUnit.SECONDS));assertInstanceOf(com.tiny.platform.infrastructure.scheduling.exception.SchedulingException.class,error.getCause());assertEquals(1L,jdbc.queryForObject("SELECT revision FROM scheduling_task WHERE id=1601",Long.class));}finally{release.countDown();pool.shutdownNow();}
    }

    @Test void taskCommandsHttpUseNativeScopeAndRetireOldWrites()throws Exception{
        enableTaskWrites(false);var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new com.tiny.platform.infrastructure.scheduling.controller.SchedulingTaskCommandController(taskWrites(decisions::add))).build();var json=new tools.jackson.databind.ObjectMapper().writeValueAsString(taskCommand("create",null));mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/sys/scheduling/tasks").contentType("application/json").content(json)).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Cache-Control","no-store")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.revision").value("0")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.definition").doesNotExist());mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/scheduling/task").contentType("application/json").content(json)).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());
    }
    @Test void taskCommandCarriersRetireAllOldWritesWithoutImplicitGrants()throws Exception{
        menuCarrierMigration(false);for(String method:List.of("POST","PUT","DELETE"))jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(21,'TENANT',?,?,1)",method.equals("POST")?"/scheduling/task":"/scheduling/task/{id}",method);int before=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);for(int i=0;i<2;i++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/378-pbac-task-command-carriers.yaml");migration.afterPropertiesSet();}assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri IN('/scheduling/task','/scheduling/task/{id}') AND method IN('POST','PUT','DELETE')",Integer.class));assertEquals(6,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id WHERE e.uri IN('/sys/scheduling/tasks','/platform/scheduling/tasks','/sys/scheduling/tasks/{id}','/platform/scheduling/tasks/{id}') AND e.method IN('POST','PUT','DELETE') AND (e.tenant_id=21 OR e.tenant_id IS NULL)",Integer.class));assertEquals(before,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }

    private void allowTaskActivation(boolean platform){allowTaskActivation(platform,false);}
    private void allowTaskActivation(boolean platform,boolean shared){
        String action=((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf(("activate"))){case "false|list" -> Set.of("tenant.scheduling.task.list"); case "false|read" -> Set.of("tenant.scheduling.task.read"); case "false|activate" -> Set.of("tenant.scheduling.task.activate"); case "false|delete" -> Set.of("tenant.scheduling.task.delete"); case "false|update" -> Set.of("tenant.scheduling.task.update"); case "false|create" -> Set.of("tenant.scheduling.task.create"); case "true|list" -> Set.of("platform.scheduling.task.list"); case "true|read" -> Set.of("platform.scheduling.task.read"); case "true|activate" -> Set.of("platform.scheduling.task.activate"); case "true|delete" -> Set.of("platform.scheduling.task.delete"); case "true|update" -> Set.of("platform.scheduling.task.update"); case "true|create" -> Set.of("platform.scheduling.task.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());long permission=platform?942:941;
        jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(?,?,TRUE,?)",permission,action,platform?0:21);if(shared){jdbc.update("UPDATE permission SET tenant_id=? WHERE id=?",platform?null:21L,permission);jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(?,?,?)",platform?1:70001,permission,platform?null:21L);}else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(?,?,?)",platform?1:70001,permission,platform?0:21);
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());rules.add(new PolicyModel.Policy((platform?"platform-":"tenant-")+"task-activation",new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":"21"),action,"scheduling-task",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture");
    }
    @Test void taskCommandsRequireIndependentActivationButAlwaysAllowAuthorizedDisable()throws Exception{
        enableTaskWrites(false);enableNativeSchedulingConsent(false);var service=taskWrites(decisions::add);var create=taskCommand("create",null);var definition=(tools.jackson.databind.node.ObjectNode)create.get("definition");definition.put("executionAuthorityUntil",clock.instant().plusSeconds(86400).toString()).put("autoScheduleEnabled",true).put("scheduleType","FIX_RATE").put("scheduleConfig","10");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(false,"create",null,create));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_task_command",Integer.class));allowTaskActivation(false);var result=service.execute(false,"create",null,create);assertNotNull(jdbc.queryForObject("SELECT next_trigger_at FROM scheduling_task WHERE id=?",java.sql.Timestamp.class,result.id()));
        jdbc.update("DELETE FROM role_permission WHERE permission_id=941");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(false,"create",null,create));var update=taskCommand("update","0");update.set("definition",definition.deepCopy());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(false,"update",result.id(),update));((tools.jackson.databind.node.ObjectNode)update.get("definition")).put("autoScheduleEnabled",false).putNull("executionAuthorityUntil");service.execute(false,"update",result.id(),update);assertNull(jdbc.queryForObject("SELECT next_trigger_at FROM scheduling_task WHERE id=?",java.sql.Timestamp.class,result.id()));assertEquals(1L,jdbc.queryForObject("SELECT revision FROM scheduling_task WHERE id=?",Long.class,result.id()));
    }
    @Test void taskCommandsRecheckActivationPolicyOnPersistedReplay()throws Exception{
        enableTaskWrites(true);enableNativeSchedulingConsent(true);allowTaskActivation(true);var service=taskWrites(decisions::add);var create=taskCommand("create",null);((tools.jackson.databind.node.ObjectNode)create.get("definition")).put("executionAuthorityUntil",clock.instant().plusSeconds(86400).toString()).put("autoScheduleEnabled",true).put("scheduleType","CRON").put("scheduleConfig","0/10 * * * * ?");var result=service.execute(true,"create",null,create);
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());rules.add(new PolicyModel.Policy("deny-task-activation",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),"platform:scheduling:task:activate","scheduling-task",PolicyModel.Effect.DENY,new PolicyModel.Constant(true),Set.of()));policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture");assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.execute(true,"create",null,create));assertEquals(0L,jdbc.queryForObject("SELECT revision FROM scheduling_task WHERE id=?",Long.class,result.id()));
    }


    private void enableChainVersionCommands(boolean platform)throws Exception {enableChainVersionCommands(platform,false);}
    private void enableChainVersionCommands(boolean platform,boolean shared)throws Exception {
        if(!shared)enableChainCommands(platform);
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='scheduling_chain_version_command'",Integer.class)==0){
        String versionAlter="ALTER TABLE scheduling_chain_version ADD definition JSON,ADD created_by VARCHAR(128),ADD created_at DATETIME,ADD UNIQUE KEY uk_owned_version(chain_id,version_no)";
        for(String field:List.of("lock_version BIGINT NOT NULL DEFAULT 0","published_body_revision BIGINT","activated_at DATETIME"))if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='scheduling_chain_version' AND column_name=?",Integer.class,field.split(" ")[0])==0)versionAlter+=",ADD "+field;
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='scheduling_chain_version' AND column_name='id' AND extra LIKE '%auto_increment%'",Integer.class)==0)versionAlter+=",MODIFY id BIGINT NOT NULL AUTO_INCREMENT";
        jdbc.execute(versionAlter);
        jdbc.execute("ALTER TABLE scheduling_chain_run ADD chain_version_id BIGINT");
        if(shared)jdbc.execute("ALTER TABLE scheduling_chain_node MODIFY id BIGINT NOT NULL AUTO_INCREMENT,ADD chain_version_id BIGINT NOT NULL,ADD tenant_id BIGINT,ADD node_code VARCHAR(128),ADD node_type VARCHAR(16),ADD child_version_id BIGINT,ADD name VARCHAR(128),ADD override_params JSON,ADD timeout_sec INT,ADD max_retry INT,ADD parallel_group VARCHAR(64),ADD meta JSON,ADD control_config JSON,ADD created_at DATETIME,ADD UNIQUE KEY uk_owned_node(chain_version_id,node_code)");
        else jdbc.execute("CREATE TABLE scheduling_chain_node(id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,chain_version_id BIGINT NOT NULL,tenant_id BIGINT,node_code VARCHAR(128),node_type VARCHAR(16),task_id BIGINT,child_version_id BIGINT,name VARCHAR(128),override_params JSON,timeout_sec INT,max_retry INT,parallel_group VARCHAR(64),meta JSON,control_config JSON,created_at DATETIME,UNIQUE KEY uk_owned_node(chain_version_id,node_code))");
        jdbc.execute("CREATE TABLE scheduling_chain_edge(id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,chain_version_id BIGINT NOT NULL,tenant_id BIGINT,edge_type VARCHAR(16),from_node_code VARCHAR(128),to_node_code VARCHAR(128),`condition` JSON,created_at DATETIME,UNIQUE KEY uk_owned_edge(chain_version_id,from_node_code,to_node_code))");
        jdbc.execute("CREATE TABLE scheduling_chain_viewport(id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,chain_version_id BIGINT NOT NULL,tenant_id BIGINT,user_id VARCHAR(128),viewport JSON,updated_at DATETIME DEFAULT CURRENT_TIMESTAMP)");
        var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/382-pbac-chain-version-command-state.yaml");migration.afterPropertiesSet();
        var viewportMigration=new SpringLiquibase();viewportMigration.setDataSource(source);viewportMigration.setChangeLog("classpath:db/changelog/383-pbac-chain-viewport-command-state.yaml");viewportMigration.afterPropertiesSet();
        }
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());int permission=shared&&platform?1014:1000;var scope=new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":"21");
        for(var operation:ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("scheduling-chain-version"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations())if(operation.action().startsWith("platform:")==platform){jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(?,?,TRUE,?)",permission,operation.action(),platform?0:21);if(shared){jdbc.update("UPDATE permission SET tenant_id=? WHERE id=?",platform?null:21L,permission);jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(?,?,?)",platform?1:70001,permission++,platform?null:21L);}else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(?,?,?)",platform?1:70001,permission++,platform?0:21);rules.add(new PolicyModel.Policy("version-"+operation.action(),scope,operation.action(),operation.resourceType(),PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));}
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"owned-version-fixture");if(platform)login();
    }
    private record SharedVersionFixture(String rootId,String versionId,com.tiny.platform.infrastructure.scheduling.pbac.SchedulingChainVersionCommands writes,com.tiny.platform.infrastructure.scheduling.pbac.SchedulingChainVersionQueries reads,com.tiny.platform.infrastructure.scheduling.pbac.SchedulingChainViewportCommands viewport,tools.jackson.databind.JsonNode update,tools.jackson.databind.JsonNode view){}
    private SharedVersionFixture prepareSharedVersionFixture(boolean platform)throws Exception{
        enableChainVersionCommands(platform,true);var input=chainCommand("create",null);((tools.jackson.databind.node.ObjectNode)input.get("definition")).put("code",platform?"shared-platform-version":"shared-tenant-version");var root=chainWrites(record->{}).execute(platform,"create",null,input);var writes=versionWrites(records->{});var created=writes.execute(platform,"create",root.id(),null,versionCommand(platform,"create","0",null,"Original"));var update=versionCommand(platform,"update","1","0","Edited");var updated=writes.execute(platform,"update",root.id(),created.id(),update);var reads=new com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingChainVersionQueries(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,manager,policies,registry,clock,ZoneOffset.UTC,records->{});assertEquals("1",reads.list(platform,root.id(),0,10).totalElements());assertEquals(1,reads.read(platform,root.id(),updated.id()).nodes().size());var viewport=viewportWrites();var view=viewportCommand("1","0","{\"x\":1,\"y\":2,\"scale\":1}");viewport.execute(platform,root.id(),updated.id(),view);return new SharedVersionFixture(root.id(),updated.id(),writes,reads,viewport,update,view);
    }
    private void verifySharedVersionRevocation(boolean platform,SharedVersionFixture f){
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->f.reads().list(platform,f.rootId(),0,10));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->f.reads().read(platform,f.rootId(),f.versionId()));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->f.writes().execute(platform,"update",f.rootId(),f.versionId(),f.update()));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->f.writes().execute(platform,"update",f.rootId(),f.versionId(),versionCommand(platform,"update","2","1","Denied")));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->f.viewport().execute(platform,f.rootId(),f.versionId(),f.view()));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->f.viewport().execute(platform,f.rootId(),f.versionId(),viewportCommand("1","1","null")));assertEquals(1,jdbc.queryForObject("SELECT lock_version FROM scheduling_chain_version WHERE id=?",Integer.class,f.versionId()));assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_version_command WHERE result_id=?",Integer.class,f.versionId()));assertEquals(1,jdbc.queryForObject("SELECT revision FROM scheduling_chain_viewport WHERE chain_version_id=?",Integer.class,f.versionId()));System.out.println("PASS BUSINESS SHARED "+(platform?"platform":"tenant")+" chain version graph viewport and receipt replay reject committed remote revocation");
    }
    private tools.jackson.databind.node.ObjectNode versionCommand(boolean platform,String verb,String rootRevision,String revision,String name){
        var json=new tools.jackson.databind.ObjectMapper();var input=json.createObjectNode().put("commandId",UUID.randomUUID().toString()).put("expectedChainRevision",rootRevision);if(!verb.equals("create"))input.put("expectedRevision",revision);
        if(Set.of("create","update","publish").contains(verb))input.set("graph",json.readTree("""
            {"definition":{"editor":"diagram-js","controlFlow":{"version":1,"start":{"x":0,"y":0},"end":{"x":100,"y":0},"edges":[{"fromNodeCode":"__chain_start__","toNodeCode":"task"},{"fromNodeCode":"task","toNodeCode":"__chain_end__"}]}},"nodes":[{"nodeCode":"task","nodeType":"TASK","taskId":"%s","childVersionId":null,"name":"%s","overrideParams":{},"timeoutSec":60,"maxRetry":0,"parallelGroup":null,"meta":{},"controlConfig":null}],"edges":[]}
            """.formatted(platform?"1604":"1601",name)));return input;
    }
    private com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingChainVersionCommands versionWrites(java.util.function.Consumer<List<PbacExecutionService.AuditRecord>> audit){var commands=new com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingChainVersionCommands(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,manager,policies,registry,clock,ZoneOffset.UTC,new tools.jackson.databind.ObjectMapper(),(id,tenant)->{},audit);if(nativeSchedulingConsent!=null)commands.setScheduleAuthorization(c->nativeSchedulingConsent.establishChainSchedule(c.chainId(),c.tenantId(),c.subjectId(),c.commandId(),c.enabled(),c.executionAuthorityUntil()));return commands;}
    @Test void chainVersionCommandsPersistCasAndCurrentReauthorizedReceipts()throws Exception {
        enableChainVersionCommands(false);var root=chainWrites(decisions::add).execute(false,"create",null,chainCommand("create",null));var service=versionWrites(decisions::addAll);var create=versionCommand(false,"create","0",null,"Original");var initial=service.execute(false,"create",root.id(),null,create);assertEquals("1",initial.chainRevision());assertEquals(initial,service.execute(false,"create",root.id(),null,create));assertEquals("70007",jdbc.queryForObject("SELECT created_by FROM scheduling_chain_version WHERE id=?",String.class,initial.id()));
        var nodeIds=jdbc.queryForList("SELECT id FROM scheduling_chain_node ORDER BY id",Long.class);var update=versionCommand(false,"update","1","0","Edited");var changed=service.execute(false,"update",root.id(),initial.id(),update);assertEquals("1",changed.revision());assertEquals("2",changed.chainRevision());assertEquals(nodeIds,jdbc.queryForList("SELECT id FROM scheduling_chain_node ORDER BY id",Long.class));assertEquals(changed,service.execute(false,"update",root.id(),initial.id(),update));assertThrows(com.tiny.platform.infrastructure.scheduling.exception.SchedulingException.class,()->service.execute(false,"create",root.id(),null,create));
        var delete=versionCommand(false,"delete","2","1",null);var deleted=service.execute(false,"delete",root.id(),initial.id(),delete);assertEquals("DELETED",deleted.status());assertEquals(deleted,service.execute(false,"delete",root.id(),initial.id(),delete));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_node",Integer.class));assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_version_command",Integer.class));
        jdbc.update("DELETE rp FROM role_permission rp JOIN permission p ON p.id=rp.permission_id WHERE p.permission_code='scheduling:chain-node:delete'");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(false,"delete",root.id(),initial.id(),delete));
    }
    @Test void chainVersionPublishRequiresActivationButArchiveCanDisablePublication()throws Exception {
        enableChainVersionCommands(false);enableNativeSchedulingConsent(false);var root=chainWrites(decisions::add).execute(false,"create",null,chainCommand("create",null));var service=versionWrites(decisions::addAll);var initial=service.execute(false,"create",root.id(),null,versionCommand(false,"create","0",null,"Original"));jdbc.update("UPDATE scheduling_chain SET enabled=1,fixed_rate_seconds=10,execution_authority_until=?,revision=revision+1 WHERE id=?",java.sql.Timestamp.from(clock.instant().plusSeconds(86400)),root.id());var publish=versionCommand(false,"publish","2","0","Original");var result=service.execute(false,"publish",root.id(),initial.id(),publish);assertEquals("ACTIVE",result.status());assertEquals(result,service.execute(false,"publish",root.id(),initial.id(),publish));jdbc.update("DELETE FROM role_permission WHERE permission_id=955");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(false,"publish",root.id(),initial.id(),publish));var archive=service.execute(false,"archive",root.id(),initial.id(),versionCommand(false,"archive","3","1",null));assertEquals("ARCHIVED",archive.status());assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_version WHERE status='ACTIVE'",Integer.class));assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_reconcile",Integer.class));
    }
    private tools.jackson.databind.node.ObjectNode viewportCommand(String versionRevision,String revision,String viewport){var json=new tools.jackson.databind.ObjectMapper();var command=json.createObjectNode().put("commandId",UUID.randomUUID().toString()).put("expectedVersionRevision",versionRevision).put("expectedViewportRevision",revision);command.set("viewport",json.readTree(viewport));return command;}
    private com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingChainViewportCommands viewportWrites(){return new com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingChainViewportCommands(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,manager,policies,registry,clock,ZoneOffset.UTC,new tools.jackson.databind.ObjectMapper(),decisions::add);}
    @Test void chainViewportOwnCommandsReauthorizeReceiptsAndRetainMonotonicClearRevision()throws Exception {
        enableChainVersionCommands(false);var root=chainWrites(decisions::add).execute(false,"create",null,chainCommand("create",null));var version=versionWrites(decisions::addAll).execute(false,"create",root.id(),null,versionCommand(false,"create","0",null,"Original"));var service=viewportWrites();var input=viewportCommand("0","0","{\"x\":1,\"y\":2,\"scale\":0.8}");var result=service.execute(false,root.id(),version.id(),input);assertEquals("1",result.viewportRevision());assertEquals(result,service.execute(false,root.id(),version.id(),input));jdbc.update("INSERT INTO scheduling_chain_viewport(chain_version_id,tenant_id,user_id,viewport,revision) VALUES(?,21,'42','{\"x\":9,\"y\":9,\"scale\":1}',77)",version.id());
        var query=new com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingChainVersionQueries(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,manager,policies,registry,clock,ZoneOffset.UTC,decisions::addAll);assertEquals("1",query.read(false,root.id(),version.id()).viewportRevision());var clear=viewportCommand("0","1","null");assertEquals("2",service.execute(false,root.id(),version.id(),clear).viewportRevision());assertNull(query.read(false,root.id(),version.id()).viewport());assertEquals("2",query.read(false,root.id(),version.id()).viewportRevision());assertEquals("3",service.execute(false,root.id(),version.id(),viewportCommand("0","2","{\"x\":3,\"y\":4,\"scale\":1}")).viewportRevision());assertThrows(com.tiny.platform.infrastructure.scheduling.exception.SchedulingException.class,()->service.execute(false,root.id(),version.id(),input));assertEquals(77,jdbc.queryForObject("SELECT revision FROM scheduling_chain_viewport WHERE user_id='42'",Integer.class));assertEquals("0",jdbc.queryForObject("SELECT CAST(lock_version AS CHAR) FROM scheduling_chain_version WHERE id=?",String.class,version.id()));assertEquals("1",jdbc.queryForObject("SELECT CAST(revision AS CHAR) FROM scheduling_chain WHERE id=?",String.class,root.id()));
    }
    @Test void chainVersionHttpRetiresEveryPartialGraphRoute()throws Exception {
        enableChainVersionCommands(false);var legacy=mock(com.tiny.platform.infrastructure.scheduling.pbac.SchedulingRuntimeQueries.class);var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new com.tiny.platform.infrastructure.scheduling.controller.SchedulingController(legacy),new com.tiny.platform.infrastructure.scheduling.controller.SchedulingChainVersionCommandController(versionWrites(decisions::addAll))).build();
        for(String route:List.of("POST /scheduling/chain/1/version","PUT /scheduling/chain/1/version/2","GET /scheduling/chain/1/version/2","GET /scheduling/chain/1/version/list","POST /scheduling/chain/1/version/2/node","PUT /scheduling/chain/1/version/2/node/3","DELETE /scheduling/chain/1/version/2/node/3","GET /scheduling/chain/1/version/2/node/3","GET /scheduling/chain/1/version/2/nodes","GET /scheduling/chain/1/version/2/node/3/up","GET /scheduling/chain/1/version/2/node/3/down","POST /scheduling/chain/1/version/2/edge","DELETE /scheduling/chain/1/version/2/edge/4","GET /scheduling/chain/1/version/2/edges")){String[] parts=route.split(" ",2);mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request(org.springframework.http.HttpMethod.valueOf(parts[0]),parts[1]).contentType("application/json").content("{}")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());}verifyNoInteractions(legacy);
    }
    @Test void chainVersionQueryRejectsUnnormalizedDefinitionsAndMissingBoundaries()throws Exception {
        enableChainVersionCommands(false);var root=chainWrites(decisions::add).execute(false,"create",null,chainCommand("create",null));var version=versionWrites(decisions::addAll).execute(false,"create",root.id(),null,versionCommand(false,"create","0",null,"Original"));var query=new com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingChainVersionQueries(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,manager,policies,registry,clock,ZoneOffset.UTC,decisions::addAll);assertEquals(1,query.read(false,root.id(),version.id()).nodes().size());
        jdbc.update("UPDATE scheduling_chain_version SET definition='{\"editor\":\"diagram-js\",\"unknown\":true}' WHERE id=?",version.id());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.read(false,root.id(),version.id()));jdbc.update("UPDATE scheduling_chain_version SET definition='{\"editor\":\"diagram-js\"}' WHERE id=?",version.id());jdbc.update("DELETE FROM scheduling_chain_node WHERE chain_version_id=? AND node_type='START'",version.id());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.read(false,root.id(),version.id()));
    }
    @Test void chainViewportSourceRevocationRejectsOriginalReplayAndNewWrite()throws Exception {
        enableChainVersionCommands(true);var root=chainWrites(decisions::add).execute(true,"create",null,chainCommand("create",null));var version=versionWrites(decisions::addAll).execute(true,"create",root.id(),null,versionCommand(true,"create","0",null,"Original"));var service=viewportWrites();var input=viewportCommand("0","0","{\"x\":1,\"y\":2,\"scale\":1}");service.execute(true,root.id(),version.id(),input);jdbc.update("DELETE rp FROM role_permission rp JOIN permission p ON p.id=rp.permission_id WHERE p.permission_code='platform:scheduling:chain-viewport:update'");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(true,root.id(),version.id(),input));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(true,root.id(),version.id(),viewportCommand("0","1","null")));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_viewport_command",Integer.class));assertEquals(1,jdbc.queryForObject("SELECT revision FROM scheduling_chain_viewport",Integer.class));
    }
    @Test void chainVersionReplacementArchivesExactlyOneAndReauthorizesThatTransition()throws Exception {
        enableChainVersionCommands(false);var root=chainWrites(decisions::add).execute(false,"create",null,chainCommand("create",null));var service=versionWrites(decisions::addAll);var first=service.execute(false,"create",root.id(),null,versionCommand(false,"create","0",null,"First"));service.execute(false,"publish",root.id(),first.id(),versionCommand(false,"publish","1","0","First"));var second=service.execute(false,"create",root.id(),null,versionCommand(false,"create","2",null,"Second"));var publish=versionCommand(false,"publish","3","0","Second");var result=service.execute(false,"publish",root.id(),second.id(),publish);assertEquals(result,service.execute(false,"publish",root.id(),second.id(),publish));assertEquals("ARCHIVED",jdbc.queryForObject("SELECT status FROM scheduling_chain_version WHERE id=?",String.class,first.id()));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_version WHERE status='ACTIVE'",Integer.class));assertEquals("2",jdbc.queryForObject("SELECT CAST(lock_version AS CHAR) FROM scheduling_chain_version WHERE id=?",String.class,first.id()));jdbc.update("DELETE rp FROM role_permission rp JOIN permission p ON p.id=rp.permission_id WHERE p.permission_code='scheduling:chain-version:archive'");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(false,"publish",root.id(),second.id(),publish));assertEquals("4",jdbc.queryForObject("SELECT CAST(revision AS CHAR) FROM scheduling_chain WHERE id=?",String.class,root.id()));
    }
    @Test void chainVersionChangedChildrenAndTaskReferencesRequireTheirCurrentSources()throws Exception {
        enableChainVersionCommands(false);var root=chainWrites(decisions::add).execute(false,"create",null,chainCommand("create",null));var service=versionWrites(decisions::addAll);var initial=service.execute(false,"create",root.id(),null,versionCommand(false,"create","0",null,"Original"));jdbc.update("DELETE rp FROM role_permission rp JOIN permission p ON p.id=rp.permission_id WHERE p.permission_code='scheduling:chain-node:update'");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(false,"update",root.id(),initial.id(),versionCommand(false,"update","1","0","Changed")));assertEquals("0",jdbc.queryForObject("SELECT CAST(lock_version AS CHAR) FROM scheduling_chain_version WHERE id=?",String.class,initial.id()));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_version_command",Integer.class));jdbc.update("DELETE FROM role_permission WHERE permission_id=923");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(false,"create",root.id(),null,versionCommand(false,"create","1",null,"Second")));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_version",Integer.class));
    }
    @Test void chainVersionUuidPayloadAndAuditFailuresDoNotWritePartialState()throws Exception {
        enableChainVersionCommands(true);var root=chainWrites(decisions::add).execute(true,"create",null,chainCommand("create",null));var service=versionWrites(decisions::addAll);var create=versionCommand(true,"create","0",null,"Original");var initial=service.execute(true,"create",root.id(),null,create);((tools.jackson.databind.node.ObjectNode)create.get("graph").get("nodes").get(0)).put("name","Other");assertThrows(com.tiny.platform.infrastructure.scheduling.exception.SchedulingException.class,()->service.execute(true,"create",root.id(),null,create));assertThrows(IllegalStateException.class,()->versionWrites(records->{throw new IllegalStateException("audit unavailable");}).execute(true,"update",root.id(),initial.id(),versionCommand(true,"update","1","0","Changed")));assertEquals("0",jdbc.queryForObject("SELECT CAST(lock_version AS CHAR) FROM scheduling_chain_version WHERE id=?",String.class,initial.id()));assertEquals("1",jdbc.queryForObject("SELECT CAST(revision AS CHAR) FROM scheduling_chain WHERE id=?",String.class,root.id()));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_version_command",Integer.class));
    }

    private void enableChainCommands(boolean platform)throws Exception {enableChainCommands(platform,false);}
    private void enableChainCommands(boolean platform,boolean shared)throws Exception {
        if(!shared)enableSchedulingTask(platform,false);
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='scheduling_chain_command'",Integer.class)==0){
        jdbc.execute("CREATE TABLE IF NOT EXISTS scheduling_chain(id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT,code VARCHAR(128),name VARCHAR(128),description TEXT,enabled BOOLEAN,execution_authority_until DATETIME(6),cron_expression VARCHAR(120),cron_timezone VARCHAR(64),fixed_rate_seconds INT,execution_strategy VARCHAR(32),misfire_strategy VARCHAR(32),failure_schedule_strategy VARCHAR(32),chain_params JSON,parameter_strategy VARCHAR(32),batch_date_offset INT,created_by VARCHAR(128),created_at DATETIME,updated_at DATETIME)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS scheduling_chain_version(id BIGINT PRIMARY KEY,chain_id BIGINT NOT NULL,tenant_id BIGINT,status VARCHAR(32),version_no INT)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS scheduling_chain_run(id BIGINT PRIMARY KEY,chain_id BIGINT NOT NULL,tenant_id BIGINT)");
        if(shared)jdbc.update("INSERT INTO scheduling_chain(id,tenant_id,code,name,enabled,cron_timezone,execution_strategy,misfire_strategy,failure_schedule_strategy,chain_params,parameter_strategy,batch_date_offset,created_by,created_at,updated_at) SELECT DISTINCT r.chain_id,r.tenant_id,CONCAT('run-root-',r.chain_id),'Run fixture root',0,'UTC','NEW','DO_NOTHING','CONTINUE','{}','MERGE',0,'70007','2026-01-01','2026-01-01' FROM scheduling_chain_run r WHERE NOT EXISTS(SELECT 1 FROM scheduling_chain c WHERE c.id=r.chain_id)");
        var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/380-pbac-chain-command-state.yaml");migration.afterPropertiesSet();
        }
        var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());int permission=platform?956:950;var scope=new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":"21");
        for(String verb:List.of("list","read","create","update","delete","activate")) {String action=((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((verb))){case "false|list" -> Set.of("tenant.scheduling.chain.list"); case "false|read" -> Set.of("tenant.scheduling.chain.read"); case "false|activate" -> Set.of("tenant.scheduling.chain.activate"); case "false|delete" -> Set.of("tenant.scheduling.chain.delete"); case "false|update" -> Set.of("tenant.scheduling.chain.update"); case "false|create" -> Set.of("tenant.scheduling.chain.create"); case "true|list" -> Set.of("platform.scheduling.chain.list"); case "true|read" -> Set.of("platform.scheduling.chain.read"); case "true|activate" -> Set.of("platform.scheduling.chain.activate"); case "true|delete" -> Set.of("platform.scheduling.chain.delete"); case "true|update" -> Set.of("platform.scheduling.chain.update"); case "true|create" -> Set.of("platform.scheduling.chain.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());jdbc.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(?,?,TRUE,?)",permission,action,platform?0:21);if(shared){jdbc.update("UPDATE permission SET tenant_id=? WHERE id=?",platform?null:21L,permission);jdbc.update("INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(?,?,?)",platform?1:70001,permission++,platform?null:21L);}else jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES(?,?,?)",platform?1:70001,permission++,platform?0:21);rules.add(new PolicyModel.Policy((platform?"platform":"tenant")+"-chain-"+verb,scope,action,"scheduling-chain",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));}
        policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture");if(platform)login();
    }
    private tools.jackson.databind.node.ObjectNode chainCommand(String verb,String revision) {
        var mapper=new tools.jackson.databind.ObjectMapper();var node=mapper.createObjectNode();node.put("commandId",UUID.randomUUID().toString());if(!verb.equals("create"))node.put("expectedRevision",revision);
        if(!verb.equals("delete"))node.set("definition",mapper.readTree("""
            {"code":"new-chain","name":"New chain","description":"private body","enabled":false,
             "cronExpression":null,"cronTimezone":"UTC","fixedRateSeconds":null,"executionStrategy":"NEW",
             "misfireStrategy":"DO_NOTHING","failureScheduleStrategy":"CONTINUE","chainParams":"{}",
             "parameterStrategy":"MERGE","batchDateOffset":0,"executionAuthorityUntil":null}
            """));return node;
    }
    private com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingChainCommands chainWrites(java.util.function.Consumer<PbacExecutionService.AuditRecord> audit){
        if(nativeSchedulingConsent!=null)ensureOwnedGraphDelegationSchema();
        var commands=new com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingChainCommands(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,manager,policies,registry,clock,ZoneOffset.UTC,new tools.jackson.databind.ObjectMapper(),(id,tenant)->{},audit);if(nativeSchedulingConsent!=null)commands.setScheduleAuthorization(c->nativeSchedulingConsent.establishChainSchedule(c.chainId(),c.tenantId(),c.subjectId(),c.commandId(),c.enabled(),c.executionAuthorityUntil()));return commands;}
    private com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingChainQueries chainReads(){return new com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingChainQueries(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,manager,policies,registry,clock,ZoneOffset.UTC,decisions::addAll);}
    @Test void chainCommandsCommitRevisionOutboxAndReauthorizeReceipts()throws Exception {
        enableChainCommands(false);var service=chainWrites(decisions::add);var create=chainCommand("create",null);var result=service.execute(false,"create",null,create);assertEquals(result,service.execute(false,"create",null,create));assertEquals("70007",jdbc.queryForObject("SELECT created_by FROM scheduling_chain WHERE id=?",String.class,result.id()));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_reconcile",Integer.class));
        var update=chainCommand("update","0");var changed=service.execute(false,"update",result.id(),update);assertEquals("1",changed.revision());assertEquals(changed,service.execute(false,"update",result.id(),update));assertThrows(com.tiny.platform.infrastructure.scheduling.exception.SchedulingException.class,()->service.execute(false,"update",result.id(),chainCommand("update","0")));
        var delete=chainCommand("delete","1");assertEquals(service.execute(false,"delete",result.id(),delete),service.execute(false,"delete",result.id(),delete));assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_reconcile",Integer.class));jdbc.update("DELETE FROM role_permission WHERE permission_id=954");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(false,"delete",result.id(),delete));
    }
    @Test void chainCommandsActivationRevocationCannotBeBypassedByReplayAndDisableRemainsAllowed()throws Exception {
        enableChainCommands(false);enableNativeSchedulingConsent(false);var service=chainWrites(decisions::add);var create=chainCommand("create",null);var definition=(tools.jackson.databind.node.ObjectNode)create.get("definition");definition.put("executionAuthorityUntil",clock.instant().plusSeconds(86400).toString()).put("enabled",true).put("fixedRateSeconds",10);var result=service.execute(false,"create",null,create);jdbc.update("DELETE FROM role_permission WHERE permission_id=955");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(false,"create",null,create));var update=chainCommand("update","0");update.set("definition",definition.deepCopy());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(false,"update",result.id(),update));((tools.jackson.databind.node.ObjectNode)update.get("definition")).put("enabled",false).putNull("executionAuthorityUntil");assertEquals("1",service.execute(false,"update",result.id(),update).revision());
    }
    @Test void chainCommandsRollbackAuditFailureAndRejectOuterTransactions()throws Exception {
        enableChainCommands(true);assertThrows(IllegalStateException.class,()->chainWrites(record->{throw new IllegalStateException("audit unavailable");}).execute(true,"create",null,chainCommand("create",null)));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_command",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_reconcile",Integer.class));assertThrows(IllegalStateException.class,()->transactions.execute(tx->chainWrites(decisions::add).execute(true,"create",null,chainCommand("create",null))));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->chainWrites(decisions::add).execute(false,"create",null,chainCommand("create",null)));
    }
    @Test void chainReferencesPreventDeletionAndForeignKeysPreventOrphans()throws Exception {
        enableChainCommands(false);var service=chainWrites(decisions::add);var result=service.execute(false,"create",null,chainCommand("create",null));for(String table:List.of("scheduling_chain_version","scheduling_chain_run")){jdbc.update("INSERT INTO "+table+"(id,chain_id,tenant_id) VALUES(1,?,21)",result.id());assertThrows(com.tiny.platform.infrastructure.scheduling.exception.SchedulingException.class,()->service.execute(false,"delete",result.id(),chainCommand("delete","0")));jdbc.update("DELETE FROM "+table);}service.execute(false,"delete",result.id(),chainCommand("delete","0"));assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->jdbc.update("INSERT INTO scheduling_chain_version(id,chain_id) VALUES(2,?)",result.id()));
    }
    @Test void chainReadIsIndependentAndListOmitsPrivateBody()throws Exception {
        enableChainCommands(false);var result=chainWrites(decisions::add).execute(false,"create",null,chainCommand("create",null));var query=chainReads();var page=query.list(false,null,null,0,10);assertEquals("1",page.totalElements());String body=new tools.jackson.databind.ObjectMapper().writeValueAsString(page);assertFalse(body.contains("description"));assertFalse(body.contains("chainParams"));assertEquals("private body",query.read(false,result.id()).description());jdbc.update("DELETE FROM role_permission WHERE permission_id=951");assertEquals("1",query.list(false,null,null,0,10).totalElements());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.read(false,result.id()));
    }
    @Test void chainBodyBudgetRejectsLegacyRowsBeforeCommandReceipt()throws Exception {
        enableChainCommands(false);var service=chainWrites(decisions::add);var result=service.execute(false,"create",null,chainCommand("create",null));jdbc.update("UPDATE scheduling_chain SET chain_params=JSON_OBJECT('large',REPEAT('x',65537)) WHERE id=?",result.id());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(false,"update",result.id(),chainCommand("update","0")));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.execute(false,"delete",result.id(),chainCommand("delete","0")));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_command",Integer.class));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->chainReads().read(false,result.id()));
    }

    @Test void chainProjectionRetriesDurablyWithoutApplyingFailedEvent()throws Exception {
        enableChainVersionCommands(false);enableNativeSchedulingConsent(false);var create=chainCommand("create",null);((tools.jackson.databind.node.ObjectNode)create.get("definition")).put("executionAuthorityUntil",clock.instant().plusSeconds(86400).toString()).put("enabled",true).put("fixedRateSeconds",10);var result=chainWrites(decisions::add).execute(false,"create",null,create);var versionWrites=versionWrites(decisions::addAll);var createdVersion=versionWrites.execute(false,"create",result.id(),null,versionCommand(false,"create","0",null,"Recovery"));versionWrites.execute(false,"publish",result.id(),createdVersion.id(),versionCommand(false,"publish","1","0","Recovery"));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_schedule_authorization",Integer.class));long retainedEvent=jdbc.queryForObject("SELECT MIN(id) FROM scheduling_chain_reconcile",Long.class);jdbc.update("DELETE FROM scheduling_chain_reconcile WHERE id<>?",retainedEvent);
        var quartz=mock(com.tiny.platform.infrastructure.scheduling.service.QuartzSchedulerService.class);doThrow(new org.quartz.SchedulerException("fixture failure")).doNothing().when(quartz).createOrUpdateChainJob(any(),any(),any());var projection=new com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingChainReconciler(source,manager,quartz,clock,ZoneOffset.UTC,nativeScheduleRecovery);long event=jdbc.queryForObject("SELECT id FROM scheduling_chain_reconcile",Long.class);
        projection.reconcileDue();assertEquals("PENDING",jdbc.queryForObject("SELECT status FROM scheduling_chain_reconcile WHERE id=?",String.class,event));assertEquals(1,jdbc.queryForObject("SELECT attempts FROM scheduling_chain_reconcile WHERE id=?",Integer.class,event));assertNull(jdbc.queryForObject("SELECT applied_at FROM scheduling_chain_reconcile WHERE id=?",java.sql.Timestamp.class,event));projection.reconcile(event,Long.parseLong(result.id()));assertEquals("APPLIED",jdbc.queryForObject("SELECT status FROM scheduling_chain_reconcile WHERE id=?",String.class,event));projection.reconcile(event,Long.parseLong(result.id()));verify(quartz,times(2)).createOrUpdateChainJob(any(),any(),any());
    }
    @Test void chainProjectionDisablesMissingRootAndRefusesAmbiguousActiveVersions()throws Exception {
        enableChainCommands(false);enableNativeSchedulingConsent(false);var service=chainWrites(decisions::add);var create=chainCommand("create",null);((tools.jackson.databind.node.ObjectNode)create.get("definition")).put("executionAuthorityUntil",clock.instant().plusSeconds(86400).toString()).put("enabled",true).put("fixedRateSeconds",10);var result=service.execute(false,"create",null,create);jdbc.update("INSERT INTO scheduling_chain_version(id,chain_id,tenant_id,status,version_no) VALUES(1,?,21,'ACTIVE',1),(2,?,21,'ACTIVE',2)",result.id(),result.id());var quartz=mock(com.tiny.platform.infrastructure.scheduling.service.QuartzSchedulerService.class);var projection=new com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingChainReconciler(source,manager,quartz,clock,ZoneOffset.UTC,nativeScheduleRecovery);long event=jdbc.queryForObject("SELECT id FROM scheduling_chain_reconcile",Long.class);assertThrows(IllegalStateException.class,()->projection.reconcile(event,Long.parseLong(result.id())));verifyNoInteractions(quartz);jdbc.update("DELETE FROM scheduling_chain_version");jdbc.update("DELETE FROM scheduling_chain WHERE id=?",result.id());projection.reconcile(event,Long.parseLong(result.id()));verify(quartz).deleteChainJob(Long.parseLong(result.id()));assertEquals("APPLIED",jdbc.queryForObject("SELECT status FROM scheduling_chain_reconcile WHERE id=?",String.class,event));assertThrows(IllegalStateException.class,()->transactions.execute(tx->{projection.reconcile(event,Long.parseLong(result.id()));return null;}));
    }
    @Test void chainCarriersRetireOldRootsWithoutGrantingAnyRole()throws Exception {
        menuCarrierMigration(false);for(String method:List.of("POST","PUT","DELETE","GET"))jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(21,'TENANT',?,?,1)",method.equals("POST")?"/scheduling/chain":"/scheduling/chain/{id}",method);jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,uri,method,required_permission_id) VALUES(21,'TENANT','/scheduling/chain/list','GET',1)");int before=jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class);for(int i=0;i<2;i++){var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/381-pbac-chain-root-carriers.yaml");migration.afterPropertiesSet();}assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint WHERE uri IN('/scheduling/chain','/scheduling/chain/{id}','/scheduling/chain/list')",Integer.class));assertEquals(10,jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id WHERE e.uri IN('/sys/scheduling/chains','/platform/scheduling/chains','/sys/scheduling/chains/{id}','/platform/scheduling/chains/{id}') AND (e.tenant_id=21 OR e.tenant_id IS NULL)",Integer.class));assertEquals(before,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class));
    }

    @Test void chainProposedDefinitionDenyRollsBackAndNewPolicyRejectsReceipt()throws Exception {
        enableChainCommands(false);var service=chainWrites(decisions::add);var create=chainCommand("create",null);var result=service.execute(false,"create",null,create);var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21");rules.add(new PolicyModel.Policy("deny-chain-name",scope,"scheduling:chain:update","scheduling-chain",PolicyModel.Effect.DENY,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("proposedName"))),new PolicyModel.Text("Blocked")),Set.of()));rules.add(new PolicyModel.Policy("deny-chain-replay",scope,"scheduling:chain:create","scheduling-chain",PolicyModel.Effect.DENY,new PolicyModel.Constant(true),Set.of()));policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture");var update=chainCommand("update","0");((tools.jackson.databind.node.ObjectNode)update.get("definition")).put("name","Blocked");assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.execute(false,"update",result.id(),update));assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.execute(false,"create",null,create));assertEquals("New chain",jdbc.queryForObject("SELECT name FROM scheduling_chain WHERE id=?",String.class,result.id()));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_command",Integer.class));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_reconcile",Integer.class));
    }
    @Test void chainQueriesFilterBeforeCountAndPaginationAndHideForeignScope()throws Exception {
        enableChainCommands(false);var service=chainWrites(decisions::add);var first=service.execute(false,"create",null,chainCommand("create",null));var hidden=chainCommand("create",null);((tools.jackson.databind.node.ObjectNode)hidden.get("definition")).put("code","hidden-chain");service.execute(false,"create",null,hidden);var foreign=chainCommand("create",null);((tools.jackson.databind.node.ObjectNode)foreign.get("definition")).put("code","foreign-chain");var foreignResult=service.execute(false,"create",null,foreign);jdbc.update("UPDATE scheduling_chain SET tenant_id=22 WHERE id=?",foreignResult.id());var active=transactions.execute(tx->policies.readActiveForExecution());var rules=new ArrayList<>(active.policies());for(String verb:List.of("list","read"))rules.add(new PolicyModel.Policy("deny-hidden-chain-"+verb,new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"21"),"scheduling:chain:"+verb,"scheduling-chain",PolicyModel.Effect.DENY,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("code"))),new PolicyModel.Text("hidden-chain")),Set.of()));policies.bootstrapIsolatedValidation(active.epoch(),new PolicyRelease(active.epoch()+1,rules,active.platformConstraints()),"fixture");var query=chainReads();assertEquals("1",query.list(false,null,null,0,1).totalElements());assertEquals(first.id(),query.list(false,null,null,0,1).content().getFirst().get("id"));assertTrue(query.list(false,null,null,1,1).content().isEmpty());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->query.read(false,foreignResult.id()));assertThrows(IllegalStateException.class,()->transactions.execute(tx->query.list(false,null,null,0,10)));
    }

    @Test void chainCommandsRejectExpiredAuthorityAndReusedUuidWithChangedDefinition()throws Exception {
        enableChainCommands(true);var input=chainCommand("create",null);var service=chainWrites(decisions::add);var result=service.execute(true,"create",null,input);((tools.jackson.databind.node.ObjectNode)input.get("definition")).put("name","Different");assertThrows(com.tiny.platform.infrastructure.scheduling.exception.SchedulingException.class,()->service.execute(true,"create",null,input));var seen=new java.util.concurrent.atomic.AtomicInteger();assertThrows(RuntimeException.class,()->chainWrites(record->{if(seen.incrementAndGet()==2)clock.advance();}).execute(true,"update",result.id(),chainCommand("update","0")));assertEquals(0L,jdbc.queryForObject("SELECT revision FROM scheduling_chain WHERE id=?",Long.class,result.id()));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_command",Integer.class));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_reconcile",Integer.class));
    }

    @Test void tenantCompositeSourceFenceRequiresEveryActionAndPreservesAssociations()throws Exception {
        enableChainCommands(false);var owner=new TransactionTemplate(manager);owner.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);var fence=new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence(source,ZoneOffset.UTC,clock);var actions=Set.of("scheduling:chain:create","scheduling:chain:update");var grants=owner.execute(tx->fence.executeActions(70007,21,actions,sources->sources.grants()));assertNotNull(grants);assertEquals(actions,grants.stream().map(com.tiny.platform.identityaccess.application.port.TenantRoleGrantReader.GrantView::action).collect(java.util.stream.Collectors.toSet()));assertTrue(grants.stream().allMatch(grant->grant.subjectId()==70007&&grant.tenantId()==21&&grant.effectiveRoleId()==70001));jdbc.update("DELETE FROM role_permission WHERE permission_id=953");var entered=new java.util.concurrent.atomic.AtomicBoolean();assertThrows(com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence.SourceRejected.class,()->owner.execute(tx->fence.executeActions(70007,21,actions,sources->{entered.set(true);return true;})));assertFalse(entered.get());
    }
    @Test void platformCompositeSourceFenceRejectsIncompleteCurrentAuthority()throws Exception {
        enableChainCommands(true);var owner=new TransactionTemplate(manager);owner.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);var fence=new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence(source,ZoneOffset.UTC,clock);var actions=Set.of("platform:scheduling:chain:create","platform:scheduling:chain:update");assertEquals(2,owner.execute(tx->fence.executeActions(7,actions,sources->sources.grants().size())).intValue());jdbc.update("DELETE FROM role_permission WHERE permission_id=959");assertThrows(com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence.SourceRejected.class,()->owner.execute(tx->fence.executeActions(7,actions,sources->true)));assertThrows(IllegalStateException.class,()->fence.executeActions(7,actions,sources->true));assertThrows(IllegalArgumentException.class,()->owner.execute(tx->fence.executeActions(7,Set.of(),sources->true)));
    }

}
