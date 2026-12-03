package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import com.tiny.platform.accesscontrol.application.pbac.AuthorizationFacts;
import com.tiny.platform.accesscontrol.application.pbac.PolicyPublication;

import com.tiny.platform.accesscontrol.domain.pbac.AttributeSchema;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import liquibase.integration.spring.SpringLiquibase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Explicit real-MySQL test; default Surefire *Test discovery does not run this suite. */
class JdbcPolicyReleaseStoreMySqlIT {
    private static final String ACTION = "workflow:task:approve";
    private static final Instant NOW = Instant.parse("2026-09-20T00:00:00Z");
    private static final PolicyModel.Scope TENANT = new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT, "1");
    private final OperationRegistry registry = OperationRegistry.aggregate(List.of(
        new OperationRegistry.Module("task", List.of(new OperationRegistry.Operation(ACTION, "task", Set.of("task.approve"), new AttributeSchema(Map.of())))),
        new OperationRegistry.Module("publication", PolicyPublication.operations(com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations())));
    private String ownedDatabase;
    private JdbcTemplate admin;
    private JdbcTemplate jdbc;
    private DriverManagerDataSource dataSource;
    private JdbcPolicyReleaseStore nodeA;
    private JdbcPolicyReleaseStore nodeB;

    @BeforeEach
    void createOwnedDatabaseAndRunRealSpringLiquibase() throws Exception {
        String password = env("DB_PASSWORD", System.getenv("E2E_DB_PASSWORD"));
        if (password == null || password.isBlank()) { throw new IllegalStateException("DB_PASSWORD required"); }
        String base = "jdbc:mysql://" + env("DB_HOST", "127.0.0.1") + ":" + env("DB_PORT", "3306") + "/";
        String options = "?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC";
        String user = env("DB_USER", "root");
        admin = new JdbcTemplate(new DriverManagerDataSource(base + options, user, password));
        String candidate = "tp_pbac_" + UUID.randomUUID().toString().replace("-", "");
        admin.execute("CREATE DATABASE `" + candidate + "`");
        ownedDatabase = candidate;
        dataSource = new DriverManagerDataSource(base + candidate + options, user, password);
        jdbc = new JdbcTemplate(dataSource);
        migrate();
        nodeA = new JdbcPolicyReleaseStore(dataSource, registry, Set.of());
        nodeB = new JdbcPolicyReleaseStore(dataSource, registry, Set.of());
    }

    private void migrate() throws Exception {
        Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (root != null && !Files.exists(root.resolve("tiny-platform-boot/src/main/resources/db/changelog"))) {
            root = root.getParent();
        }
        if (root == null) { throw new IllegalStateException("Repository root not found"); }
        SpringLiquibase liquibase = new SpringLiquibase();
        liquibase.setDataSource(dataSource);
        liquibase.setChangeLog(root.resolve("tiny-platform-boot/src/main/resources/db/changelog/279-pbac-policy-release.yaml")
            .toUri().toString());
        liquibase.afterPropertiesSet();
        liquibase.setChangeLog(root.resolve("tiny-platform-boot/src/main/resources/db/changelog/297-pbac-policy-consumer.yaml")
            .toUri().toString());
        liquibase.afterPropertiesSet();
    }

    @AfterEach
    void removeOnlyOwnedDatabase() {
        if (ownedDatabase != null && ownedDatabase.matches("tp_pbac_[a-f0-9]{32}")) {
            admin.execute("DROP DATABASE `" + ownedDatabase + "`");
        }
    }

    private PolicyRelease release(long epoch, boolean prohibited) {
        var policy = new PolicyModel.Policy("allow", TENANT, ACTION, "task", PolicyModel.Effect.ALLOW,
            new PolicyModel.Constant(true), Set.of());
        var constraints = prohibited ? List.of(new PolicyModel.PlatformConstraint("ban", ACTION, "task",
            new PolicyModel.Constant(true))) : List.<PolicyModel.PlatformConstraint>of();
        return new PolicyRelease(epoch, List.of(policy), constraints);
    }

    @Test void onboardingPolicyInitializationCommitsAtomicallyAndPreservesExistingConstraints(){
        nodeA.bootstrapIsolatedValidation(0,release(1,true),"fixture");
        var manager=new DataSourceTransactionManager(dataSource);var transaction=new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        var target=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"2");
        var fragment=List.of(new PolicyModel.Policy("tenant-2-deny",target,ACTION,"task",PolicyModel.Effect.DENY,new PolicyModel.Constant(true),Set.of()));
        var calls=new AtomicInteger();
        assertThrows(IllegalStateException.class,()->transaction.execute(status->nodeA.instantiateTenantPolicies(1,target,fragment,"123",(scope,digest,now)->{
            if(calls.incrementAndGet()==2)throw new IllegalStateException("authority revoked before commit");
        },Clock.fixed(NOW,ZoneOffset.UTC))));
        assertEquals(1,nodeB.readActive().epoch());assertEquals(1,nodeB.readActive().policies().size());
        var publication=transaction.execute(status->nodeA.instantiateTenantPolicies(1,target,fragment,"123",(scope,digest,now)->assertEquals(target,scope),Clock.fixed(NOW,ZoneOffset.UTC)));
        assertEquals(2,publication.epoch());assertEquals(release(1,true).platformConstraints(),nodeB.readActive().platformConstraints());
        assertEquals(2,nodeB.readActive().policies().size());
        assertThrows(IllegalStateException.class,()->transaction.execute(status->nodeA.instantiateTenantPolicies(2,target,fragment,"123",(scope,digest,now)->{},Clock.fixed(NOW,ZoneOffset.UTC))));
        assertThrows(IllegalStateException.class,()->nodeA.instantiateTenantPolicies(2,target,fragment,"123",(scope,digest,now)->{},Clock.fixed(NOW,ZoneOffset.UTC)));
    }

    @Test void emptyTenantDenyFragmentHasAtomicOnceOnlyInitializationReceipt() {
        nodeA.bootstrapIsolatedValidation(0,release(1,false),"fixture");
        var transaction=new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        var target=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"3");
        var publication=transaction.execute(status->nodeA.instantiateTenantPolicies(1,target,List.of(),"123",(scope,digest,now)->{},Clock.fixed(NOW,ZoneOffset.UTC)));
        assertEquals(2,publication.epoch());
        assertEquals(release(1,false).policies(),nodeB.readActive().policies());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_tenant_policy_initialization WHERE tenant_id=3",Integer.class));
        assertThrows(IllegalStateException.class,()->transaction.execute(status->nodeA.instantiateTenantPolicies(2,target,List.of(),"123",(scope,digest,now)->{},Clock.fixed(NOW,ZoneOffset.UTC))));
        assertEquals(2,nodeB.readActive().epoch());
    }

    @Test
    void durableConsumerResumesOnAnotherNodeAndDoesNotRedeliverCommittedBatch() {
        nodeA.bootstrapIsolatedValidation(0, release(1, false), "fixture");
        nodeA.bootstrapIsolatedValidation(1, release(2, true), "fixture");
        jdbc.execute("CREATE TABLE projection (epoch BIGINT PRIMARY KEY)");
        JdbcPolicyReleaseStore.PublicationProjection projection = (event, document) -> {
            assertEquals(event.epoch(), document.epoch());
            jdbc.update("INSERT INTO projection VALUES (?)", event.epoch());
        };
        assertEquals(new JdbcPolicyReleaseStore.Consumption(1, 1), nodeA.consumePublications("menu-projection", 1, projection));
        assertEquals(new JdbcPolicyReleaseStore.Consumption(2, 1), nodeB.consumePublications("menu-projection", 100, projection));
        assertEquals(new JdbcPolicyReleaseStore.Consumption(2, 0), nodeA.consumePublications("menu-projection", 100, projection));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM projection", Integer.class));
    }

    @Test
    void failedProjectionRollsBackBothBusinessRowsAndCursorThenReplays() {
        nodeA.bootstrapIsolatedValidation(0, release(1, false), "fixture");
        nodeA.bootstrapIsolatedValidation(1, release(2, true), "fixture");
        jdbc.execute("CREATE TABLE projection (epoch BIGINT PRIMARY KEY)");
        assertThrows(IllegalStateException.class, () -> nodeA.consumePublications("menu-projection", 100, (event, document) -> {
            jdbc.update("INSERT INTO projection VALUES (?)", event.epoch());
            if (event.epoch() == 2) { throw new IllegalStateException("Projection unavailable"); }
        }));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM projection", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM pbac_policy_consumer", Integer.class));
        assertEquals(new JdbcPolicyReleaseStore.Consumption(2, 2), nodeB.consumePublications("menu-projection", 100,
            (event, document) -> jdbc.update("INSERT INTO projection VALUES (?)", event.epoch())));
    }

    @Test
    void concurrentWorkersWithSameConsumerCannotApplyOnePublicationTwice() throws Exception {
        nodeA.bootstrapIsolatedValidation(0, release(1, false), "fixture");
        jdbc.execute("CREATE TABLE projection (epoch BIGINT PRIMARY KEY)");
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> nodeA.consumePublications("menu-projection", 10, (event, document) -> {
                started.countDown();
                try {
                    if (!resume.await(5, TimeUnit.SECONDS)) { throw new IllegalStateException("Test worker timeout"); }
                } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
                jdbc.update("INSERT INTO projection VALUES (?)", event.epoch());
            }));
            org.junit.jupiter.api.Assertions.assertTrue(started.await(5, TimeUnit.SECONDS));
            var second = workers.submit(() -> nodeB.consumePublications("menu-projection", 10,
                (event, document) -> jdbc.update("INSERT INTO projection VALUES (?)", event.epoch())));
            resume.countDown();
            assertEquals(1, first.get(10, TimeUnit.SECONDS).applied());
            assertEquals(0, second.get(10, TimeUnit.SECONDS).applied());
        } finally { resume.countDown(); }
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM projection", Integer.class));
    }

    @Test
    void consumerRejectsCorruptLogBeforeAnyProjectionCallback() {
        nodeA.bootstrapIsolatedValidation(0, release(1, false), "fixture");
        nodeA.bootstrapIsolatedValidation(1, release(2, true), "fixture");
        jdbc.update("UPDATE pbac_policy_release SET digest=? WHERE epoch=2", "0".repeat(64));
        AtomicInteger calls = new AtomicInteger();
        assertThrows(IllegalStateException.class, () -> nodeA.consumePublications("menu-projection", 100,
            (event, document) -> calls.incrementAndGet()));
        assertEquals(0, calls.get());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM pbac_policy_consumer", Integer.class));
    }

    @Test
    void consumerRejectsMissingEpochAndCursorAheadOfAuthority() {
        nodeA.bootstrapIsolatedValidation(0, release(1, false), "fixture");
        nodeA.bootstrapIsolatedValidation(1, release(2, true), "fixture");
        jdbc.update("DELETE FROM pbac_policy_release WHERE epoch=1");
        assertThrows(IllegalStateException.class, () -> nodeA.consumePublications("menu-projection", 100,
            (event, document) -> { throw new AssertionError("Incomplete stream must not project"); }));
        jdbc.update("INSERT INTO pbac_policy_consumer VALUES ('menu-projection', 3)");
        assertThrows(IllegalStateException.class, () -> nodeA.consumePublications("menu-projection", 100,
            (event, document) -> { throw new AssertionError("Future cursor must not project"); }));
    }

    private PolicyRelease governedRelease(long epoch, boolean prohibited) {
        var policies = new java.util.ArrayList<>(release(epoch, prohibited).policies());
        for (String action : PolicyPublication.ACTIONS(com.tiny.platform.testsupport.OperationConfigurationFixture.load())) {
            policies.add(new PolicyModel.Policy(action, PolicyPublication.PLATFORM, action, PolicyPublication.RESOURCE,
                PolicyModel.Effect.ALLOW, new PolicyModel.Constant(true), Set.of()));
        }
        return new PolicyRelease(epoch, policies, release(epoch, prohibited).platformConstraints());
    }

    private PolicyPublication.Actor publisher(String id, String action, boolean granted) {
        return new PolicyPublication.Actor(new PolicyModel.Request(id, PolicyPublication.PLATFORM, PolicyPublication.PLATFORM,
            action, PolicyPublication.RESOURCE, true, Map.of(), NOW), granted ? List.of(new PolicyModel.Grant(
            id, "source-" + id, id, PolicyPublication.PLATFORM, action, PolicyPublication.RESOURCE,
            new PolicyModel.Constant(true), NOW.minusSeconds(1), NOW.plusSeconds(60))) : List.of());
    }

    @Test
    void governedPublicationUsesCurrentReleaseAndIndependentCurrentAuthorities() {
        nodeA.bootstrapIsolatedValidation(0, governedRelease(1, false), "fixture");
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        nodeA.publishGoverned(1, governedRelease(2, true), (epoch, digest) -> new PolicyPublication.Evidence(
            digest, epoch, publisher("author", PolicyPublication.PROPOSE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()), true),
            publisher("reviewer", PolicyPublication.APPROVE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()), true), NOW, NOW.plusSeconds(5)), clock);
        assertEquals(2, nodeB.readActive().epoch());
        assertEquals("reviewer", jdbc.queryForObject("SELECT actor_id FROM pbac_policy_release WHERE epoch=2", String.class));
        assertThrows(SecurityException.class, () -> nodeA.publishGoverned(2, governedRelease(3, false),
            (epoch, digest) -> new PolicyPublication.Evidence(digest, epoch, publisher("author", PolicyPublication.PROPOSE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()), true),
                publisher("reviewer", PolicyPublication.APPROVE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()), false), NOW, NOW.plusSeconds(5)), clock));
        assertEquals(2, nodeB.readActive().epoch());
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM pbac_policy_release", Integer.class));
    }

    @Test
    void governedPublicationCannotChangeItsOwnControlPlaneAndRollsBackEvidenceWrites() {
        nodeA.bootstrapIsolatedValidation(0, governedRelease(1, false), "fixture");
        jdbc.execute("CREATE TABLE publication_evidence_probe (id BIGINT PRIMARY KEY)");
        assertThrows(SecurityException.class, () -> nodeA.publishGoverned(1, release(2, true), (epoch, digest) -> {
            jdbc.update("INSERT INTO publication_evidence_probe VALUES (1)");
            return new PolicyPublication.Evidence(digest, epoch, publisher("author", PolicyPublication.PROPOSE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()), true),
                publisher("reviewer", PolicyPublication.APPROVE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()), true), NOW, NOW.plusSeconds(5));
        }, Clock.fixed(NOW, ZoneOffset.UTC)));
        assertEquals(1, nodeB.readActive().epoch());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM publication_evidence_probe", Integer.class));
    }

    @Test
    void secondNodeObservesPublishedDenyWithoutCacheOrRestart() throws Exception {
        assertThrows(IllegalStateException.class, nodeA::readActive);
        assertEquals(0, nodeA.currentPolicyEpoch());
        nodeA.bootstrapIsolatedValidation(0, release(1, false), "platform-publisher");
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        var snapshotSource = new JdbcPolicySnapshotSource(nodeB, registry, Set.of(), invocation -> {
            var request = new PolicyModel.Request("user", TENANT, TENANT, ACTION, "task", true, Map.of(), NOW);
            var grant = new PolicyModel.Grant("grant", "source", "user", TENANT, ACTION, "task",
                new PolicyModel.Constant(true), NOW.minusSeconds(1), NOW.plusSeconds(10));
            return new AuthorizationFacts(invocation.resourceId(), request, List.of(grant),
                NOW.plusSeconds(1));
        }, clock, Duration.ofSeconds(1));
        var execution = new PbacExecutionService(registry, snapshotSource, clock, record -> {}, Map.of());
        var invocation = new PbacExecutionService.Invocation("task.approve", "task-1");
        AtomicInteger executed = new AtomicInteger();
        assertEquals(1, execution.execute(invocation, executed::incrementAndGet));
        nodeA.bootstrapIsolatedValidation(1, release(2, true), "platform-publisher");
        assertThrows(PbacExecutionService.AuthorizationRejected.class,
            () -> execution.execute(invocation, executed::incrementAndGet));
        assertEquals(1, executed.get());
        migrate();
        assertEquals(2, nodeB.readActive().epoch());
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM DATABASECHANGELOG", Integer.class));
    }

    @Test
    void publicationDuringFactLoadingRejectsMixedSnapshot() {
        nodeA.bootstrapIsolatedValidation(0, release(1, false), "actor");
        var source = new JdbcPolicySnapshotSource(nodeB, registry, Set.of(), invocation -> {
            nodeA.bootstrapIsolatedValidation(1, release(2, true), "actor");
            return new AuthorizationFacts(invocation.resourceId(),
                new PolicyModel.Request("user", TENANT, TENANT, ACTION, "task", true, Map.of(), NOW),
                List.of(), NOW.plusSeconds(1));
        }, Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofSeconds(1));
        assertThrows(IllegalStateException.class,
            () -> source.load(new PbacExecutionService.Invocation("task.approve", "task-1")));
    }

    @Test
    void concurrentPublishersCannotOverwriteEachOtherOrLeaveOrphans() throws Exception {
        nodeA.bootstrapIsolatedValidation(0, release(1, false), "actor");
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> publishAfter(start, nodeA, false));
            var second = executor.submit(() -> publishAfter(start, nodeB, true));
            start.countDown();
            assertEquals(1, first.get(20, TimeUnit.SECONDS) + second.get(20, TimeUnit.SECONDS));
        }
        assertEquals(2, nodeA.readActive().epoch());
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM pbac_policy_release", Integer.class));
        assertThrows(JdbcPolicyReleaseStore.PublicationConflictException.class,
            () -> nodeB.bootstrapIsolatedValidation(1, release(2, true), "actor"));
    }

    private int publishAfter(CountDownLatch start, JdbcPolicyReleaseStore store, boolean deny) throws Exception {
        if (!start.await(10, TimeUnit.SECONDS)) { throw new IllegalStateException("Start timeout"); }
        try {
            store.bootstrapIsolatedValidation(1, release(2, deny), "actor");
            return 1;
        } catch (JdbcPolicyReleaseStore.PublicationConflictException expected) {
            return 0;
        }
    }

    @Test
    void activeReadDoesNotInheritBusinessRepeatableReadSnapshot() {
        nodeA.bootstrapIsolatedValidation(0, release(1, false), "actor");
        TransactionTemplate business = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        business.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        business.executeWithoutResult(status -> {
            assertEquals(1L, jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1", Long.class));
            nodeA.bootstrapIsolatedValidation(1, release(2, true), "actor");
            assertEquals(1L, jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1", Long.class));
            assertEquals(2L, nodeB.readActive().epoch());
            assertEquals(2L, nodeB.currentPolicyEpoch());
        });
    }

    @Test
    void missingEpochAuthorityNeverReturnsAUsableCachedSignal() {
        nodeA.bootstrapIsolatedValidation(0, release(1, false), "actor");
        assertEquals(1, nodeB.currentPolicyEpoch());
        jdbc.update("DELETE FROM pbac_policy_head WHERE id=1");
        assertThrows(org.springframework.dao.DataAccessException.class, nodeB::currentPolicyEpoch);
    }

    @Test
    void failureAfterReleaseInsertRollsBackTheWholePublication() {
        nodeA.bootstrapIsolatedValidation(0, release(1, false), "actor");
        jdbc.execute("CREATE TRIGGER pbac_test_reject_activation BEFORE UPDATE ON pbac_policy_head "
            + "FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'test activation failure'");
        assertThrows(org.springframework.dao.DataAccessException.class,
            () -> nodeA.bootstrapIsolatedValidation(1, release(2, true), "actor"));
        assertEquals(1, nodeB.readActive().epoch());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM pbac_policy_release", Integer.class));
        assertEquals(List.of(), nodeB.readPublicationsAfter(1, 100));
    }

    @Test
    void invalidPublicationAndCorruptedDocumentFailClosed() {
        nodeA.bootstrapIsolatedValidation(0, release(1, false), "actor");
        var invalid = new PolicyRelease(2, List.of(new PolicyModel.Policy("bad", TENANT,
            "workflow:task:unknown", "task", PolicyModel.Effect.ALLOW, new PolicyModel.Constant(true), Set.of())), List.of());
        assertThrows(IllegalArgumentException.class, () -> nodeA.bootstrapIsolatedValidation(1, invalid, "actor"));
        assertEquals(1, nodeB.readActive().epoch());
        var incompatible = new JdbcPolicyReleaseStore(dataSource, new OperationRegistry(List.of()), Set.of());
        assertThrows(IllegalArgumentException.class, incompatible::readActive);
        jdbc.update("UPDATE pbac_policy_release SET digest = ? WHERE epoch = 1", "0".repeat(64));
        assertThrows(IllegalStateException.class, nodeB::readActive);
    }

    @Test
    void publicationReplayRecoversMissedNotificationsInEpochOrder() {
        nodeA.bootstrapIsolatedValidation(0, release(1, false), "actor");
        nodeA.bootstrapIsolatedValidation(1, release(2, true), "actor");
        var first = nodeB.readPublicationsAfter(0, 1);
        assertEquals(List.of(1L), first.stream().map(JdbcPolicyReleaseStore.Publication::epoch).toList());
        assertEquals(64, first.getFirst().digest().length());
        assertEquals("actor", first.getFirst().actorId());
        var rest = nodeB.readPublicationsAfter(1, 100);
        assertEquals(List.of(2L), rest.stream().map(JdbcPolicyReleaseStore.Publication::epoch).toList());
        assertEquals(List.of(), nodeB.readPublicationsAfter(2, 100));
        assertEquals(rest, nodeB.readPublicationsAfter(1, 100));
        assertThrows(IllegalStateException.class, () -> nodeB.readPublicationsAfter(3, 100));
        assertThrows(IllegalArgumentException.class, () -> nodeB.readPublicationsAfter(0, 101));
        jdbc.update("DELETE FROM pbac_policy_release WHERE epoch = 1");
        assertThrows(IllegalStateException.class, () -> nodeB.readPublicationsAfter(0, 100));
    }

    @Test
    void commitFenceRejectsAutocommitReadOnlyAndStaleEpoch() {
        nodeA.bootstrapIsolatedValidation(0, release(1, false), "actor");
        var fence = new JdbcPolicyCommitFence(dataSource);
        assertThrows(IllegalStateException.class, () -> fence.requireEpoch(1));
        TransactionTemplate business = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        business.setReadOnly(true);
        assertThrows(IllegalStateException.class,
            () -> business.executeWithoutResult(status -> fence.requireEpoch(1)));
        business.setReadOnly(false);
        nodeA.bootstrapIsolatedValidation(1, release(2, true), "actor");
        assertThrows(JdbcPolicyReleaseStore.PublicationConflictException.class,
            () -> business.executeWithoutResult(status -> fence.requireEpoch(1)));
    }

    @Test
    void publicationCannotCommitBeforeFencedBusinessTransaction() throws Exception {
        nodeA.bootstrapIsolatedValidation(0, release(1, false), "actor");
        jdbc.execute("CREATE TABLE pbac_test_business (id INT PRIMARY KEY)");
        var fence = new JdbcPolicyCommitFence(dataSource);
        TransactionTemplate business = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        CountDownLatch publishing = new CountDownLatch(1);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var future = business.execute(status -> {
                fence.requireEpoch(1);
                var publication = executor.submit(() -> {
                    publishing.countDown();
                    nodeB.bootstrapIsolatedValidation(1, release(2, true), "actor");
                    return jdbc.queryForObject("SELECT COUNT(*) FROM pbac_test_business", Integer.class);
                });
                try {
                    if (!publishing.await(5, TimeUnit.SECONDS)) { throw new IllegalStateException("No publisher"); }
                    assertThrows(java.util.concurrent.TimeoutException.class,
                        () -> publication.get(250, TimeUnit.MILLISECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
                jdbc.update("INSERT INTO pbac_test_business (id) VALUES (1)");
                return publication;
            });
            assertEquals(1, future.get(15, TimeUnit.SECONDS));
        }
        assertEquals(2, nodeA.readActive().epoch());
    }

    @Test
    void fenceReadsCurrentVersionEvenInsideOldRepeatableReadSnapshot() {
        nodeA.bootstrapIsolatedValidation(0, release(1, false), "actor");
        var business = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        business.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        business.executeWithoutResult(status -> {
            assertEquals(1L, jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1", Long.class));
            nodeB.bootstrapIsolatedValidation(1, release(2, true), "actor");
            assertThrows(JdbcPolicyReleaseStore.PublicationConflictException.class,
                () -> new JdbcPolicyCommitFence(dataSource).requireEpoch(1));
        });
    }

    private static String env(String key, String fallback) {
        String value = System.getenv(key);
        return value == null || value.isBlank() ? fallback : value;
    }
}
