package com.tiny.platform.boot;

import com.tiny.platform.accesscontrol.domain.pbac.OperationContracts;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OperationContractOwnershipTest {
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
        var configured = com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        OperationContracts.validate(configured);
        var actual = new HashMap<String, String>();
        for (var op : configured.operations()) {
            var attrs = op.attributeSchema().attributes().entrySet().stream()
                    .map(e -> e.getKey().toString() + "=" + e.getValue()).sorted().toList();
            actual.put(op.action(), op.action() + "\t" + op.resourceType() + "\t"
                    + op.executionPoints().stream().sorted().toList() + "\t" + attrs);
        }
        var retired=Set.of("system:user:credential:read","system:user:credential:replace");
        for (String expected : before) {
            String action = expected.substring(0, expected.indexOf('\t'));
            if(retired.contains(action)){assertFalse(actual.containsKey(action), "497 retired operation must remain absent");continue;}
            var fields = expected.split("\t", -1);
            var expectedPoints = new TreeSet<>(List.of(fields[2].substring(1, fields[2].length() - 1).split(", ")));
            Map.of("identity.global.update", "identity.global.edit-read",
                "platform-tenant.profile.update", "platform-tenant.profile.edit-read",
                "api-endpoint.edit", "api-endpoint.edit-read",
                "ui-action.edit", "ui-action.edit-read",
                "menu.carrier.update", "menu.carrier.edit-read").forEach((write, read) -> {
                    if (expectedPoints.contains(write)) expectedPoints.add(read);
                });
            fields[2] = expectedPoints.toString();
            assertEquals(String.join("\t", fields), actual.get(action), "Business contract drift: " + action);
        }
        assertEquals(before.size()-retired.size(), actual.size(), "Provider aggregation must not introduce additional actions");
    }
    @Test void installedProvidersOwnUniquePointsAndUseCurrentConfiguredMappings() throws Exception {
        var original = com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        var definitions = new ArrayList<com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry.Operation>();
        int index = 0;
        for (var operation : original.operations()) definitions.add(new com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry.Operation(
            "customer:configured:action-" + index++, operation.resourceType(), operation.executionPoints(), operation.attributeSchema(), operation.fieldCapabilities()));
        var changed = new com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry(definitions);
        var providers = ServiceLoader.load(com.tiny.platform.accesscontrol.domain.pbac.ExecutionContractProvider.class)
                .stream().toList();
        assertEquals(10, providers.size(), "Each installed business module contributes its own implementation contract");
        var modules = OperationContracts.modules();
        assertEquals(80, modules.size());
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
        Path root = Path.of("").toAbsolutePath();
        while (root != null && !Files.isDirectory(root.resolve(".agent"))) root = root.getParent();
        assertNotNull(root);
        var expectedPoints = new HashSet<String>();
        for (String line : Files.readAllLines(root.resolve(
                "docs/acceptance/operation-contract-ownership-20261031/before-runtime-operation-contracts.tsv"))) {
            String field = line.split("\t")[2];
            expectedPoints.addAll(List.of(field.substring(1, field.length() - 1).split(", ")));
        }
        // 497 retired tenant credentials; later edit reads retain their existing write action.
        assertTrue(expectedPoints.remove("identity.tenant.password.read"));
        assertTrue(expectedPoints.remove("identity.tenant.password.replace"));
        expectedPoints.addAll(Set.of("identity.global.edit-read", "platform-tenant.profile.edit-read",
            "api-endpoint.edit-read", "ui-action.edit-read", "menu.carrier.edit-read"));
        assertEquals(expectedPoints, points, "Installed points must match reviewed retirement and edit-read additions");
        assertEquals(409, actions.size());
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
