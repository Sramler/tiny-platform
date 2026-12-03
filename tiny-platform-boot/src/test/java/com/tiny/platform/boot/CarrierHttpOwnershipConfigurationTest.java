package com.tiny.platform.boot;

import com.tiny.platform.accesscontrol.domain.pbac.AttributeSchema;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import java.sql.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** Exercises the production bean factory, including its eager startup snapshot and registry wiring. */
class CarrierHttpOwnershipConfigurationTest {
    private static final OperationRegistry OPERATIONS=new OperationRegistry(List.of(
        new OperationRegistry.Operation("test:probe:read","probe",Set.of("probe.read"),new AttributeSchema(Map.of()))));

    @Test void invalidReferencePreventsProductionManagerBeanCreation() throws Exception {
        var point=new AtomicReference<>("probe.retired");
        var error=assertThrows(IllegalStateException.class,()->new CarrierHttpOwnershipConfiguration()
            .tinyAuthorizationManager(database(point),OPERATIONS,Clock.systemUTC()));
        assertTrue(error.getMessage().contains("binding=probe"));
        assertTrue(error.getMessage().contains("scope=PLATFORM"));
        assertTrue(error.getMessage().contains("probe.retired"));
    }
    @Test void validStartupThenInvalidRefreshDoesNotServeOldBindingsAndCanRecover() throws Exception {
        var point=new AtomicReference<>("probe.read");
        var catalog=new CarrierHttpOwnershipConfiguration().tinyAuthorizationManager(database(point),OPERATIONS,Clock.systemUTC());
        assertEquals("probe.read",catalog.routes().getFirst().platformExecutionPoint());
        point.set("probe.retired");
        assertThrows(IllegalStateException.class,catalog::snapshot);
        assertThrows(IllegalStateException.class,catalog::bindings);
        point.set("probe.read");
        assertEquals(1,catalog.routes().size());
    }
    private static DataSource database(AtomicReference<String> point) throws SQLException {
        var source=mock(DataSource.class);var connection=mock(Connection.class);var statement=mock(Statement.class);
        when(source.getConnection()).thenReturn(connection);when(connection.createStatement()).thenReturn(statement);
        when(statement.executeQuery(anyString())).thenAnswer(ignored->{
            var cursor=new AtomicInteger();var row=mock(ResultSet.class);
            when(row.next()).thenAnswer(read->cursor.getAndIncrement()==0);when(row.getLong("id")).thenReturn(1L);
            var values=Map.of("binding_id","probe","http_method","GET","route_template","/probe",
                "variable_types","{}","tenant_execution_point","not.applicable","platform_execution_point",point.get(),
                "resource_expression","probe","scope","PLATFORM","credential_admission","SCOPE_ONLY");
            when(row.getString(anyString())).thenAnswer(read->values.get(read.getArgument(0)));
            return row;
        });
        return source;
    }
}
