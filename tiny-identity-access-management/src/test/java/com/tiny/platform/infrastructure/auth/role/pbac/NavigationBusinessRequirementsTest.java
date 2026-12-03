package com.tiny.platform.accesscontrol.infrastructure.jpa.navigation;

import com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog.Requirement;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NavigationBusinessRequirementsTest {
    @Test void linkedApiRequiresCanonicalActionAndExplicitRequirementsTogether() {
        var row=endpoint();
        var requirement=new HashMap<String,Object>();
        requirement.put("api_endpoint_id",7L);requirement.put("requirement_group",0);requirement.put("permission_id",9L);
        requirement.put("negated",false);requirement.put("permission_enabled",true);
        try(var ignored=mockConstruction(NamedParameterJdbcTemplate.class,(jdbc,context)->{
            when(jdbc.queryForList(anyString(),anyMap())).thenReturn(List.of(row),List.of(requirement));
        })) {
            var result=new JdbcNavigationBusinessRequirements(mock(JdbcTemplate.class)).read("UI_ACTION",List.of(1L),"PLATFORM",null,Map.of(1L,List.of(new Requirement(0,5,false)))).get(1L);
            assertEquals("",result.issue());
            assertEquals(Set.of(5L,8L,9L),new HashSet<>(result.requirements().stream().map(Requirement::permissionId).toList()));
        }
    }
    @Test void missingCanonicalActionCannotBeSavedAsCompletePresentation() {
        var row=endpoint();row.remove("permission_id");
        try(var ignored=mockConstruction(NamedParameterJdbcTemplate.class,(jdbc,context)->{
            when(jdbc.queryForList(anyString(),anyMap())).thenReturn(List.of(row),List.of());
        })) {
            var result=new JdbcNavigationBusinessRequirements(mock(JdbcTemplate.class)).read("UI_ACTION",List.of(1L),"PLATFORM",null,Map.of()).get(1L);
            assertFalse(result.issue().isEmpty());
        }
    }
    @Test void dependencyRemappingInvalidatesCompositionRevision() {
        var row=endpoint();
        try(var ignored=mockConstruction(NamedParameterJdbcTemplate.class,(jdbc,context)->{
            when(jdbc.queryForList(anyString(),anyMap())).thenAnswer(call->call.getArgument(0,String.class).contains("SELECT d.")?List.of(new HashMap<>(row)):List.of());
        })) {
            var resolver=new JdbcNavigationBusinessRequirements(mock(JdbcTemplate.class));
            var before=resolver.read("UI_ACTION",List.of(1L),"PLATFORM",null,Map.of()).get(1L);
            row.put("binding_id","changed");
            var after=resolver.read("UI_ACTION",List.of(1L),"PLATFORM",null,Map.of()).get(1L);
            assertNotEquals(before.revision(),after.revision());
        }
    }
    @Test void managedOptionalGestureIsValidatedButDoesNotDeriveAnyPermission() {
        var row=endpoint();
        var apiRequirement=Map.<String,Object>of("api_endpoint_id",7L,"requirement_group",0,
            "permission_id",9L,"negated",false,"permission_enabled",true);
        try(var ignored=mockConstruction(NamedParameterJdbcTemplate.class,(jdbc,context)->{
            when(jdbc.queryForList(anyString(),anyMap())).thenAnswer(call->
                call.getArgument(0,String.class).contains("SELECT d.")?List.of(new HashMap<>(row)):List.of(apiRequirement));
        })) {
            var resolver=new JdbcNavigationBusinessRequirements(mock(JdbcTemplate.class));
            var own=Map.of(1L,List.of(new Requirement(0,5,false)));
            var required=resolver.read("UI_ACTION",List.of(1L),"PLATFORM",null,own).get(1L);
            row.put("dependency_usage","OPTIONAL_GESTURE");
            var optional=resolver.read("UI_ACTION",List.of(1L),"PLATFORM",null,own).get(1L);
            assertEquals("",optional.issue());
            assertEquals(own.get(1L),optional.requirements());
            assertNotEquals(required.revision(),optional.revision());
            row.put("enabled",false);
            assertFalse(resolver.read("UI_ACTION",List.of(1L),"PLATFORM",null,own).get(1L).issue().isEmpty());
        }
    }
    private Map<String,Object> endpoint(){
        var row=new HashMap<String,Object>();row.put("dependency_usage","REQUIRED");row.put("owner_id",1L);row.put("edge_id",7L);row.put("id",7L);
        row.put("enabled",true);row.put("resource_level","PLATFORM");row.put("permission_id",8L);row.put("permission_enabled",true);
        row.put("binding_id","test-read");row.put("binding_scope","PLATFORM");row.put("execution_point","test.read");row.put("operation_revision",1L);
        row.put("dependency_purpose","LEGACY");row.put("authorization_relation","INDEPENDENT_ACTION");row.put("business_action","test:read");row.put("action","test:read");row.put("method","GET");
        return row;
    }
}
