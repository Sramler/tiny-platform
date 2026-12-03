package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import com.tiny.platform.accesscontrol.application.pbac.AuthorizationFacts;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.AttributeSchema;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import java.time.Clock;
import java.time.ZoneOffset;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantReader;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import liquibase.integration.spring.SpringLiquibase;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Isolated acceptance executable. Test classes only; never exposed by the application. */
public final class PbacClusterProbe {
    private static final String ACTION = "platform:role:approval:approve";
    private static final String RESOURCE = "role-assignment-request";
    private static final PolicyModel.Scope SCOPE = new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM, "platform");
    private static final PolicyModel.Attribute SUBJECT = new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT, "id");
    private static final PolicyModel.Attribute REQUESTER = new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "requestedBy");
    private static final OperationRegistry REGISTRY = new OperationRegistry(List.of(new OperationRegistry.Operation(
        ACTION, RESOURCE, Set.of("role.approve"), new AttributeSchema(Map.of(SUBJECT, AttributeSchema.Type.TEXT,
            REQUESTER, AttributeSchema.Type.TEXT)))));

    private PbacClusterProbe() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 1) { throw new IllegalArgumentException("One probe operation required"); }
        String database = System.getenv("PBAC_DATABASE");
        if (database == null || !database.matches("tp_pbac_[a-f0-9]{16}")) {
            throw new IllegalArgumentException("Owned probe database required");
        }
        var dataSource = new DriverManagerDataSource("jdbc:mysql://mysql:3306/" + database
            + "?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC&connectTimeout=2000&socketTimeout=3000",
            System.getenv("PBAC_USER"), System.getenv("PBAC_PASSWORD"));
        var store = new JdbcPolicyReleaseStore(dataSource, REGISTRY, Set.of());
        String operation = args[0];
        if (operation.equals("init")) {
            var migration = new SpringLiquibase();
            migration.setDataSource(dataSource);
            migration.setChangeLog("file:/tmp/pbac/279-pbac-policy-release.yaml");
            migration.afterPropertiesSet();
            migration.setChangeLog("file:/tmp/pbac/297-pbac-policy-consumer.yaml");
            migration.afterPropertiesSet();
            var jdbc = new JdbcTemplate(dataSource);
            jdbc.execute("CREATE TABLE projection (epoch BIGINT PRIMARY KEY)");
            jdbc.execute("CREATE TABLE role (id BIGINT PRIMARY KEY, tenant_id BIGINT, role_level VARCHAR(16), enabled BOOLEAN)");
            jdbc.execute("CREATE TABLE role_assignment (id BIGINT PRIMARY KEY, principal_type VARCHAR(16), principal_id BIGINT, "
                + "role_id BIGINT, scope_type VARCHAR(16), scope_id BIGINT, tenant_id BIGINT, status VARCHAR(16), start_time DATETIME, end_time DATETIME)");
            jdbc.execute("CREATE TABLE role_hierarchy (child_role_id BIGINT, parent_role_id BIGINT, tenant_id BIGINT)");
            jdbc.execute("CREATE TABLE role_permission (id BIGINT PRIMARY KEY, role_id BIGINT, permission_id BIGINT, normalized_tenant_id BIGINT)");
            jdbc.execute("CREATE TABLE pbac_grant_condition (role_permission_id BIGINT PRIMARY KEY, condition_document TEXT NOT NULL)");
            jdbc.execute("CREATE TABLE permission (id BIGINT PRIMARY KEY, permission_code VARCHAR(128), enabled BOOLEAN, normalized_tenant_id BIGINT)");
            jdbc.update("INSERT INTO role VALUES (1, NULL, 'PLATFORM', TRUE), (2, NULL, 'PLATFORM', TRUE)");
            jdbc.update("INSERT INTO role_hierarchy VALUES (1, 2, NULL)");
            jdbc.update("INSERT INTO role_assignment VALUES (1, 'USER', 7, 1, 'PLATFORM', NULL, NULL, 'ACTIVE', '2020-01-01', NULL)");
            jdbc.update("INSERT INTO role_permission VALUES (1, 2, 1, 0)");
            jdbc.update("INSERT INTO pbac_grant_condition VALUES (1, ?)",
                new String(new PolicyReleaseCodec().encodeCondition(new PolicyModel.Constant(true)), java.nio.charset.StandardCharsets.UTF_8));
            jdbc.update("INSERT INTO permission VALUES (1, ?, TRUE, 0)", ACTION);
            store.bootstrapIsolatedValidation(0, release(1, false), "probe-publisher");
        } else if (operation.equals("consume-first") || operation.equals("consume-next") || operation.equals("consume-restart")) {
            var jdbc = new JdbcTemplate(dataSource);
            var result = store.consumePublications("cluster-projection", 100,
                (event, document) -> jdbc.update("INSERT INTO projection VALUES (?)", event.epoch()));
            long expectedEpoch = operation.equals("consume-first") ? 1 : 2;
            int expectedApplied = operation.equals("consume-restart") ? 0 : 1;
            if (result.epoch() != expectedEpoch || result.applied() != expectedApplied
                    || jdbc.queryForObject("SELECT COUNT(*) FROM projection", Long.class) != expectedEpoch) {
                throw new AssertionError("Cross-node projection or durable cursor mismatch");
            }
        } else if (operation.equals("revoke-grant") || operation.equals("restore-grant")) {
            new JdbcTemplate(dataSource).update("UPDATE role_assignment SET status = ? WHERE id = 1",
                operation.equals("revoke-grant") ? "REVOKED" : "ACTIVE");
        } else if (operation.equals("revoke")) {
            store.bootstrapIsolatedValidation(1, release(2, true), "probe-publisher");
        } else {
            AtomicInteger business = new AtomicInteger();
            Clock clock = Clock.systemUTC();
            var source = new JdbcPolicySnapshotSource(store, REGISTRY, Set.of(), invocation -> {
                Instant now = clock.instant();
                var request = new PolicyModel.Request("7", SCOPE, SCOPE, ACTION, RESOURCE, true,
                    Map.of(SUBJECT, new PolicyModel.Text("7"), REQUESTER,
                        new PolicyModel.Text(operation.equals("self-deny") ? "7" : "8")), now);
                var current = new JdbcPlatformRoleGrantReader(dataSource, ZoneOffset.UTC).read(7, ACTION, now)
                    .stream().map(g -> new PolicyModel.Grant("assignment:" + g.assignmentId() + ":role:" + g.effectiveRoleId(),
                        "role-assignment:" + g.assignmentId(), "7", SCOPE, ACTION, RESOURCE,
                        GrantSourceConditions.decode(g.conditionDocument()), g.startsAt(), g.endsAt())).toList();
                return new AuthorizationFacts(invocation.resourceId(), request, current, now.plusSeconds(30));
            }, clock, Duration.ofSeconds(5));
            var executor = new PbacExecutionService(REGISTRY, source, clock, record -> {
                System.out.println("DECISION outcome=" + record.decision().outcome()
                    + " reason=" + record.decision().reason() + " epoch=" + record.policyEpoch());
            }, Map.of());
            try {
                executor.execute(new PbacExecutionService.Invocation("role.approve", "request-1"), business::incrementAndGet);
                if (!operation.equals("allow")) { throw new AssertionError("Unexpected business execution"); }
            } catch (PbacExecutionService.AuthorizationRejected rejected) {
                if (!(operation.equals("deny") || operation.equals("self-deny") || operation.equals("grant-deny"))) { throw rejected; }
                if (!rejected.decision().reason().equals(operation.equals("grant-deny")
                        ? "NO_COMPLETE_AUTHORIZATION" : "PLATFORM_CONSTRAINT")) {
                    throw new AssertionError("Wrong rejection reason", rejected);
                }
            } catch (org.springframework.dao.DataAccessException | org.springframework.transaction.CannotCreateTransactionException unavailable) {
                if (!operation.equals("offline")) { throw unavailable; }
            }
            if (business.get() != (operation.equals("allow") ? 1 : 0)) {
                throw new AssertionError("Business callback count disagrees");
            }
        }
        System.out.println("PASS " + operation + " node=" + System.getenv("PBAC_NODE"));
    }

    private static PolicyRelease release(long epoch, boolean deny) {
        return new PolicyRelease(epoch, List.of(new PolicyModel.Policy("allow", SCOPE, ACTION, RESOURCE,
            PolicyModel.Effect.ALLOW, new PolicyModel.Constant(true), Set.of())), List.of(
                new PolicyModel.PlatformConstraint("no-self-review", ACTION, RESOURCE, new PolicyModel.Same(SUBJECT, REQUESTER)),
                new PolicyModel.PlatformConstraint("emergency-revocation", ACTION, RESOURCE, new PolicyModel.Constant(deny))));
    }
}
