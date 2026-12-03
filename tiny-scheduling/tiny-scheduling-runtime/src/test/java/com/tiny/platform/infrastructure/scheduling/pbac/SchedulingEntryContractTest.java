package com.tiny.platform.infrastructure.scheduling.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.authorization.contracts.SchedulingOperationContracts;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.infrastructure.scheduling.delegation.*;
import java.util.*;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Contracts are checked against native transition plans and graph delegation, not HTTP names. */
class SchedulingEntryContractTest {
    private final OperationRegistry registry = com.tiny.platform.testsupport.OperationConfigurationFixture.load();
    private final Map<String,ExecutionContract> contracts = new SchedulingOperationContracts().modules().stream()
            .flatMap(module -> module.operations().stream()).collect(Collectors.toMap(
                    contract -> contract.executionPoints().iterator().next(), contract -> contract));

    @Test void everyCurrentHttpEntryHasBoundedChecksAndEveryConditionalPointIsExecutable() {
        var http = contracts.keySet().stream().filter(point -> !point.contains(".chain-node.")
                && !point.contains(".chain-edge.") && !point.endsWith(".activate") && !point.endsWith(".cover")).toList();
        assertThat(http).hasSize(95); // 87 native HTTP entries, six physical controls, two administrative dispositions.
        for (String point : http) {
            var contract = contracts.get(point);
            assertThat(contract.entryChecks()).containsKey(point);
            assertThat(contract.entryChecks().get(point)).containsExactly(Set.of(point));
            for (String checked : declaredPoints(point)) assertThat(registry.requireExecutionPoint(checked)).isNotNull();
            assertThat(contract.conditionalChecks().getOrDefault(point, Map.of()).size()).isLessThanOrEqualTo(16);
        }
    }

    @Test void administrativeResultCommandHasIndependentPointsAndNoPhysicalAction() {
        var commands=new SchedulingOperationContracts().httpCommands();
        assertThat(commands).extracting(ExecutionContract.HttpCommand::commandKey).containsExactlyInAnyOrder("PAUSE","RESUME","TERMINATE","DISCARD_RESULT");
        var administrative=commands.stream().filter(c->c.commandKey().equals("DISCARD_RESULT")).findFirst().orElseThrow();
        assertThat(administrative.tenantExecutionPoint()).isEqualTo("tenant.scheduling.execution.discard-result");
        assertThat(administrative.platformExecutionPoint()).isEqualTo("platform.scheduling.execution.discard-result");
        for(boolean platform:List.of(false,true)) {
            var point=SchedulingOperationContracts.discardResultExecutionPoint(platform);
            var operation=registry.requireExecutionPoint(point);
            assertThat(operation.action()).isNotEqualTo(registry.requireExecutionPoint(com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.Action.TERMINATE.executionPoint(platform)).action());
            assertThat(contracts.get(point).entryChecks().get(point)).containsExactly(Set.of(point));
        }
        assertThat(com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.Action.values()).extracting(Enum::name).doesNotContain("DISCARD_RESULT");
    }

    @Test void creatingOrUpdatingDefinitionDoesNotAlwaysRequireActivationOrExecution() {
        for (String prefix : List.of("tenant.scheduling.", "platform.scheduling.")) for (String kind : List.of("task", "chain")) {
            for (String verb : List.of("create", "update")) {
                String point = prefix + kind + "." + verb;
                assertThat(contracts.get(point).entryChecks().get(point)).containsExactly(Set.of(point));
                assertThat(declaredPoints(point)).contains(prefix + kind + ".activate", prefix + kind + ".execute");
            }
            String deletion = prefix + kind + ".delete";
            assertThat(declaredPoints(deletion)).containsExactly(deletion);
        }
    }

    @Test void automaticTaskConsentAndCoverAreExplicitServerBranches() {
        for (String prefix : List.of("tenant.scheduling.", "platform.scheduling.")) {
            String point = prefix + "task.update";
            assertThat(branch(point, "automatic-schedule").alternatives()).containsExactly(Set.of(point, prefix + "task.activate", prefix + "task.execute"));
            assertThat(branch(point, "automatic-cover").alternatives()).containsExactly(Set.of(point, prefix + "task.activate", prefix + "task.execute", prefix + "task.cover"));
            assertThat(branch(point, "automatic-cover").when()).contains("enabled", "COVER");
        }
    }

    @Test void chainDefinitionOnlyCapturesExecutionWhenThereIsAnActivePublishedGraph() {
        String point = "platform.scheduling.chain.update";
        assertThat(branch(point, "automatic-activation").alternatives()).containsExactly(Set.of(point, "platform.scheduling.chain.activate"));
        assertThat(branch(point, "automatic-graph").when()).contains("exactly one current published version");
        assertThat(branch(point, "graph-cover").alternatives()).containsExactly(Set.of(point,
                "platform.scheduling.chain.activate", "platform.scheduling.chain.execute", "platform.scheduling.task.execute", "platform.scheduling.task.cover"));
    }

    @Test void nativeGraphPlansCannotProduceAnUndeclaredCurrentSubjectAction() {
        for (boolean platform : List.of(false, true)) for (String verb : List.of("create", "update", "publish", "archive", "delete")) {
            String prefix = platform ? "platform.scheduling." : "tenant.scheduling.";
            var current = verb.equals("create") ? null : new SchedulingChainVersionTransition.Current("10", "9", "2", "1", verb.equals("archive") ? "ACTIVE" : "DRAFT", "1", graph("Before"));
            var active = verb.equals("archive") ? List.of(current) : verb.equals("publish") ? List.of(
                    new SchedulingChainVersionTransition.Current("11", "9", "2", "1", "ACTIVE", "1", graph("Before"))) : List.<SchedulingChainVersionTransition.Current>of();
            var proposed = Set.of("delete", "archive").contains(verb) ? null : graph("After");
            var plan = SchedulingChainVersionTransition.plan(registry, platform, verb,
                    new SchedulingChainVersionTransition.Root("9", "3", true, true), current, active, 1, false,
                    new SchedulingChainVersionCommand(UUID.randomUUID(), "3", current == null ? null : "2", proposed));
            var declaredActions = declaredPoints(prefix + "chain-version." + verb).stream()
                    .map(point -> registry.requireExecutionPoint(point).action()).collect(Collectors.toSet());
            assertThat(declaredActions).containsAll(plan.actions());
            if (verb.equals("archive")) assertThat(declaredActions).containsExactly(registry.requireExecutionPoint(prefix + "chain-version.archive").action());
        }
    }

    @Test void publishingAlsoDocumentsPriorVersionArchiveBodyChangesAndReferenceReads() {
        String point = "tenant.scheduling.chain-version.publish";
        assertThat(declaredPoints(point)).contains("tenant.scheduling.chain-version.archive", "tenant.scheduling.chain-version.update",
                "tenant.scheduling.task.read", "tenant.scheduling.chain-version.read", "tenant.scheduling.chain.activate",
                "tenant.scheduling.chain.execute", "tenant.scheduling.task.execute", "tenant.scheduling.task.cover");
        assertThat(branch(point, "node-update").when()).contains("complete graph diff");
        assertThat(branch(point, "replace-active").when()).contains("previous ACTIVE");
    }

    @Test void nativeControlDoesNotBorrowOrReissueTheOriginalSubmittersExecutionGrant() {
        for (String prefix : List.of("tenant.scheduling.", "platform.scheduling.")) {
            for (String verb : List.of("stop", "retry")) {
                String point = prefix + "chain." + verb;
                assertThat(declaredPoints(point)).containsExactly(point);
            }
            for (String verb : List.of("trigger", "retry", "pause", "resume")) {
                String point = prefix + "node." + verb;
                assertThat(declaredPoints(point)).containsExactly(point);
            }
        }
    }

    @Test void productionGraphClosureCapturesEveryNestedExecutionAndCoverClaim() {
        var resources = mock(SchedulingInstanceResourceResolver.class);
        when(resources.operationRegistry()).thenReturn(registry);
        var actual = new SchedulingInstanceResourceResolver.Actual(10, null, "3", "a".repeat(64), Map.of());
        when(resources.graphDefinition(anyLong(), isNull())).thenReturn(actual);
        when(resources.graphTaskDefinition(anyLong(), anyLong(), isNull(), any())).thenReturn(actual);
        when(resources.definition(anyLong(), isNull())).thenReturn(actual);
        try (var constructors = mockConstruction(JdbcTemplate.class, withSettings().defaultAnswer(call -> {
            if (call.getMethod().getName().equals("queryForList")) {
                long version = ((Number) call.getArgument(1)).longValue();
                return version == 10 ? List.of(Map.of("task_id", 7L), Map.of("child_version_id", 11L)) : List.of(Map.of("task_id", 8L));
            }
            if (call.getMethod().getName().equals("queryForObject")) return "COVER";
            return RETURNS_DEFAULTS.answer(call);
        }))) {
            var claims = new SchedulingGraphDelegation(mock(DataSource.class), resources).bindings(10, null, 42);
            assertThat(claims).hasSize(6);
            assertThat(claims).allSatisfy(claim -> {
                assertThat(claim.subjectId()).isEqualTo(42);
                assertThat(claim.scopeType()).isEqualTo("PLATFORM");
                assertThat(claim.scopeId()).isNull();
            });
            var expected = branch("platform.scheduling.chain.execute", "graph-cover").alternatives().getFirst().stream()
                    .map(point -> registry.requireExecutionPoint(point).action()).collect(Collectors.toSet());
            assertThat(claims.stream().map(DelegationAuthority.Binding::action).collect(Collectors.toSet())).isEqualTo(expected);
            assertThat(claims.stream().map(DelegationAuthority.Binding::resourceId)).contains("version:10", "version:11", "graph-task:10:7", "graph-task:11:8", "task:7", "task:8");
        }
    }

    @Test void nativeRuntimeReceiptUsesConfiguredActionInsteadOfReconstructingPermissionCode() {
        String point = "platform.scheduling.task.execute";
        var original = registry.requireExecutionPoint(point);
        var configured = new OperationRegistry(List.of(new OperationRegistry.Operation("custom:job:run",
                original.resourceType(), Set.of(point), original.attributeSchema(), original.fieldCapabilities())));
        var resources = mock(SchedulingInstanceResourceResolver.class);
        when(resources.operationRegistry()).thenReturn(configured);
        var actual = new SchedulingInstanceResourceResolver.Actual(55, null, "3", "a".repeat(64), Map.of());
        when(resources.definition(7, null)).thenReturn(actual); when(resources.current(55, null)).thenReturn(actual);
        var service = mock(com.tiny.platform.infrastructure.scheduling.service.SchedulingService.class);
        var instance = new com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskInstance();
        instance.setId(55L); instance.setAuthorizationDelegationId(UUID.randomUUID().toString());
        when(service.triggerTask(7L)).thenReturn(instance);
        var authority = mock(DelegationAuthority.class);
        var manager = mock(org.springframework.transaction.PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenReturn(new org.springframework.transaction.support.SimpleTransactionStatus());
        var user = new com.tiny.platform.core.oauth.model.SecurityUser(42L, null, "test", null, List.of(), Set.of(), true, true, true, true, "v1");
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(user, null, List.of()));
        com.tiny.platform.core.oauth.tenant.TenantContext.setActiveScopeType("PLATFORM");
        try (var constructors = mockConstruction(JdbcTemplate.class)) {
            var commands = new JdbcSchedulingRuntimeCommands(mock(DataSource.class), manager, service,
                    mock(com.tiny.platform.infrastructure.scheduling.repository.SchedulingTaskInstanceRepository.class),
                    mock(com.tiny.platform.infrastructure.scheduling.repository.SchedulingChainRunRepository.class), resources,
                    authority, "test-worker", new ObjectMapper());
            commands.execute("task-trigger", 7, null, null,
                    "{\"commandId\":\"00000000-0000-4000-8000-000000000001\",\"expectedTaskRevision\":\"3\"}");
            verify(authority).revalidate(eq(UUID.fromString(instance.getAuthorizationDelegationId())),
                    argThat(claims -> claims.size() == 1 && claims.getFirst().action().equals("custom:job:run")
                            && claims.getFirst().subjectId() == 42 && claims.getFirst().resourceId().equals("55")),
                    eq("test-worker"), eq(DelegationAuthority.Stage.FINAL_COMMIT));
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
            com.tiny.platform.core.oauth.tenant.TenantContext.clear();
        }
    }

    private Set<String> declaredPoints(String point) {
        var contract = contracts.get(point); var result = new LinkedHashSet<String>();
        contract.entryChecks().get(point).forEach(result::addAll);
        contract.conditionalChecks().getOrDefault(point, Map.of()).values().forEach(branch -> branch.alternatives().forEach(result::addAll));
        return result;
    }
    private ExecutionContract.ConditionalChecks branch(String point, String name) { return contracts.get(point).conditionalChecks().get(point).get(name); }
    private SchedulingChainGraph graph(String name) {
        return SchedulingChainGraph.parse(new ObjectMapper().readTree("""
            {"definition":{"editor":"diagram-js","controlFlow":{"version":1,"start":{"x":0,"y":0},"end":{"x":100,"y":0},"edges":[{"fromNodeCode":"__chain_start__","toNodeCode":"task"},{"fromNodeCode":"task","toNodeCode":"__chain_end__"}]}},"nodes":[{"nodeCode":"task","nodeType":"TASK","taskId":"7","childVersionId":null,"name":"%s","overrideParams":{},"timeoutSec":60,"maxRetry":0,"parallelGroup":null,"meta":{},"controlConfig":null}],"edges":[]}
            """.formatted(name)), true);
    }
}
