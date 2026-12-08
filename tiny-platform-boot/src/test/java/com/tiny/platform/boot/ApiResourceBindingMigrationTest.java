package com.tiny.platform.boot;

import com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Frozen pre-removal contracts versus migration data; no database writes. */
class ApiResourceBindingMigrationTest {
    @Test void allDeployedAttributesPreserveThePreRemovalContractsInOrder() throws Exception {
        var file=Path.of("src/main/resources/db/changelog/467-api-resource-bindings.csv");
        List<String[]> rows;
        try(var reader=new com.opencsv.CSVReader(Files.newBufferedReader(file))){rows=reader.readAll();}
        assertArrayEquals(new String[]{"id","binding_id","http_method","route_template","variable_types","tenant_execution_point","platform_execution_point","resource_expression","scope","credential_admission"},rows.removeFirst());
        var expected=HttpResourceBindingFixture.beforePersistenceRoutes();assertEquals(406,rows.size());assertEquals(expected.size(),rows.size());
        var mapper=JsonMapper.builder().build();
        for(int i=0;i<rows.size();i++){
            var actual=rows.get(i);var route=expected.get(i);
            assertEquals(Integer.toString(i+1),actual[0]);assertEquals(route.bindingId(),actual[1]);
            assertEquals(route.method(),actual[2]);assertEquals(route.template(),actual[3]);
            var variables=new TreeMap<String,String>();route.variables().forEach((key,value)->variables.put(key,value.name()));
            assertEquals(mapper.valueToTree(variables),mapper.readTree(actual[4]));
            assertEquals(route.tenantExecutionPoint(),actual[5]);assertEquals(route.platformExecutionPoint(),actual[6]);
            assertEquals(route.resourceExpression(),actual[7]);assertEquals(route.scope().name(),actual[8]);assertEquals(route.authenticationCheck().name(),actual[9]);
        }
    }
}
