package com.tiny.platform.boot;

import com.tiny.platform.accesscontrol.domain.pbac.AttributeSchema;
import com.tiny.platform.accesscontrol.domain.pbac.ExecutionContractProvider;
import com.tiny.platform.accesscontrol.domain.pbac.OperationContracts;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.authorization.contracts.AccessControlOperationContracts;
import com.tiny.platform.authorization.contracts.ExportOperationContracts;
import com.tiny.platform.authorization.contracts.IdentityAccessOperationContracts;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OperationContractOwnershipTest {
    // Migrations 513, 521, 525, 534, 538, 541 and 632 register separate actions after the frozen snapshot.
    private static final Map<String, String> NEW_ACTION_POINTS = Map.ofEntries(
        Map.entry("scheduling:result:discard", "tenant.scheduling.execution.discard-result"),
        Map.entry("platform:scheduling:result:discard", "platform.scheduling.execution.discard-result"),
        Map.entry("platform:workload-source:read", "workload-source.read"),
        Map.entry("platform:workload-source:propose", "workload-source.propose"),
        Map.entry("platform:workload-source:approve", "workload-source.approve"),
        Map.entry("platform:workload-source:revoke", "workload-source.revoke"),
        Map.entry("demo:generation:retry", "demo.generation.retry.tenant"),
        Map.entry("platform:demo:generation:retry", "demo.generation.retry.platform"),
        Map.entry("identity:membership:join", "tenant-membership.join"),
        Map.entry("platform:tenant:membership:join", "platform-tenant-membership.join"),
        Map.entry("platform:tenant:membership:remove", "platform-tenant-membership.remove"),
        Map.entry("identity:membership:invite", "tenant-membership.invite"),
        Map.entry("identity:membership:accept", "tenant-membership.invitation.accept"),
        Map.entry("workflow:task:release", "workflow-task.release"));

    private static final Map<String, String> ADDED_BINDINGS = Map.of(
        "platform:identity:update", "identity.global.edit-read",
        "platform:tenant:profile:update", "platform-tenant.profile.edit-read",
        "access:api-endpoint:edit", "api-endpoint.edit-read",
        "access:ui-action:edit", "ui-action.edit-read",
        "access:menu:update", "menu.carrier.edit-read",
        "platform:demo:usage:create", "demo.usage.native.platform.create.result",
        "platform:demo:usage:update", "demo.usage.native.platform.update.result",
        "tenant:demo:usage:create", "demo.usage.native.tenant.create.result",
        "tenant:demo:usage:update", "demo.usage.native.tenant.update.result");

    private static final Map<String, Class<? extends ExecutionContractProvider>> NEW_MODULE_OWNERS = Map.of(
        "workload-source-governance", AccessControlOperationContracts.class,
        "native-demo-generation-control", ExportOperationContracts.class,
        "platform-tenant-membership", IdentityAccessOperationContracts.class);

    @Test void identityReadBindingsInitializeAgainstTheirExactReadContracts() {
        for (String type : List.of(
            "com.tiny.platform.infrastructure.auth.role.repository.PlatformRoleAssignmentRequestQueryImpl",
            "com.tiny.platform.infrastructure.auth.role.pbac.JdbcRoleMemberQueries",
            "com.tiny.platform.infrastructure.auth.role.pbac.JdbcUserRoleQueries",
            "com.tiny.platform.infrastructure.auth.role.pbac.JdbcRolePermissionQueries",
            "com.tiny.platform.infrastructure.auth.user.pbac.JdbcPlatformUserQueries",
            "com.tiny.platform.infrastructure.auth.permission.pbac.JdbcPermissionQueries")) {
            assertDoesNotThrow(() -> Class.forName(type), type);
        }
    }
    @Test void tenantProfileProjectionRetainsOnlyTheTwelveBusinessFields() {
        var types = OperationContracts.requireExecutionPoint("platform-tenant.profile.update")
            .attributeSchema().fields(com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Namespace.RESOURCE, "before");
        assertEquals(Set.of("code", "name", "domain", "enabled", "planCode", "expiresAt", "maxUsers",
            "maxStorageGb", "contactName", "contactEmail", "contactPhone", "remark"), types.keySet());
    }
    @Test void installedBusinessProvidersRetainEveryPreviouslyDeclaredContract() throws Exception {
        Path root = Path.of("").toAbsolutePath();
        while (root != null && !Files.isDirectory(root.resolve(".agent"))) root = root.getParent();
        assertNotNull(root, "Repository contract evidence is required");
        var before = Files.readAllLines(root.resolve("docs/acceptance/operation-contract-ownership-20261031/before-runtime-operation-contracts.tsv"));
        assertEquals(411, before.size(), "Frozen pre-refactor evidence must not silently become empty");
        var configured = com.tiny.platform.testsupport.OperationConfigurationFixture.historicalOwnership();
        OperationContracts.validate(configured);
        var actual = new HashMap<String, String>();
        var exportOwner = new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "ownerId");
        // 628 adds the trusted taskId fact to every workflow-task action after the frozen
        // evidence snapshot; keep the frozen comparison free of that reviewed migration.
        var workflowTaskId = new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "taskId");
        int exportTaskQueries = 0;
        for (var op : configured.operations()) {
            boolean exportTaskQuery = "export-task".equals(op.resourceType());
            if (exportTaskQuery) {
                exportTaskQueries++;
                assertEquals(AttributeSchema.Type.TEXT, op.attributeSchema().attributes().get(exportOwner));
            }
            boolean workflowTaskQuery = "workflow-task".equals(op.resourceType());
            var attrs = op.attributeSchema().attributes().entrySet().stream()
                    .filter(e -> !exportTaskQuery || !e.getKey().equals(exportOwner))
                    .filter(e -> !workflowTaskQuery || !e.getKey().equals(workflowTaskId))
                    .map(e -> e.getKey().toString() + "=" + e.getValue()).sorted().toList();
            actual.put(op.action(), op.action() + "\t" + op.resourceType() + "\t"
                    + op.executionPoints().stream().sorted().toList() + "\t" + attrs);
        }
        assertEquals(4, exportTaskQueries, "622 only adds the new fact on export task queries");
        var retired=Set.of("system:user:credential:read","system:user:credential:replace");
        for (String expected : before) {
            String action = expected.substring(0, expected.indexOf('\t'));
            if(retired.contains(action)){assertFalse(actual.containsKey(action), "497 retired operation must remain absent");continue;}
            var fields = expected.split("\t", -1);
            var expectedPoints = new TreeSet<>(List.of(fields[2].substring(1, fields[2].length() - 1).split(", ")));
            if (ADDED_BINDINGS.containsKey(action)) expectedPoints.add(ADDED_BINDINGS.get(action));
            fields[2] = expectedPoints.toString();
            assertEquals(String.join("\t", fields), actual.get(action), "Business contract drift: " + action);
        }
        NEW_ACTION_POINTS.forEach((action, point) -> {
            assertEquals(Set.of(point), configured.requireAction(action).executionPoints(), action);
            assertFalse(configured.allowsTenantTemplate(action), action);
        });
        assertEquals(before.size() - retired.size() + NEW_ACTION_POINTS.size(), actual.size(),
                "Only the reviewed retirements and new actions may change the frozen action set");
    }
    @Test void installedProvidersOwnUniquePointsAndUseCurrentConfiguredMappings() throws Exception {
        var original = com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        OperationContracts.validate(original);
        assertEquals(427, original.operations().size(), "Fresh-install operation definitions");
        assertEquals(232, original.tenantTemplateActions().size(), "Fresh-install tenant template eligibility");
        var exportOwner = new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "ownerId");
        for (String point : List.of("platform.export.task.list", "platform.export.task.read",
                "tenant.export.task.list", "tenant.export.task.read")) {
            var query = original.requireExecutionPoint(point);
            assertEquals("export-task", query.resourceType(), point);
            assertEquals(AttributeSchema.Type.TEXT, query.attributeSchema().attributes().get(exportOwner), point);
        }
        Map.of("menu.carrier.list", "access:menu:list", "menu.carrier.api-dependents", "access:menu:view",
                "permission.list", "access:permission:list", "permission.detail", "access:permission:view",
                "role.list", "access:role:list", "role.detail", "access:role:view",
                "platform-user.list", "platform:user:list", "platform-user.detail", "platform:user:view")
            .forEach((point, action) -> assertEquals(action, original.requireExecutionPoint(point).action(), point));
        var definitions = new ArrayList<com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry.Operation>();
        int index = 0;
        for (var operation : original.operations()) definitions.add(new com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry.Operation(
            "customer:configured:action-" + index++, operation.resourceType(), operation.executionPoints(), operation.attributeSchema(), operation.fieldCapabilities()));
        var changed = new com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry(definitions);
        Path root = Path.of("").toAbsolutePath();
        while (root != null && !Files.isDirectory(root.resolve(".agent"))) root = root.getParent();
        assertNotNull(root);
        var expectedPoints = new HashSet<String>();
        for (String line : Files.readAllLines(root.resolve(
                "docs/acceptance/operation-contract-ownership-20261031/before-runtime-operation-contracts.tsv"))) {
            String field = line.split("\t")[2];
            expectedPoints.addAll(List.of(field.substring(1, field.length() - 1).split(", ")));
        }
        var providers = ServiceLoader.load(ExecutionContractProvider.class)
                .stream().toList();
        assertEquals(10, providers.size(), "Each installed business module contributes its own implementation contract");
        var modules = OperationContracts.modules();
        var newOwners = new HashMap<String, Class<? extends ExecutionContractProvider>>();
        for (var provider : providers) {
            for (var module : provider.get().modules()) {
                boolean containsHistoricalPoint = module.operations().stream()
                    .flatMap(contract -> contract.executionPoints().stream()).anyMatch(expectedPoints::contains);
                if (!containsHistoricalPoint) newOwners.put(module.id(), provider.type());
            }
        }
        assertEquals(NEW_MODULE_OWNERS, newOwners);
        assertEquals(80 + NEW_MODULE_OWNERS.size(), modules.size());
        var points = new HashSet<String>();
        var actions = new HashSet<String>();
        for (var module : modules) {
            for (var contract : module.operations()) for (String point : contract.executionPoints())
                assertTrue(points.add(point), "Duplicate execution point: " + point);
            for (var operation : com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract.materialize(module, changed).operations()) {
                assertTrue(operation.action().startsWith("customer:configured:action-"));
                actions.add(operation.action());
            }
        }
        // 497 retired tenant credentials; edit and result reads retain their existing write action.
        assertTrue(expectedPoints.remove("identity.tenant.password.read"));
        assertTrue(expectedPoints.remove("identity.tenant.password.replace"));
        expectedPoints.addAll(ADDED_BINDINGS.values());
        expectedPoints.addAll(NEW_ACTION_POINTS.values());
        assertEquals(expectedPoints, points, "Installed points must match the reviewed migrations");
        assertEquals(definitions.size(), actions.size(), "Every remapped action must be materialized");
        OperationContracts.validate(changed);
    }

    @Test void retiredMetadataClassesAreAbsentFromSourceAndRuntime() throws Exception {
        Path root = Path.of("").toAbsolutePath();
        while (root != null && !Files.isDirectory(root.resolve(".agent"))) root = root.getParent();
        assertNotNull(root, "Repository source evidence is required");
        try (var files = Files.list(root.resolve("tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/application/pbac"))) {
            assertEquals(List.of(), files.filter(f -> f.getFileName().toString().endsWith("Metadata.java")).toList(),
                    "Authorization configuration wrappers must not return under their retired names");
        }
        var retired = Files.readAllLines(root.resolve("scripts/platform/retired-authorization-metadata.txt"))
                .stream().map(String::trim).filter(line -> !line.isEmpty() && !line.startsWith("#")).toList();
        assertEquals(81, retired.size(), "Reviewed retirement inventory must include all removed types");
        assertEquals(retired.size(), new HashSet<>(retired).size(), "Retirement inventory must not contain duplicates");
        for (String type : retired) assertThrows(ClassNotFoundException.class,
                () -> Class.forName(type, false, Thread.currentThread().getContextClassLoader()),
                "Retired bytecode must be removed as well: " + type);
    }
}
