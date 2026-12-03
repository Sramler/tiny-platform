package com.tiny.platform.accesscontrol.adapter.web.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.AttributeSchema;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class JdbcHttpResourceBindingSourceTest {
    @Test void readsDatabaseSnapshotAndPreservesTypedExecutionContract() throws Exception {
        var rows = new ArrayList<>(List.of(row(1, "/deployed/{id}")));
        var source = source(rows);
        var snapshot = source.get();
        var route = snapshot.getFirst();
        assertEquals("test.detail", route.platformExecutionPoint());
        assertEquals(TinyAuthorizationManager.AuthenticationCheck.HTTP_AND_FINAL_PEP, route.authenticationCheck());
        assertEquals("42", new TinyAuthorizationManager.Binding(snapshot).resolve(new MockHttpServletRequest("GET", "/deployed/42")).orElseThrow().resourceId());
        assertTrue(new TinyAuthorizationManager.Binding(snapshot).resolve(new MockHttpServletRequest("GET", "/deployed/0")).isEmpty());
        assertThrows(UnsupportedOperationException.class, snapshot::clear);
        rows.getFirst().put("route_template", "/new-route/{id}");
        assertEquals("/new-route/{id}", source.get().getFirst().template(), "Each read must use the current database snapshot");
        assertEquals("/deployed/{id}", snapshot.getFirst().template(), "An existing snapshot must remain immutable");
    }

    @Test void emptyOrUnavailableDatabaseNeverFallsBackToStaticDeclarations() throws Exception {
        assertThrows(IllegalStateException.class, () -> source(List.of()).get());
        var unavailable = mock(DataSource.class);
        when(unavailable.getConnection()).thenThrow(new SQLException("database unavailable"));
        assertThrows(IllegalStateException.class, () -> new JdbcHttpResourceBindingSource(unavailable, operations()).get());
        var missingTable = mock(DataSource.class);
        var connection = mock(Connection.class);
        var statement = mock(Statement.class);
        when(missingTable.getConnection()).thenReturn(connection);
        when(connection.createStatement()).thenReturn(statement);
        when(statement.executeQuery(anyString())).thenThrow(new SQLException("missing api_resource_binding", "42S02"));
        assertThrows(IllegalStateException.class, () -> new JdbcHttpResourceBindingSource(missingTable, operations()).get());
    }
    @Test void commandBranchesMustEqualActualDispatchAndEveryBranchMustBeRegistered() throws Exception {
        var row=row(1,"/controls/{id}");row.put("http_method","POST");
        row.put("execution_commands","[{\"commandKey\":\"RESUME\",\"tenantExecutionPoint\":\"test.resume\",\"platformExecutionPoint\":\"test.resume\"},{\"commandKey\":\"PAUSE\",\"tenantExecutionPoint\":\"test.detail\",\"platformExecutionPoint\":\"test.detail\"}]");
        var contracts=List.of(
            new com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract.HttpCommand("POST","/controls/{objectId}","PAUSE","test.detail","test.detail"),
            new com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract.HttpCommand("POST","/controls/{objectId}","RESUME","test.resume","test.resume"));
        var registry=new OperationRegistry(List.of(
            operations().requireExecutionPoint("test.detail"),
            new OperationRegistry.Operation("test:control:resume","test-resource",java.util.Set.of("test.resume"),new AttributeSchema(Map.of()))));
        var snapshot=source(List.of(row),registry,contracts).get();
        assertEquals(List.of("PAUSE","RESUME"),snapshot.getFirst().executionCommands().stream().map(TinyAuthorizationManager.ExecutionCommand::commandKey).toList());
        var manager=TinyAuthorizationManager.fromRoutes(snapshot,java.time.Clock.systemUTC());
        var request=new MockHttpServletRequest("POST","/controls/42");
        assertEquals(List.of("Test"),manager.registeredBindingIds(request));
        assertTrue(manager.resolve(request).isEmpty(),"HTTP cannot infer one action from a shared path");
        var resolved=manager.binding("Test").resolveBinding(request).orElseThrow();
        assertNull(resolved.invocation());assertEquals(2,resolved.commandInvocations().size());
        assertThrows(IllegalStateException.class,()->source(List.of(row),operations(),contracts).get(),"Registered pause cannot hide a missing resume execution point");
        assertThrows(IllegalStateException.class,()->source(List.of(row),registry,List.of(contracts.getFirst())).get(),"Extra branch is not an implementation contract");
        var swapped=List.of(contracts.getFirst(),new com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract.HttpCommand("POST","/controls/{id}","RESUME","test.detail","test.detail"));
        assertThrows(IllegalStateException.class,()->source(List.of(row),registry,swapped).get(),"A registered but wrong command point must fail");
        row.put("execution_commands",null);
        assertThrows(IllegalStateException.class,()->source(List.of(row),registry,contracts).get(),"Missing branches cannot silently revive the parent's representative point");
    }
    @ParameterizedTest @ValueSource(strings={"{}","null","[{}]","[{\"commandKey\":1,\"tenantExecutionPoint\":\"test.detail\",\"platformExecutionPoint\":\"test.detail\"}]"})
    void malformedCommandBranchesRejectTheWholeSnapshot(String document) throws Exception {
        var row=row(1,"/deployed/{id}");row.put("execution_commands",document);
        assertThrows(IllegalStateException.class,()->source(List.of(row)).get());
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "[]", "{\"id\":1}", "{\"id\":null}", "{\"id\":\"UNSUPPORTED\"}",
            "{\"id\":\"POSITIVE_LONG\",\"id\":\"SEGMENT\"}", "{} {}", "{\"other\":\"POSITIVE_LONG\"}"})
    void malformedVariablesRejectEntireSnapshot(String variables) throws Exception {
        var valid = row(1, "/valid/{id}");
        var invalid = row(2, "/invalid/{id}");
        invalid.put("variable_types", variables);
        assertThrows(IllegalStateException.class, () -> source(List.of(valid, invalid)).get());
    }

    @Test void unknownScopeAndCredentialModesOrIncompleteRowsCannotBeAdmitted() throws Exception {
        for (var change : Map.of("scope", "PUBLIC", "credential_admission", "NONE", "http_method", "ANY",
                "resource_expression", "{unknown}", "binding_id", " ", "route_template", "relative/{id}").entrySet()) {
            var invalid = row(1, "/test/{id}");
            invalid.put(change.getKey(), change.getValue());
            assertThrows(IllegalStateException.class, () -> source(List.of(invalid)).get(), change.getKey());
        }
        var missing = row(1, "/test/{id}");
        missing.remove("tenant_execution_point");
        assertThrows(IllegalStateException.class, () -> source(List.of(missing)).get());
    }

    @Test void duplicateRoutesIdsAndMixedCredentialFamiliesRejectEntireSnapshot() throws Exception {
        assertThrows(IllegalStateException.class, () -> source(List.of(row(1, "/test/{id}"), row(2, "/test/{id}"))).get());
        assertThrows(IllegalStateException.class, () -> source(List.of(row(1, "/test/{id}"), row(1, "/other/{id}"))).get());
        assertThrows(IllegalStateException.class, () -> source(List.of(row(0, "/test/{id}"))).get());
        var weaker = row(2, "/other/{id}");
        weaker.put("credential_admission", "SCOPE_ONLY");
        assertThrows(IllegalStateException.class, () -> source(List.of(row(1, "/test/{id}"), weaker)).get());
    }

    @ParameterizedTest @ValueSource(strings={"SCOPE_ONLY","FINAL_PEP","HTTP_AND_FINAL_PEP"})
    void missingApplicablePointRejectsWholeSnapshotForEveryCredentialMode(String mode) throws Exception {
        for (String column : List.of("tenant_execution_point", "platform_execution_point")) {
            var valid=row(1,"/valid/{id}"); valid.put("binding_id","valid");
            var invalid=row(2,"/broken/{id}"); invalid.put("binding_id","broken");
            valid.put("credential_admission",mode); invalid.put("credential_admission",mode);
            invalid.put(column,"retired.operation");
            var failure=assertThrows(IllegalStateException.class,()->source(List.of(valid,invalid)).get());
            assertTrue(failure.getMessage().contains("binding=broken"));
            assertTrue(failure.getMessage().contains("GET /broken/{id}"));
            assertTrue(failure.getMessage().contains("retired.operation"));
            assertTrue(failure.getMessage().contains(column.startsWith("tenant")?"scope=TENANT":"scope=PLATFORM"));
        }
    }
    @Test void scopeSpecificRowsValidateOnlyTheirExecutableBranch() throws Exception {
        var platform=row(1,"/platform/{id}"); platform.put("scope","PLATFORM");
        platform.put("tenant_execution_point","not.applicable");
        assertEquals(1,source(List.of(platform)).get().size());
        platform.put("platform_execution_point","missing.platform");
        assertThrows(IllegalStateException.class,()->source(List.of(platform)).get());
        var tenant=row(2,"/tenant/{id}"); tenant.put("scope","TENANT");
        tenant.put("platform_execution_point","not.applicable");
        assertEquals(1,source(List.of(tenant)).get().size());
        tenant.put("tenant_execution_point","missing.tenant");
        assertThrows(IllegalStateException.class,()->source(List.of(tenant)).get());
    }
    @Test void badRefreshCannotReusePreviouslyAllowedScopeOnlySnapshot() throws Exception {
        var row=row(1,"/known/{id}"); row.put("credential_admission","SCOPE_ONLY");
        var source=source(List.of(row));
        var catalog=TinyAuthorizationManager.persistent(source,java.time.Clock.systemUTC());
        var before=catalog.snapshot();
        row.put("platform_execution_point","retired.operation");
        assertThrows(IllegalStateException.class,catalog::routes);
        assertThrows(IllegalStateException.class,catalog::snapshot);
        var actor=org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated("7",null,List.of());
        assertThrows(IllegalStateException.class,()->catalog.authorize(()->actor,
            new org.springframework.security.web.access.intercept.RequestAuthorizationContext(new MockHttpServletRequest("GET","/known/7"))));
        assertEquals("test.detail",before.routes().getFirst().platformExecutionPoint(),"An explicitly pinned old inspection stays immutable, not reused by live manager");
        row.put("platform_execution_point","test.detail");
        assertEquals(1,catalog.routes().size());
    }
    @Test void completeRouteValidationLoadsDynamicConfigurationOncePerInspection() throws Exception {
        var loads = new AtomicInteger();
        var live = OperationRegistry.configured(() -> { loads.incrementAndGet(); return operations(); });
        var rows = new ArrayList<Map<String,Object>>();
        for (int index=0; index<550; index++) {
            var route = row(index+1, "/deployed-"+index+"/{id}");
            route.put("binding_id", "Deployed-"+index);
            rows.add(route);
        }
        var source = source(rows, live);
        assertEquals(550, source.get().size());
        assertEquals(1, loads.get(), "A complete catalog inspection must use one concrete operation snapshot");
        assertEquals(550, source.get().size());
        assertEquals(2, loads.get(), "A later inspection must still observe current configuration");
    }

    @Test void identicalRowsReuseValidatedRoutesAndChangedCommandsAreRevalidated() throws Exception {
        var row = row(1, "/deployed/{id}");
        var source = source(List.of(row));
        var valid = source.get();
        assertSame(valid, source.get());
        row.put("execution_commands", "[] trailing-input");
        assertThrows(IllegalStateException.class, source::get);
        row.put("execution_commands", null);
        assertEquals(valid, source.get());
    }
    @Test void onceLoadedInspectionDoesNotBecomeAFallbackAfterExecutionPointRemoval() throws Exception {
        var loads = new AtomicInteger();
        var current = new java.util.concurrent.atomic.AtomicReference<>(operations());
        var live = OperationRegistry.configured(() -> { loads.incrementAndGet(); return current.get(); });
        var source = source(List.of(row(1, "/deployed/{id}")), live);
        assertEquals(1, source.get().size());
        current.set(new OperationRegistry(List.of(new OperationRegistry.Operation("test:other:read", "test-resource",
                java.util.Set.of("test.other"), new AttributeSchema(Map.of())))));
        assertThrows(IllegalStateException.class, source::get);
        assertEquals(2, loads.get());
    }
    private static OperationRegistry operations() {
        return new OperationRegistry(List.of(new OperationRegistry.Operation("test:detail:read","test-resource",java.util.Set.of("test.detail"),new AttributeSchema(Map.of()))));
    }

    private static Map<String, Object> row(long id, String template) {
        var row = new HashMap<String, Object>();
        row.put("id", id); row.put("binding_id", "Test"); row.put("http_method", "GET");
        row.put("route_template", template); row.put("variable_types", "{\"id\":\"POSITIVE_LONG\"}");
        row.put("tenant_execution_point", "test.detail"); row.put("platform_execution_point", "test.detail");
        row.put("resource_expression", "{id}"); row.put("scope", "PLATFORM_OR_TENANT");
        row.put("credential_admission", "HTTP_AND_FINAL_PEP");
        return row;
    }

    private static JdbcHttpResourceBindingSource source(List<Map<String, Object>> rows) throws SQLException {
        return source(rows, operations());
    }
    private static JdbcHttpResourceBindingSource source(List<Map<String, Object>> rows, OperationRegistry operations) throws SQLException {
        return source(rows,operations,List.of());
    }
    private static JdbcHttpResourceBindingSource source(List<Map<String, Object>> rows, OperationRegistry operations,
            List<com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract.HttpCommand> contracts) throws SQLException {
        var source = mock(DataSource.class);
        var connection = mock(Connection.class);
        var statement = mock(Statement.class);
        when(source.getConnection()).thenReturn(connection);
        when(connection.createStatement()).thenReturn(statement);
        when(statement.executeQuery(anyString())).thenAnswer(invocation -> {
            assertTrue(invocation.<String>getArgument(0).endsWith("FROM api_resource_binding b ORDER BY b.id"));
            var result = mock(ResultSet.class);
            var position = new AtomicInteger(-1);
            when(result.next()).thenAnswer(ignored -> position.incrementAndGet() < rows.size());
            when(result.getLong("id")).thenAnswer(ignored -> ((Number) rows.get(position.get()).get("id")).longValue());
            when(result.getString(anyString())).thenAnswer(read -> (String) rows.get(position.get()).get(read.getArgument(0)));
            return result;
        });
        return new JdbcHttpResourceBindingSource(source, operations,contracts);
    }
}
